const { registerTelemetry, swing } = require('./packets');
const { Probes, append, trackViewerPackets } = require('./probes');
const { spectatorProbe } = require('./profiles/spectator-probe');
const { beginFault, expectCommands, disconnectAt, trigger } = require('./chaos');
const { ClientMovement, TickLoop, TIER_TURN_LIMITS, DEFAULT_MOUSE_GCD } = require('./movement');
const { VerificationPickaxe } = require('./profiles/verification-pickaxe');
const { trackFrostHunter, inactive: frostHunterInactive } = require('./profiles/frosthunter-view');
const { actionProfile, announcedGame, runProfileTick } = require('./profiles');
const { packetText, PhaseTracker } = require('./phase');
const { RecipeBook } = require('./profiles/feast-recipes');
const { workerTick } = require('./navigation');
const { TeamTracker } = require('./squad/blackboard');
const { MatchSubStateMachine } = require('./competition/state-machine');

const RING_CAP = 256;
function pushBounded(list, item, cap = RING_CAP) {
  list.push(item);
  if (list.length > cap) list.shift();
}

function dyedColor(item) {
  return item?.components?.find(component => component.type === 'dyed_color')?.data;
}

function dialogNbt(values) {
  const value = {};
  for (const [key, item] of Object.entries(values)) value[key] = { type: 'string', value: item };
  return { type: 'compound', name: '', value };
}

function compactPacketValue(value, depth = 0) {
  if (depth > 4 || value == null) return value == null ? null : String(value);
  if (typeof value !== 'object') return value;
  if (Array.isArray(value)) return value.slice(0, 8).map(item => compactPacketValue(item, depth + 1));
  const result = {};
  for (const key of Object.keys(value).slice(0, 16)) {
    if (key === 'components' || key === 'nbt' || key === 'data') continue;
    result[key] = compactPacketValue(value[key], depth + 1);
  }
  return result;
}

// The protocol library handles configuration; the application owns teleport acknowledgements.
function attachClient(client, settings, index, result, state, timers = globalThis) {
  const version = settings.version || '26.3';
  const data = require('minecraft-data')(version);
  const competitionMode = settings.mode === 'competition' || settings.competitionMode === true;
  const longRunning = competitionMode || settings.mode === 'resident';
  const collectDiagnostics = !competitionMode || settings.collectDiagnostics === true;
  const skillTier = String(settings.skillTier || 'STANDARD').toUpperCase();
  const movement = new ClientMovement(client, version, {
    viewDistance: settings.viewDistance,
    chunkPool: settings.chunkPool || null,
    budgetScheduler: settings.budgetScheduler || null,
    maxTurnDeg: competitionMode ? (TIER_TURN_LIMITS[skillTier] ?? 24) : null,
    mouseGcd: competitionMode ? DEFAULT_MOUSE_GCD : 0,
  });
  const teamTracker = new TeamTracker(state.name || settings.username || null, state.serverUuid || null);
  const matchFsm = new MatchSubStateMachine();
  const squad = settings.squad || null;
  const botId = state.name || `bot-${index}`;
  if (squad) {
    squad.clock ??= workerTick;
    squad.registerMember(botId, { name: state.name, seat: settings.seat ?? (index % 4), alive: false });
  }
  const inactive = () => squad?.updateMember(botId, { alive: false, position: null });
  const canDrive = () => !state.dead && state.role !== 'SPECTATOR'
    && !['WAITING', 'END', 'VOTING'].includes(state.phase) && (!competitionMode || state.role === 'PLAYER');
  const feastOnly = settings.feastOnly ??
    (settings.mode === 'resident' && !settings.coreAutoSession && !settings.suite);
  const automatic = settings.action === 'game' && !settings.game;
  const recipeBook = settings.recipeBook || ((settings.feast || competitionMode) ? new RecipeBook(client, data) : null);
  if (settings.feast) state.feastLog ??= [];
  let profile = actionProfile(settings);
  let memory = {};
  let tick = state.clientTick ?? 0;
  const probes = collectDiagnostics ? new Probes(state) : null;
  let lastWorld, lastPosition, displaced = false;
  let cadenceLeft = 0;
  const itemName = item => item && item.itemCount !== 0
    ? data.items[item.itemId]?.name || item.name : null;
  let disconnectTimer = null;
  let connectionUuid = null;
  let currentReconnect = null;
  let awaitingReconnectTimer = false;
  let position = null;
  let probeStart = null;
  let refereePaused = false;
  let origin = null;
  let teleportSerial = 0;
  let pendingConfirm = null, settleTicks = 0;
  let loginSync = false;
  const toasts = new Map();
  state.vehicleId = null;
  const setVehicle = (id, passenger = false) => {
    state.vehicleId = id;
    state.vehiclePassenger = passenger;
    movement.setVehicle(id, state.entities.get(id), passenger);
  };
  let loadingAcknowledged = false;
  let step = 0;
  let sequence = 0;
  const initialPhase = state.phase || 'WAITING';
  let phaseTracker = new PhaseTracker(profile.markers, initialPhase);
  state.phase = phaseTracker.phase;
  state.matchState = matchFsm.state;
  state.health = 20;
  state.food = 20;
  state.xpLevel = 100;
  state.xpBar = 1;
  state.lastTitle = '';
  state.lastSubtitle = '';
  state.lastActionBar = '';
  state.recentChat = [];
  state.lastDustBorder = null;
  state.phaseTransitions = state.phaseTransitions || [];
  state.mechanismPackets = state.mechanismPackets || {};
  state.actionTypes = state.actionTypes || {};
  state.mechanismPhases = state.mechanismPhases || {};
  state.actionPhases = state.actionPhases || {};
  state.serverEvidence = state.serverEvidence || {};
  state.serverEvidencePhases = state.serverEvidencePhases || {};
  state.observations = state.observations || {
    entitySpawns: 0, entityDestroys: 0, blockChanges: 0, scoreboardObjectives: 0, teamPackets: 0,
  };
  state.uuidHistory = state.uuidHistory || [];
  state.reconnectHistory = state.reconnectHistory || [];
  state.teamHistory = state.teamHistory || [];
  state.gameModeHistory = state.gameModeHistory || [];
  state.scoreHistory = state.scoreHistory || [];
  state.scores = state.scores || {};
  state.evidence = state.evidence || {
    blocks: [], items: [], windows: [], entities: [], messages: [],
  };
  state.entities = new Map();
  state.blockChanges = state.blockChanges || 0;
  state.targetBlock = state.targetBlock || null;
  state.recentBlocks = state.recentBlocks || [];
  state.window = null;
  state.menuSent = false;
  state.hotbar = state.hotbar || new Array(9).fill(null);
  state.inventorySlots = state.inventorySlots || {};
  state.heldSlot = Number.isInteger(state.heldSlot) ? state.heldSlot : 0;
  state.injectedDisconnectPhases = state.injectedDisconnectPhases || new Set();
  const increment = key => {
    result[key] = (result[key] || 0) + 1;
    state[key] = (state[key] || 0) + 1;
  };
  const record = (key, value) => {
    if (key === 'mechanismPackets') {
      state.mechanismPackets[value] = (state.mechanismPackets[value] || 0) + 1;
      if (collectDiagnostics) {
        const phases = state.mechanismPhases[value] || (state.mechanismPhases[value] = {});
        const phase = state.phase || 'WAITING';
        phases[phase] = (phases[phase] || 0) + 1;
      }
      return;
    }
    if (key === 'actionTypes') {
      if (state.stage === 'PROGRESS' && state.role === 'PLAYER' && value !== 'look') state.playActions = (state.playActions || 0) + 1;
      state.actionTypes[value] = (state.actionTypes[value] || 0) + 1;
      if (collectDiagnostics) {
        const phases = state.actionPhases[value] || (state.actionPhases[value] = {});
        const phase = state.phase || 'WAITING';
        phases[phase] = (phases[phase] || 0) + 1;
      }
      return;
    }
    state[key] = (state[key] || 0) + 1;
  };
  const evidence = (key, value) => {
    if (!collectDiagnostics) return;
    const list = state.evidence[key] || (state.evidence[key] = []);
    if (list.length < 32) list.push(compactPacketValue(value));
  };
  const serverEvidence = key => {
    state.serverEvidence[key] = (state.serverEvidence[key] || 0) + 1;
    if (collectDiagnostics) {
      const phases = state.serverEvidencePhases[key] || (state.serverEvidencePhases[key] = {});
      const phase = state.phase || 'WAITING';
      phases[phase] = (phases[phase] || 0) + 1;
    }
  };
  const nextSequence = () => ++sequence;
  const entityLocation = entityId => {
    const entity = state.entities.get(entityId);
    if (!entity || ![entity.x, entity.y, entity.z].every(Number.isFinite)) return { x: 0, y: 0, z: 0 };
    return { x: entity.x, y: entity.y, z: entity.z };
  };
  const selfFilterState = () => ({
    entityId: state.entityId,
    legColor: dyedColor(state.inventorySlots[7]),
    helmetColor: dyedColor(state.inventorySlots[5]),
    squadMembers: squad ? squad.memberNames() : null,
  });
  const classifyEntity = entity => teamTracker.classifyEntity(selfFilterState(), entity);
  const isAttackable = (entity, game = state.game || state.detectedGame || profile.game) =>
    teamTracker.isAttackable(selfFilterState(), entity, game);
  const enemies = (maxDistance = 32, game = state.game || state.detectedGame || profile.game) => {
    const self = selfFilterState();
    const list = [];
    for (const entity of state.entities.values()) {
      if (!teamTracker.isAttackable(self, entity, game)) continue;
      if (![entity.x, entity.y, entity.z].every(Number.isFinite)) continue;
      const dist = position ? Math.hypot(entity.x - position.x, entity.y - position.y, entity.z - position.z) : 0;
      if (dist <= maxDistance) list.push(entity);
    }
    list.sort((a, b) => (position
      ? Math.hypot(a.x - position.x, a.y - position.y, a.z - position.z)
        - Math.hypot(b.x - position.x, b.y - position.y, b.z - position.z)
      : 0));
    return list;
  };
  const teammates = (maxDistance = 64) => {
    const self = selfFilterState();
    const list = [];
    for (const entity of state.entities.values()) {
      if (teamTracker.classifyEntity(self, entity) !== 'ALLY') continue;
      if (![entity.x, entity.y, entity.z].every(Number.isFinite)) continue;
      const dist = position ? Math.hypot(entity.x - position.x, entity.y - position.y, entity.z - position.z) : 0;
      if (dist <= maxDistance) list.push(entity);
    }
    return list;
  };
  const nearestEntity = (maxDistance = Infinity, allowedTypes = null) => {
    const self = selfFilterState();
    const filteringPlayersOnly = Array.isArray(allowedTypes) && allowedTypes.length === 1
      && allowedTypes[0] === 'player';
    const currentGame = state.game || state.detectedGame || profile.game;
    const candidates = [...state.entities.entries()]
      .filter(([entityId, entity]) => entityId !== state.entityId && !entity.dead)
      .filter(([, entity]) => !Array.isArray(allowedTypes) || allowedTypes.length === 0
        || allowedTypes.includes(String(entity.type ?? entity.entityType ?? '').toLowerCase()))
      .filter(([, entity]) => !filteringPlayersOnly || teamTracker.isAttackable(self, entity, currentGame))
      .map(([entityId, entity]) => {
        const hasPosition = [entity.x, entity.y, entity.z].every(Number.isFinite);
        const distance = hasPosition && position
          ? Math.hypot(entity.x - position.x, entity.y - position.y, entity.z - position.z)
          : 0;
        return { entityId, distance, hasPosition };
      })
      .filter(candidate => position == null || candidate.hasPosition)
      .filter(candidate => candidate.distance <= maxDistance)
      .sort((a, b) => a.distance - b.distance);
    return candidates.length ? candidates[0].entityId : null;
  };
  const selectHeldSlot = slot => {
    if (!Number.isInteger(slot) || slot < 0 || slot > 8) return false;
    if (slot === state.heldSlot) return true;
    client.write('held_item_slot', { slotId: slot });
    state.heldSlot = slot;
    return true;
  };
  const pickaxe = new VerificationPickaxe(movement, state, selectHeldSlot, nextSequence);
  const rememberBlock = location => {
    if (!location) return;
    state.recentBlocks.push({ x: location.x, y: location.y, z: location.z });
    if (state.recentBlocks.length > 16) state.recentBlocks.shift();
  };
  const stopActions = () => {
    loop.stop();
    if (pendingConfirm != null) timers.clearTimeout(pendingConfirm);
    pendingConfirm = null;
  };
  const cancelInjection = () => {
    if (disconnectTimer != null) timers.clearTimeout(disconnectTimer);
    disconnectTimer = null;
  };
  const cleanup = () => {
    stopActions();
    inactive();
    cancelInjection();
  };
  const resetWorld = (preservePhase = false, disconnecting = false) => {
    stopActions();
    position = null;
    origin = null;
    setVehicle(null);
    state.lastToast = null;
    toasts.clear();
    state.lastTitle = state.lastSubtitle = state.lastActionBar = '';
    loadingAcknowledged = false;
    step = 0;
    state.worldReady = false;
    state.voteSent = false;
    state.targetBlock = null;
    state.recentBlocks = [];
    state.entities.clear();
    state.window = null;
    state.scores = {};
    state.scoreObjectives = {};
    state.lastDustBorder = null;
    // A dimension respawn doesn't necessarily send a full inventory snapshot.
    if (!preservePhase || disconnecting) {
      state.hotbar = new Array(9).fill(null);
      state.inventorySlots = {};
    }
    memory = {};
    if (preservePhase && phaseTracker.source === 'telemetry' && !disconnecting) return;
    if (automatic && !disconnecting && (!preservePhase || movement.worldName !== state.gameWorld)) {
      state.gameWorld = movement.worldName;
      state.detectedGame = null;
      profile = actionProfile(settings);
      phaseTracker = new PhaseTracker();
    } else if (automatic && state.detectedGame) {
      profile = actionProfile({ ...settings, game: state.detectedGame });
      phaseTracker = new PhaseTracker(profile.markers, phaseTracker.phase);
    }
    if (!preservePhase) {
      phaseTracker.reset();
      Object.assign(state, { stage: null, role: null, round: null, serverTick: null, movementFrozen: null,
        timerRemaining: null, totalRounds: null, ruleIntroduction: false, finale: null, participant: null });
    }
    state.phase = phaseTracker.phase;
  };
  // Packet-edge injection runs before acknowledging death or a large correction.
  // A duplicate health/death packet cannot issue a respawn on a closing connection.
  let cutting = false;
  const cutConnection = edge => {
    if (cutting) return true;
    if (!settings.disconnectEdge || state.stopRequested || !state.active || state.client && state.client !== client
        || state.stage !== 'PROGRESS' || state.phaseSource !== 'telemetry') return false;
    const target = settings.disconnectEdge(index, state.game);
    if (target !== edge) return false;
    const key = [state.game, state.round, edge].join('/');
    if (state.injectedDisconnectPhases.has(key)) return false;
    state.injectedDisconnectPhases.add(key);
    cutting = true;
    cancelInjection();
    stopActions();
    movement.stopDriving();
    beginFault(state, 'disconnect', state, { edge, paused: refereePaused });
    state.injectedPhase = state.stage;
    pushBounded(state.chaosEvents ??= [], { action: 'disconnect', edge, game: state.game, phase: state.stage,
      round: state.round, role: state.role, tick, at: Date.now() });
    increment('injectedDisconnects');
    client.end('harness transition disconnect');
    return true;
  };
  const died = () => {
    if (!state.active || client.state !== 'play' || state.stopRequested) return;
    if (!state.dead) {
      increment('deaths');
      state.lastDeathAt = new Date().toISOString();
    }
    pickaxe.cancel();
    state.dead = true;
    inactive();
    movement.stopDriving();
    state.worldReady = false;
    stopActions();
    if (cutConnection('death')) return;
    // Health and combat-death packets can describe the same death. Request exactly once until
    // the server confirms respawn, and keep the old position only to resolve relative teleports.
    if (!state.respawnRequested) {
      state.respawnRequested = true;
      client.write('client_command', { actionId: 0 });
      client.write('tick_end', {});
      increment('respawnRequests');
    }
  };
  const loop = new TickLoop(client, state, timers, () => {
    if (client.state !== 'play' || position == null || state.dead || state.stopRequested) return;
    if (pendingConfirm != null || !state.worldReady || !movement.column(position.x, position.z)) return;
    if (settleTicks > 0) {
      settleTicks--;
      client.write('tick_end', {});
      return;
    }
    const huntIdle = hunting() && frostHunterInactive(state, hunt.round, sidebar);
    if (huntIdle) {
      // A pending pick swing and a previous movement decision can outlive the kit.
      movement.pendingAction = null;
      movement.beginDecision();
      movement.wantsSprint = false;
      memory.sprinting = false;
      memory.drawnAt = null;
      cadenceLeft = 0;
    }
    const pending = movement.pendingAction;
    movement.pendingAction = null;
    pending?.();
    state.clientTick = ++tick;
    const spectator = state.role === 'SPECTATOR';
    const probing = spectator && (settings.spectatorProbe || settings.action === 'spectator-probe');
    if (squad) {
      squad.updateMember(botId, {
        alive: !state.dead && state.active && (!competitionMode || state.role != null),
        spectator,
        position: position ? { x: position.x, y: position.y, z: position.z } : null,
        hp: state.health ?? 20,
        tick,
      });
    }
    state.matchState = matchFsm.sync({
      phase: state.phase,
      stage: state.stage,
      role: state.role,
      dead: state.dead,
      worldReady: state.worldReady,
      ruleIntroduction: state.ruleIntroduction,
      movementFrozen: state.movementFrozen,
    });
    if (--cadenceLeft <= 0) {
      const hibernating = competitionMode && !probing
        && (spectator || state.phase === 'WAITING' || state.phase === 'END');
      const baseCadence = probing ? 1 : hibernating ? 10 : Math.max(1, Math.round((profile.cadenceMs || 50) / 50));
      const lagScale = !probing && settings.budgetScheduler?.cadenceMultiplier
        ? settings.budgetScheduler.cadenceMultiplier : 1;
      cadenceLeft = baseCadence * lagScale;
      movement.beginDecision();
      step += 1;
      const eligible = !competitionMode || state.role === 'PLAYER' || state.phase === 'VOTING';
      if (!huntIdle && (probing || (!refereePaused && !spectator && settings.action === 'game' && eligible))) {
        const actionContext = {
          client: movement,
          botId,
          squad,
          competitionMode,
          skillTier,
          game: state.game || state.detectedGame || profile.game,
          detectedGame: state.detectedGame,
          teamName: teamTracker.ownTeam(),
          teamTracker,
          sidebar,
          hunt,
          role: state.role,
          voteAbstain: settings.voteAbstain === true,
          preferredVoteGame: settings.preferredVoteGame || null,
          timerRemaining: state.timerRemaining,
          movementFrozen: state.movementFrozen,
          health: state.health,
          food: state.food,
          xpLevel: state.xpLevel,
          xpBar: state.xpBar,
          lastTitle: state.lastTitle,
          lastSubtitle: state.lastSubtitle,
          lastActionBar: state.lastActionBar,
          recentChat: state.recentChat,
          lastDustBorder: state.lastDustBorder,
          enemies,
          teammates,
          classifyEntity,
          isAttackable,
          index,
          step,
          phase: state.phase,
          position: { ...position },
          origin,
          teleportSerial,
          vehicleId: state.vehicleId,
          lastToast: state.lastToast,
          entityId: state.entityId,
          window: state.window,
          voteSent: state.voteSent,
          voteSlot: settings.voteSlot,
          submitSlot: settings.submitSlot,
          menuSlot: settings.menuSlot,
          menuSent: state.menuSent,
          targetBlock: state.targetBlock,
          recentBlocks: state.recentBlocks,
          entities: state.entities,
          memory, tick, inventoryStateId: state.inventoryStateId, legColor: dyedColor(state.inventorySlots[7]),
          helmetColor: dyedColor(state.inventorySlots[5]),
          pickaxe,
          walkingHeading: (angle, side) => movement.walkingHeading(angle, side),
          fleeFrom: (threats, bearing) => movement.navigator.escapeHeading(movement.player, threats, bearing, tick),
          navigate: (goal, mode, approach) => movement.navigator.heading(movement.player, goal, mode, tick, approach),
          feast: settings.feast && { ...settings.feast, log: state.feastLog },
          recipeBook,
          closeWindow: () => { state.window = null; },
          afterMove: (fn, target) => {
            const decision = memory, slot = state.heldSlot, item = state.hotbar[slot], role = state.hotbar[4];
            const callback = () => {
              if (decision !== memory || role !== state.hotbar[4] || slot !== state.heldSlot
                || state.hotbar[slot] !== item) return;
              const hit = target && movement.crosshairIntersection(target, state.entities);
              if (!target || hit) fn(hit);
            };
            if (!target) callback.immediate = true;
            movement.intent.afterMove = callback;
          },
          hotbar: state.hotbar,
          inventory: state.inventorySlots,
          heldSlot: state.heldSlot,
          gameMode: state.projectedMode,
          selectHeldSlot,
          allowWorldMutation: settings.allowWorldMutation === true &&
            (!feastOnly || (!!settings.feast && profile.game === 'craftingfeast')),
          nextSequence,
          nearestEntity,
          entityLocation,
          record,
        };
        const emitted = probing ? spectatorProbe(actionContext, state.spectatorProbeStats)
          : runProfileTick(profile, actionContext);
        if (probing && emitted) state.spectatorActions = (state.spectatorActions ?? 0) + emitted;
        if (actionContext.voteSent !== undefined) state.voteSent = actionContext.voteSent;
        if (actionContext.menuSent !== undefined) state.menuSent = actionContext.menuSent;
        result.actionPackets += emitted;
      } else if (settings.action !== 'game' && (profile.kind === 'walk' || profile.kind === 'bingo-walk')) {
        // Both walk profiles use a bounded horizontal path.
        const extent = profile.kind === 'bingo-walk' ? 8 : 40;
        const phase = step % (extent * 2);
        const stride = profile.stride || 0.05;
        const x = origin.x + (phase < extent ? phase : extent * 2 - phase) * stride;
        movement.write('position', { x, y: position.y, z: position.z,
          flags: { onGround: profile.kind === 'bingo-walk', hasHorizontalCollision: false } });
      } else if (settings.action !== 'game' && profile.kind === 'look' && step % 10 === 0) {
        movement.write('look', { yaw: position.yaw + (index % 2 === 0 ? 1 : -1) * (step % 8) * (profile.yawStep || 3),
          pitch: position.pitch, flags: { onGround: false, hasHorizontalCollision: false } });
      }
      if (settings.action !== 'game' && (profile.kind === 'walk' || profile.kind === 'bingo-walk'
        || (profile.kind === 'look' && step % 10 === 0))
      ) result.actionPackets += 1;
    }
    const recovering = state.stage === 'PROGRESS' && state.faultRecoveries?.some(f => {
      if (f.closed || f.game !== state.game || (f.round !== state.round && f.round + 1 !== state.round)) return false;
      const run = f.round === state.round ? f.play : f.nextRound;
      // A short follow-through gives the server time to accept the walk after a
      // busy spawn. Stop at the next correction, death or mode transition.
      return !run?.verified || (run.epoch === state.teleportEpoch && tick - run.tick < 34);
    });
    if (recovering && !refereePaused && !spectator && !probeStart) probeStart = { tick, ...position };
    // HELD_INTERMISSION and the incoming schedule countdown can arrive in one
    // network batch. A surviving runner may also be airborne over a broken floor.
    const handoff = settings.verifyUxProbes && probes?.handoff?.game === state.game &&
      ['HELD_INTERMISSION','SCHEDULE_COUNTDOWN'].includes(state.stage);
    // A reserved survivor is a managed spectator during the hold. Test flight
    // there while keeping all gameplay input disabled for spectator roles.
    if (!huntIdle && !refereePaused && (!spectator || handoff) && (recovering || handoff || settings.verifyUxProbes
        && ['END', 'COUNTDOWN'].includes(state.stage) && (!movement.destination || probeStart))) {
      // One short walk is enough to sample displacement. Holding forward through
      // a full countdown can run the bot off the starting platform before GO.
      if (!recovering) movement.destination = null;
      if (movement.player?.onGround || movement.flying || (handoff && movement.player) || (recovering && probeStart)) {
        probeStart ??= { tick, ...position };
        const elapsed = tick - probeStart.tick;
        const turn = recovering || handoff ? Math.floor(elapsed / (handoff ? 5 : 16)) * Math.PI / 2 : 0;
        const angle = (probeStart.yaw + 90) * Math.PI / 180 + turn;
        // During a hold there is no course to follow. Probe all four directions
        // with normal movement input, even on a ledge with no walkable route.
        // Cage spawns can be isolated one-block parkour pillars. A floor-only
        // route search sends the runner back and forth on the same pillar.
        const leap = recovering && state.game === 'parkourtag' && movement.player.onGround;
        const path = leap ? { angle, jump:true } : handoff ? { angle, jump: movement.player.onGround && movement.player.isCollidedHorizontally }
          : movement.walkingHeading(angle, index % 2 ? -1 : 1);
        if (!spectator && recovering && path && elapsed % 8 === 0 && settings.action === 'game') {
          swing(movement);
          record('actionTypes', 'swing');
          result.actionPackets += 1;
        }
        if ((recovering || elapsed < 20) && path && (recovering || handoff || !path.jump)) {
          if (path.jump) movement.intent.jump = true;
          movement.write('position_look', { ...position, yaw: path.angle * 180 / Math.PI - 90,
            x: position.x + Math.cos(path.angle), z: position.z + Math.sin(path.angle) });
        }
      }
    }
    probes?.recovery(tick, position, movement.worldName, movement.bounds?.minY);
    probes?.movement(tick, position, movement.keys.forward, movement.unobstructed);
    const { x, z } = position;
    movement.inventory.slots = state.inventorySlots;
    if (movement.boat && !canDrive()) movement.stopDriving();
    else movement.tick(position, state.hotbar[state.heldSlot], state.inventorySlots[45]);
    displaced = Math.hypot(position.x - x, position.z - z) >= 0.02;
    // Since 26.3 the server rejects a second position before a client tick-end boundary.
    client.write('tick_end', {});
  });
  client.on('success', packet => {
    connectionUuid = packet.uuid || null;
    state.serverUuid = connectionUuid;
    teamTracker.setSelf(state.name || packet.username || null, connectionUuid);
    if (connectionUuid && !state.uuidHistory.includes(connectionUuid)) {
      if (longRunning) pushBounded(state.uuidHistory, connectionUuid, 16);
      else state.uuidHistory.push(connectionUuid);
    }
  });
  client.on('player_info', packet => teamTracker.onPlayerInfo(packet));
  client.on('player_remove', packet => teamTracker.onPlayerRemove(packet));
  client.on('experience', packet => {
    if (Number.isFinite(packet.level)) state.xpLevel = packet.level;
    if (Number.isFinite(packet.experienceBar)) state.xpBar = packet.experienceBar;
  });
  client.on('world_particles', packet => {
    // SkyWars / SkyBlockle draw their custom cylindrical/vertical border via red dust particles.
    const kind = String(packet?.particle?.type ?? packet?.particle?.name ?? '').toLowerCase();
    if (kind.includes('dust') && [packet.x, packet.y, packet.z].every(Number.isFinite)) {
      state.lastDustBorder = { x: packet.x, y: packet.y, z: packet.z, tick };
    }
  });
  // Optional packet-level evidence uses the same decoded positions as aiming and navigation.
  function playerPacket(kind, entity, distance = 0) {
    if (entity?.type !== 'player' || !settings.onPlayerPacket) return;
    const { entityId, x, y, z } = entity;
    settings.onPlayerPacket(state, { kind, entityId, x, y, z, distance });
  }
  function spawnEntity(packet, type) {
    if (!Number.isInteger(packet.entityId)) return;
    state.entities.set(packet.entityId, { ...packet, type });
    if (state.vehicleId === packet.entityId) {
      state.entities.get(packet.entityId).occupied = true;
      setVehicle(packet.entityId, state.vehiclePassenger);
    }
    playerPacket('spawn_entity', state.entities.get(packet.entityId));
    serverEvidence('entity-spawn');
    state.observations.entitySpawns += 1;
    evidence('entities', { event: 'spawn', entityId: packet.entityId, type });
  }
  client.on('spawn_entity', p => spawnEntity(p, data.entities[p.type]?.name || p.type));
  client.on('named_entity_spawn', p => spawnEntity(p, 'player'));
  client.on('entity_equipment', p => {
    if (p.entityId === movement.entityId) {
      const boots = p.equipments.find(e => e.slot === 2);
      if (boots) movement.leatherBoots = itemName(boots.item) === 'leather_boots';
    }
    const entity = state.entities.get(p.entityId);
    if (entity?.type !== 'player' && entity?.type !== 'mannequin') return;
    for (const { slot, item } of p.equipments) {
      if (slot === 3 && itemName(item) !== 'ice') entity.legColor = dyedColor(item);
      if (slot === 4) entity.chestplate = itemName(item);
      if (slot === 5) {
        entity.helmet = itemName(item);
        const hc = dyedColor(item);
        if (hc != null) entity.helmetColor = hc;
      }
      if (slot === 0) entity.hand = itemName(item);
    }
  });
  client.on('entity_metadata', p => {
    const entity = state.entities.get(p.entityId);
    if (!entity) return;
    for (const entry of p.metadata) {
      if ((automatic || profile.game === 'craftingfeast') && entry.key === 2) entity.customName = packetText(entry.value);
      if (entity.type === 'text_display' && entry.type === 'component') entity.text = packetText(entry.value);
      if (entity.type === 'block_display' && entry.type === 'block_state') {
        const block = data.blocksByStateId[entry.value]?.name;
        if (hunting() && block !== entity.displayBlock) {
          if (block === 'ice') serverEvidence('freeze');
          if (block === 'blue_ice') serverEvidence('elimination');
        }
        entity.displayBlock = block;
      }
      if (entry.key === 0) entity.flags = entry.value;
      if (entity.type === 'interaction') {
        if (entry.key === 8) entity.width = entry.value;
        if (entry.key === 9) entity.height = entry.value;
      }
      if ((entity.type === 'item_display' || entity.type === 'item') && entry.type === 'item_stack')
        entity.displayItem = itemName(entry.value);
    }
  });
  client.on('entity_status', packet => {
    const entity = state.entities.get(packet.entityId);
    if (entity && packet.entityStatus === 3) entity.dead = true;
  });
  client.on('set_passengers', p => {
    const entity = state.entities.get(p.entityId);
    if (entity) entity.occupied = p.passengers.length > 0;
    const seat = p.passengers.indexOf(state.entityId);
    if (seat >= 0) setVehicle(p.entityId, seat > 0);
    else if (state.vehicleId === p.entityId) setVehicle(null);
  });
  client.on('entity_destroy', packet => {
    const entities = packet.entityIds || packet.entities || [];
    if (entities.length) serverEvidence('entity-destroy');
    state.observations.entityDestroys += entities.length;
    evidence('entities', { event: 'destroy', entityIds: entities.slice(0, 16) });
    if (entities.includes(state.vehicleId)) setVehicle(null);
    for (const entityId of entities) {
      playerPacket('entity_destroy', state.entities.get(entityId));
      state.entities.delete(entityId);
    }
  });
  // Keep tracked entity positions current for aim/reach decisions.  These are
  // pure observation packets; the harness never derives a target of its own.
  const moveEntity = (packet, absolute, kind) => {
    if (!Number.isInteger(packet.entityId)) return;
    const entity = state.entities.get(packet.entityId);
    if (!entity) return;
    const { x, y, z } = entity;
    const delta = packet.delta || packet;
    for (const [i, key] of ['x', 'y', 'z'].entries()) {
      if (absolute && Number.isFinite(packet[key])) {
        entity[key] = packet[key] + ((packet.flags & (1 << i)) ? entity[key] : 0);
      } else if (!absolute && Number.isFinite(delta['d' + key.toUpperCase()])) {
        entity[key] += delta['d' + key.toUpperCase()];
      }
    }
    if (settings.onPlayerPacket)
      playerPacket(kind, entity, Math.hypot(entity.x - x, entity.y - y, entity.z - z));
    if (entity.type === 'block_display' && entity.entityId === state.vehicleId && position) {
      for (const key of ['x', 'y', 'z']) position[key] = entity[key];
      movement.player?.pos.set(entity.x, entity.y, entity.z);
    }
    if (Number.isFinite(packet.yaw)) entity.yaw = packet.yaw;
    if (Number.isFinite(packet.pitch)) entity.pitch = packet.pitch;
  };
  client.on('rel_entity_move', packet => moveEntity(packet, false, 'rel_entity_move'));
  client.on('entity_move_look', packet => moveEntity(packet, false, 'entity_move_look'));
  client.on('entity_teleport', packet => moveEntity(packet, true, 'entity_teleport'));
  client.on('sync_entity_position', packet => {
    const path = packet.position.path;
    const end = path.endPosition || path.steps?.at(-1)?.position;
    if (end) moveEntity({ ...end, entityId: packet.entityId }, true, 'sync_entity_position');
  });
  client.on('block_change', packet => {
    const location = packet.location || packet.position;
    if (!location || !Number.isInteger(location.x) || !Number.isInteger(location.y) || !Number.isInteger(location.z)) return;
    // Keep one server-observed block as a legal target for BuildMart-style
    // profiles.  Never invent a coordinate when the server has not sent one.
    state.targetBlock = { x: location.x, y: location.y, z: location.z };
    rememberBlock(location);
    serverEvidence('block-change');
    state.blockChanges = (state.blockChanges || 0) + 1;
    state.observations.blockChanges += 1;
    evidence('blocks', { event: 'change', location, type: packet.type ?? packet.blockStateId });
  });
  client.on('multi_block_change', packet => {
    serverEvidence('block-change');
    state.observations.blockChanges += Array.isArray(packet.records) ? packet.records.length : 1;
    evidence('blocks', { event: 'multi-change', count: Array.isArray(packet.records) ? packet.records.length : 1 });
  });
  client.on('open_window', packet => {
    state.window = { ...packet, awaitingItems: true };
    evidence('windows', { event: 'open', windowId: packet.windowId, type: packet.type, title: packet.title });
    observe('open_window', packet);
  });
  client.on('close_window', () => { state.window = null; });
  // An open container shows the player's own 36 slots after its own. The server
  // reports changes there under the container's id, not under window 0.
  const updateWindow = (slot, item) => {
    const window = state.window;
    window.items[slot] = item && item.itemCount !== 0 ? { ...item, name: itemName(item) } : null;
    const own = slot - (window.items.length - 36);
    if (own >= 0) updateInventory(own + 9, item);
  };
  const updateInventory = (slot, item) => {
    if (!Number.isInteger(slot)) return;
    const stack = item && item.itemCount !== 0 ? { ...item, name: itemName(item) } : null;
    state.inventorySlots[slot] = stack;
    if (slot === 8) movement.leatherBoots = stack?.name === 'leather_boots';
    if (slot >= 36 && slot <= 44) state.hotbar[slot - 36] = stack;
  };
  client.on('set_player_inventory', ({ slotId, contents }) => {
    if (slotId === 40) updateInventory(45, contents);
    if (slotId >= 36 && slotId <= 39) updateInventory(44 - slotId, contents);
    if (slotId >= 0 && slotId < 36) {
      serverEvidence('item');
      updateInventory(slotId < 9 ? 36 + slotId : slotId, contents);
    }
  });
  client.on('held_item_slot', ({ slot }) => { state.heldSlot = slot; });
  client.on('set_slot', packet => {
    serverEvidence('item');
    if (packet.windowId === 0) state.inventoryStateId = packet.stateId;
    if (state.window && packet.windowId === state.window.windowId && Number.isInteger(packet.stateId))
      state.window.stateId = packet.stateId;
    if (packet.windowId === 0) updateInventory(packet.slot, packet.item);
    else if (state.window?.items && packet.windowId === state.window.windowId) {
      updateWindow(packet.slot, packet.item);
      state.window.revision += 1;
    }
    evidence('items', { event: 'slot', windowId: packet.windowId, slot: packet.slot, item: packet.item });
  });
  client.on('window_items', packet => {
    serverEvidence('item');
    if (packet.windowId === 0) state.inventoryStateId = packet.stateId;
    if (state.window && packet.windowId === state.window.windowId && Number.isInteger(packet.stateId))
      state.window.stateId = packet.stateId;
    if (packet.windowId === 0) {
      const slots = packet.items || packet.slots || [];
      slots.forEach((item, slot) => updateInventory(slot, item));
    } else if (state.window && packet.windowId === state.window.windowId && packet.items?.length > 36) {
      state.window.awaitingItems = false;
      state.window.items = new Array(packet.items.length).fill(null);
      packet.items.forEach((item, slot) => updateWindow(slot, item));
      state.window.revision = (state.window.revision ?? 0) + 1;
    }
    evidence('items', { event: 'window', windowId: packet.windowId, count: (packet.items || packet.slots || []).length });
  });
  client.on('scoreboard_score', packet => {
    if (typeof packet.scoreName !== 'string' || typeof packet.itemName !== 'string') return;
    const objective = state.scores[packet.scoreName] || (state.scores[packet.scoreName] = {});
    serverEvidence('scoreboard');
    objective[packet.itemName] = packet.value;
    if (collectDiagnostics) {
      const recordEntry = {
        game: state.game, spectatorActions: state.spectatorActions ?? 0,
        objective: packet.scoreName,
        entry: packet.itemName,
        value: packet.value,
        phase: state.phase,
        stage: state.stage, round: state.round, role: state.role, serverTick: state.serverTick,
        at: new Date().toISOString(),
      };
      if (longRunning) pushBounded(state.scoreHistory, recordEntry, competitionMode ? 256 : 4096);
      else state.scoreHistory.push(recordEntry);
    }
    increment('scorePackets');
  });
  client.on('scoreboard_objective', packet => {
    if (typeof packet.name === 'string' || typeof packet.objective === 'string') {
      serverEvidence('scoreboard');
      state.observations.scoreboardObjectives += 1;
      const objective = packet.name || packet.objective;
      state.scoreObjectives = state.scoreObjectives || {};
      state.scoreObjectives[objective] = packet.mode ?? packet.action ?? null;
    }
  });
  client.on('teams', packet => {
    teamTracker.onTeamPacket(packet);
    state.teamName = teamTracker.ownTeam();
    state.observations.teamPackets += 1;
    if (collectDiagnostics) {
      const entry = {
        name: packet.team ?? packet.name ?? null,
        mode: packet.mode ?? packet.action ?? null,
        players: Array.isArray(packet.players) ? packet.players.slice(0, 64) : [],
      };
      if (longRunning) pushBounded(state.teamHistory, entry);
      else if (state.teamHistory.length < 256) state.teamHistory.push(entry);
    }
    if (currentReconnect) {
      currentReconnect.teamPacketsAfter = Math.max(0,
        state.observations.teamPackets - currentReconnect.teamPacketsBefore);
    }
  });
  const sidebar = trackViewerPackets(client, state, data, { collectDiagnostics });
  client.on('game_state_change', packet => {
    if (packet.reason != null && ![3, 'change_game_mode'].includes(packet.reason)) return;
    const mode = packet.gameMode ?? packet.gamemode ?? packet.mode;
    if (mode != null) state.projectedMode = mode;
    if (mode != null && state.gameModeHistory.length < 64) state.gameModeHistory.push(mode);
    if (currentReconnect) {
      currentReconnect.gameModePacketsAfter = Math.max(0,
        state.gameModeHistory.length - currentReconnect.gameModePacketsBefore);
    }
  });
  client.on('advancements', packet => {
    if (packet.reset) toasts.clear();
    for (const key of packet.identifiers || []) toasts.delete(key);
    for (const entry of packet.advancementMapping || []) {
      const display = entry.value?.displayData;
      if (display?.flags?.show_toast) toasts.set(entry.key, packetText(display.title));
    }
    if (packet.reset) return;
    for (const { key, value } of packet.progressMapping || []) {
      if (toasts.has(key) && value.some(c => c.criterionProgress != null)) state.lastToast = toasts.get(key);
    }
  });
  client.on('clear_titles', () => { state.lastTitle = state.lastSubtitle = ''; });
  for (const packetName of ['system_chat', 'action_bar', 'set_title_text', 'set_title_subtitle', 'scoreboard_objective', 'scoreboard_score', 'teams']) {
    client.on(packetName, packet => {
      if (['system_chat', 'action_bar', 'set_title_text', 'set_title_subtitle'].includes(packetName)) {
        evidence('messages', { packet: packetName, text: packet.content ?? packet.text ?? packet.title ?? packet });
        const rendered = packetText(packet.content ?? packet.text ?? packet.title ?? packet);
        if (packetName === 'set_title_text') state.lastTitle = rendered;
        else if (packetName === 'set_title_subtitle') state.lastSubtitle = rendered;
        else if (packetName === 'action_bar') state.lastActionBar = rendered;
        else if (packetName === 'system_chat' && rendered) pushBounded(state.recentChat, rendered, 24);
      }
      if (packetName === 'set_title_text' && state.game === 'dodgebolt' && state.stage === 'PROGRESS') {
        const title = packetText(packet).replace(/§./g, '');
        if (title.includes('比赛暂停')) {
          refereePaused = true;
          movement.beginDecision();
          movement.pendingAction = null;
        } else if (title.includes('比赛恢复')) refereePaused = false;
      }
      observe(packetName, packet);
    });
  }
  client.on('boss_bar', packet => probes?.boss(packet, tick));
  client.on('custom_payload', packet => observe('custom_payload', packet));
  client.on('login', packet => {
    registerTelemetry(client, competitionMode || settings.subscribeBotState === true);
    teamTracker.reset();
    teamTracker.setSelf(state.name || settings.username || null, connectionUuid);
    if (state.pendingReconnect) {
      currentReconnect = {
        ...state.pendingReconnect,
        uuidAfter: connectionUuid,
        identityPreserved: !!connectionUuid && state.pendingReconnect.uuidBefore === connectionUuid,
        teamPacketsAfter: 0,
        gameModePacketsAfter: 0,
        worldReadyAfter: false,
      };
      if (longRunning) pushBounded(state.reconnectHistory, currentReconnect, 64);
      else state.reconnectHistory.push(currentReconnect);
      awaitingReconnectTimer = true;
      state.pendingReconnect = null;
    }
    resetWorld(state.loggedIn === true);
    loginSync = !!packet?.worldState || settings.identityMode === 'cc-web';
    state.dead = false;
    state.respawnRequested = false;
    state.entityId = packet?.entityId ?? null;
    state.active = true;
    increment('playLogins');
    if (!state.loggedIn) {
      state.loggedIn = true;
      if (state.playLogins === 1) result.loggedIn += 1;
    }
  });
  client.on('update_health', packet => {
    if (Number.isFinite(packet.health)) state.health = packet.health;
    if (Number.isFinite(packet.food)) state.food = packet.food;
    if (packet.health <= 0) died();
  });
  client.on('death_combat_event', packet => {
    if (state.entityId != null && packet.playerId === state.entityId) died();
  });
  client.on('respawn', () => {
    if (state.dead) increment('deathRespawns');
    increment('respawnPackets');
    state.dead = false;
    state.respawnRequested = false;
    resetWorld(true);
  });
  client.on('start_configuration', () => {
    if (!settings.recipeBook) recipeBook?.clear();
    resetWorld(false);
  });
  const readyWhenTerrainArrives = () => {
    if (pendingConfirm != null || state.worldReady || state.dead || !position || !movement.column(position.x, position.z)) return;
    if (!loadingAcknowledged) {
      client.write('player_loaded', {});
      loadingAcknowledged = true;
    }
    state.worldReady = true;
    state.world = movement.worldName;
    state.lobbyWorld ??= state.world;
    if (currentReconnect) currentReconnect.worldReadyAfter = true;
    loop.start();
  };
  client.on('map_chunk', readyWhenTerrainArrives);
  client.on('player_rotation', packet => {
    if (position && movement.player) movement.rotate(position, packet, pendingConfirm == null);
  });
  client.on('position', packet => {
    const previous = position || { x: 0, y: 0, z: 0, yaw: 0, pitch: 0 };
    const next = {};
    for (const key of ['x', 'y', 'z', 'yaw', 'pitch']) {
      next[key] = packet[key] + (packet.flags?.[key] ? previous[key] : 0);
    }
    if (!Object.values(next).every(Number.isFinite)) throw new Error('invalid server position');
    if (position && state.role === 'SPECTATOR'
        && Math.hypot(next.x - previous.x, next.y - previous.y, next.z - previous.z) >= 3
        && cutConnection('blink')) return;
    const keys = movement.keys;
    const from = position || lastPosition;
    probes?.teleport(tick, from, next, lastWorld, movement.worldName,
      displaced || keys.forward || keys.backward || keys.left || keys.right || movement.destination != null);
    displaced = false;
    position = lastPosition = next;
    lastWorld = movement.worldName;
    movement.teleport(next, packet);
    teleportSerial++;
    if (state.stage === 'PROGRESS') probeStart = null;
    if (profile.game !== 'hotycodydusky' || !origin || Math.hypot(previous.x - next.x, previous.z - next.z) > 8) {
      origin = { ...next };
      step = 0;
    }
    // Paper 26.3 runs the confirmation itself through the movement check. Give
    // login a server tick boundary before acknowledging the newest spawn.
    state.worldReady = false;
    if (!movement.column(next.x, next.z) || loginSync) stopActions();
    const confirmation = Object.freeze({ teleportId: packet.teleportId, ...next });
    const confirm = () => {
      if (position !== next || state.stopRequested || client.state !== 'play') return;
      pendingConfirm = null;
      loginSync = false;
      client.write('teleport_confirm', confirmation);
      client.write('tick_end', {});
      result.teleportConfirmations += 1;
      state.teleportConfirmations = (state.teleportConfirmations || 0) + 1;
      settleTicks = loop.ready ? 2 : 0;
      readyWhenTerrainArrives();
    };
    if (loginSync) pendingConfirm = timers.setTimeout(confirm, 500);
    else confirm();
  });
  client.on('show_dialog', packet => {
    const text = JSON.stringify(packet.dialog || packet);
    const register = text.includes('prejoin-register/submit');
    if (!register && !text.includes('prejoin-login/submit')) return;
    if (client.state === 'play' && !pendingConfirm) {
      loginSync = true;
      settleTicks = 20;
    }
    client.write('custom_click_action', {
      id: register ? 'authme:prejoin-register/submit' : 'authme:prejoin-login/submit',
      nbt: dialogNbt(register
        ? { password: settings.password, confirm: settings.password }
        : { password: settings.password }),
    });
    result.authDialogSubmissions += 1;
    state.authDialogSubmissions = (state.authDialogSubmissions || 0) + 1;
  });
  client.on('ping', ({ id }) => { if (client.state === 'play') client.write('pong', { id }); });
  client.on('keep_alive', () => {
    state.keepAliveRequests = (state.keepAliveRequests || 0) + 1;
    state.lastKeepAliveAt = new Date().toISOString();
  });
  client.on('keepAliveTimeout', details => { state.keepAliveDiagnostics = details; });
  client.on('end', reason => {
    state.disconnectReason = reason;
    state.keepAliveDiagnostics = state.keepAliveDiagnostics || client._keepAliveDiagnostics || null;
    cancelInjection();
    if (state.loggedIn && !state.stopRequested && !state.pendingReconnect) {
      state.pendingReconnect = {
        phase: state.injectedPhase || state.phase || 'WAITING',
        roleBefore: state.role, roundBefore: state.round,
        uuidBefore: connectionUuid,
        teamPacketsBefore: state.observations.teamPackets,
        gameModePacketsBefore: state.gameModeHistory.length,
      };
    }
    state.injectedPhase = null;
    currentReconnect = null;
    connectionUuid = null;
    state.active = false;
    inactive();
    state.finale = state.participant = null;
    // Test clients retain their phase for fault recovery. Competition seats
    // require a fresh role before resuming gameplay after reconnect.
    resetWorld(!competitionMode, true);
    if (competitionMode) {
      state.loggedIn = state.dead = state.transferring = false;
      state.game = state.detectedGame = state.phaseSource = null;
      state.matchState = matchFsm.sync({ phase: 'WAITING' });
    }
  });
  function observe(packetName, packet) {
    if (automatic && phaseTracker.source !== 'telemetry' && ['action_bar', 'set_title_text', 'set_title_subtitle'].includes(packetName)) {
      const game = announcedGame(packetName, packetText(packet));
      if (game !== undefined && game !== state.detectedGame) {
        profile = actionProfile({ ...settings, game });
        state.detectedGame = game;
        state.gameWorld = movement.worldName;
        phaseTracker = new PhaseTracker(profile.markers);
        memory = {};
      }
    }
    const prevGame = state.game || state.detectedGame || null;
    const prevRound = state.round;
    const transition = phaseTracker.observe(packetName, packet);
    state.phase = phaseTracker.phase;
    if (packetName === 'custom_payload' && phaseTracker.source === 'telemetry') {
      const { stage, ruleIntroduction, totalRounds, timerRemaining, serverTick, movementFrozen, finale, participant } = phaseTracker;
      Object.assign(state, {
        stage: stage || phaseTracker.phase,
        ruleIntroduction, totalRounds, timerRemaining, serverTick, movementFrozen,
        finale, participant,
      });
      const sample = phaseTracker.timerSamples.at(-1);
      if (sample && sample !== state.timerSamples?.at(-1)) {
        // A role-only frame often precedes the first remaining-time sample.
        if (awaitingReconnectTimer) {
          sample.reconnected = true;
          awaitingReconnectTimer = false;
        }
        probes?.timer(sample);
        settings.onSample?.({ server: phaseTracker.server, serverTick, ts: sample.ts });
      }
    }
    if (transition?.source === 'telemetry') {
      const { game, map, role, round } = transition;
      if (currentReconnect && !currentReconnect.roleAfter)
        Object.assign(currentReconnect, { roleAfter: role, roundAfter: round });
      Object.assign(state, {
        game, map, role, round, server: transition.server, frameTime: Date.now(),
        stage: transition.stage || transition.to, phaseSource: 'telemetry',
        finale: transition.finale ?? null, participant: transition.participant ?? null,
      });
      if (role === 'SPECTATOR' && cutConnection('spectator')) return;
      if (prevGame === 'craftingfeast' && game !== 'craftingfeast' && !settings.recipeBook) {
        recipeBook?.clear();
      }
      if (automatic) {
        profile = actionProfile({ ...settings, game });
        state.detectedGame = game;
        state.gameWorld = movement.worldName;
      }
    }
    if (transition) {
      if (hunting() && (transition.from !== 'PROGRESS' || prevRound !== state.round)) hunt.resetRound();
      if (!canDrive()) movement.stopDriving();
      squad?.updateMember(botId, { spectator: state.role === 'SPECTATOR' });
      squad?.observeStage(botId, transition);
      probeStart = null;
      if (state.stage !== 'PROGRESS') refereePaused = false;
      probes?.phaseChanged();
      expectCommands(settings, index, transition, state, refereePaused);
      settings.onTransition?.({ name: state.name, transition });
      cadenceLeft = 0;
      movement.pendingAction = null;
      pickaxe.cancel();
      movement.navigator.reset();
      memory = {};
      if (longRunning) pushBounded(state.phaseTransitions, transition, competitionMode ? 32 : 512);
      else state.phaseTransitions.push(transition);
      if (transition.to === 'WAITING') {
        state.recentChat = [];
        if (Array.isArray(state.timerSamples)) state.timerSamples = [];
        if (prevGame === 'craftingfeast' && !settings.recipeBook) recipeBook?.clear();
      }
      if (transition.to === 'VOTING') state.voteSent = false;
      if (transition.to === 'PREPARATION') {
        state.menuSent = false;
      }
      state.matchState = matchFsm.sync({
        phase: state.phase,
        stage: state.stage,
        role: state.role,
        dead: state.dead,
        worldReady: state.worldReady,
        ruleIntroduction: state.ruleIntroduction,
        movementFrozen: state.movementFrozen,
      });
      cancelInjection();
      const phase = disconnectAt(settings, index, transition, state);
      if (phase) {
        disconnectTimer = timers.setTimeout(() => {
          disconnectTimer = null;
          if (state.stopRequested || !state.active || trigger(state) !== phase) return;
          state.injectedDisconnectPhases.add(phase);
          beginFault(state, 'disconnect', transition, { paused: refereePaused });
          state.injectedPhase = phase;
          pushBounded(state.chaosEvents ??= [], { action: 'disconnect', game: state.game, phase, tick, round: state.round, role: state.role, at: Date.now() });
          increment('injectedDisconnects');
          client.end('harness phase disconnect');
        }, settings.disconnectDelayMs || 0);
      }
    }
  }
  function hunting() {
    return profile.game === 'frosthunter' && state.phase === 'PROGRESS';
  }
  const hunt = trackFrostHunter(client, state, hunting, serverEvidence);
  return cleanup;
}

function successfulRun(states, result) {
  return states.length === result.count
    && states.every(state => state.loggedIn && state.active && state.worldReady && !state.dead
      && (state.uuidHistory || []).length <= 1)
    && result.fatalErrors.length === 0;
}

module.exports = { attachClient, successfulRun };
