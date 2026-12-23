const { registerTelemetry, swing } = require('./packets');
const { Probes, append, trackViewerPackets } = require('./probes');
const { spectatorProbe } = require('./profiles/spectator-probe');
const { beginFault, expectCommands, disconnectAt, trigger } = require('./chaos');
const { ClientMovement, TickLoop } = require('./movement');
const { VerificationPickaxe } = require('./profiles/verification-pickaxe');
const { actionProfile, announcedGame, runProfileTick } = require('./profiles');
const { packetText, PhaseTracker } = require('./phase');
const { RecipeBook } = require('./profiles/feast-recipes');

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
  const movement = new ClientMovement(client, version);
  const automatic = settings.action === 'game' && !settings.game;
  const recipeBook = settings.feast && new RecipeBook(client, data);
  if (settings.feast) state.feastLog ??= [];
  let profile = actionProfile(settings);
  let memory = {};
  let tick = state.clientTick ?? 0;
  const probes = new Probes(state);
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
  let loadingAcknowledged = false;
  let step = 0;
  let sequence = 0;
  const initialPhase = state.phase || 'WAITING';
  let phaseTracker = new PhaseTracker(profile.markers, initialPhase);
  state.phase = phaseTracker.phase;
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
      const phases = state.mechanismPhases[value] || (state.mechanismPhases[value] = {});
      const phase = state.phase || 'WAITING';
      phases[phase] = (phases[phase] || 0) + 1;
      return;
    }
    if (key === 'actionTypes') {
      if (state.stage === 'PROGRESS' && state.role === 'PLAYER' && value !== 'look') state.playActions = (state.playActions || 0) + 1;
      state.actionTypes[value] = (state.actionTypes[value] || 0) + 1;
      const phases = state.actionPhases[value] || (state.actionPhases[value] = {});
      const phase = state.phase || 'WAITING';
      phases[phase] = (phases[phase] || 0) + 1;
      return;
    }
    state[key] = (state[key] || 0) + 1;
  };
  const evidence = (key, value) => {
    const list = state.evidence[key] || (state.evidence[key] = []);
    if (list.length < 32) list.push(compactPacketValue(value));
  };
  const serverEvidence = key => {
    state.serverEvidence[key] = (state.serverEvidence[key] || 0) + 1;
    const phases = state.serverEvidencePhases[key] || (state.serverEvidencePhases[key] = {});
    const phase = state.phase || 'WAITING';
    phases[phase] = (phases[phase] || 0) + 1;
  };
  const nextSequence = () => ++sequence;
  const entityLocation = entityId => {
    const entity = state.entities.get(entityId);
    if (!entity || ![entity.x, entity.y, entity.z].every(Number.isFinite)) return { x: 0, y: 0, z: 0 };
    return { x: entity.x, y: entity.y, z: entity.z };
  };
  const nearestEntity = (maxDistance = Infinity, allowedTypes = null) => {
    const candidates = [...state.entities.entries()]
      .filter(([entityId, entity]) => entityId !== state.entityId && !entity.dead)
      .filter(([, entity]) => !Array.isArray(allowedTypes) || allowedTypes.length === 0
        || allowedTypes.includes(String(entity.type ?? entity.entityType ?? '').toLowerCase()))
      .map(([entityId, entity]) => {
        const hasPosition = [entity.x, entity.y, entity.z].every(Number.isFinite);
        const distance = hasPosition && position
          ? Math.hypot(entity.x - position.x, entity.y - position.y, entity.z - position.z)
          : 0;
        return { entityId, distance, hasPosition };
      })
      // Once we know our own position, ignore entities the server has not
      // positioned yet: an unpositioned target cannot be aimed or reached.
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
  const stopActions = () => loop.stop();
  const cancelInjection = () => {
    if (disconnectTimer != null) timers.clearTimeout(disconnectTimer);
    disconnectTimer = null;
  };
  const cleanup = () => {
    stopActions();
    cancelInjection();
  };
  const resetWorld = (preservePhase = false, disconnecting = false) => {
    stopActions();
    position = null;
    origin = null;
    loadingAcknowledged = false;
    step = 0;
    state.worldReady = false;
    state.voteSent = false;
    state.targetBlock = null;
    state.recentBlocks = [];
    state.entities.clear();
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
        timerRemaining: null, totalRounds: null, ruleIntroduction: false });
    }
    state.phase = phaseTracker.phase;
  };
  const died = () => {
    if (!state.active || client.state !== 'play' || state.stopRequested) return;
    if (!state.dead) {
      increment('deaths');
      state.lastDeathAt = new Date().toISOString();
    }
    pickaxe.cancel();
    state.dead = true;
    state.worldReady = false;
    stopActions();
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
    const pending = movement.pendingAction;
    movement.pendingAction = null;
    pending?.();
    state.clientTick = ++tick;
    const spectator = state.role === 'SPECTATOR';
    const probing = spectator && (settings.spectatorProbe || settings.action === 'spectator-probe');
    if (--cadenceLeft <= 0) {
      cadenceLeft = probing ? 1 : Math.max(1, Math.round((profile.cadenceMs || 50) / 50));
      movement.beginDecision();
      step += 1;
      if (probing || (!refereePaused && !spectator && settings.action === 'game')) {
        const actionContext = {
          client: movement,
          index,
          step,
          phase: state.phase,
          position: { ...position },
          origin,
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
          pickaxe,
          walkingHeading: (angle, side) => movement.walkingHeading(angle, side),
          fleeFrom: (threats, bearing) => movement.navigator.escapeHeading(movement.player, threats, bearing, tick),
          navigate: (goal, mode, approach) => movement.navigator.heading(movement.player, goal, mode, tick, approach),
          feast: settings.feast && { ...settings.feast, log: state.feastLog },
          recipeBook,
          closeWindow: () => { state.window = null; },
          afterMove: (fn, target) => {
            const decision = memory, slot = state.heldSlot, item = state.hotbar[slot], role = state.hotbar[4];
            movement.intent.afterMove = () => {
              if (decision !== memory || role !== state.hotbar[4] || slot !== state.heldSlot
                || state.hotbar[slot] !== item) return;
              const hit = target && movement.crosshairIntersection(target, state.entities);
              if (!target || hit) fn(hit);
            };
          },
          hotbar: state.hotbar,
          inventory: state.inventorySlots,
          heldSlot: state.heldSlot,
          gameMode: state.projectedMode,
          selectHeldSlot,
          allowWorldMutation: settings.allowWorldMutation === true,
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
    const handoff = settings.verifyUxProbes && probes.handoff?.game === state.game &&
      ['HELD_INTERMISSION','SCHEDULE_COUNTDOWN'].includes(state.stage);
    // A reserved survivor is a managed spectator during the hold. Test flight
    // there while keeping all gameplay input disabled for spectator roles.
    if (!refereePaused && (!spectator || handoff) && (recovering || handoff || settings.verifyUxProbes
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
    probes.recovery(tick, position, movement.worldName, movement.bounds?.minY);
    probes.movement(tick, position, movement.keys.forward, movement.unobstructed);
    const { x, z } = position;
    movement.tick(position, state.hotbar[state.heldSlot], state.inventorySlots[45]);
    displaced = Math.hypot(position.x - x, position.z - z) >= 0.02;
    // Since 26.3 the server rejects a second position before a client tick-end boundary.
    client.write('tick_end', {});
  });
  client.on('success', packet => {
    connectionUuid = packet.uuid || null;
    state.serverUuid = connectionUuid;
    if (connectionUuid && !state.uuidHistory.includes(connectionUuid)) state.uuidHistory.push(connectionUuid);
  });
  function spawnEntity(packet, type) {
    if (!Number.isInteger(packet.entityId)) return;
    state.entities.set(packet.entityId, { ...packet, type });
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
      if (slot === 5) entity.helmet = itemName(item);
      if (slot === 0) entity.hand = itemName(item);
    }
  });
  client.on('entity_metadata', p => {
    const entity = state.entities.get(p.entityId);
    if (!entity) return;
    for (const entry of p.metadata) {
      if ((automatic || profile.game === 'craftingfeast') && entry.key === 2) entity.customName = packetText(entry.value);
      if (entity.type === 'text_display' && entry.type === 'component') entity.text = packetText(entry.value);
      if (entry.key === 0) entity.flags = entry.value;
      if ((entity.type === 'item_display' || entity.type === 'item') && entry.type === 'item_stack')
        entity.displayItem = itemName(entry.value);
    }
  });
  client.on('entity_status', packet => {
    const entity = state.entities.get(packet.entityId);
    if (entity && packet.entityStatus === 3) entity.dead = true;
  });
  client.on('entity_destroy', packet => {
    const entities = packet.entityIds || packet.entities || [];
    if (entities.length) serverEvidence('entity-destroy');
    state.observations.entityDestroys += entities.length;
    evidence('entities', { event: 'destroy', entityIds: entities.slice(0, 16) });
    for (const entityId of entities) state.entities.delete(entityId);
  });
  // Keep tracked entity positions current for aim/reach decisions.  These are
  // pure observation packets; the harness never derives a target of its own.
  const moveEntity = (packet, absolute) => {
    if (!Number.isInteger(packet.entityId)) return;
    const entity = state.entities.get(packet.entityId);
    if (!entity) return;
    const delta = packet.delta || packet;
    for (const [i, key] of ['x', 'y', 'z'].entries()) {
      if (absolute && Number.isFinite(packet[key])) {
        entity[key] = packet[key] + ((packet.flags & (1 << i)) ? entity[key] : 0);
      } else if (!absolute && Number.isFinite(delta['d' + key.toUpperCase()])) {
        entity[key] += delta['d' + key.toUpperCase()];
      }
    }
    if (Number.isFinite(packet.yaw)) entity.yaw = packet.yaw;
    if (Number.isFinite(packet.pitch)) entity.pitch = packet.pitch;
  };
  client.on('rel_entity_move', packet => moveEntity(packet, false));
  client.on('entity_move_look', packet => moveEntity(packet, false));
  client.on('entity_teleport', packet => moveEntity(packet, true));
  client.on('sync_entity_position', packet => {
    const path = packet.position.path;
    const end = path.endPosition || path.steps?.at(-1)?.position;
    if (end) moveEntity({ ...end, entityId: packet.entityId }, true);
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
    state.window = packet;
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
    state.scoreHistory.push({
      game: state.game, spectatorActions: state.spectatorActions ?? 0,
      objective: packet.scoreName,
      entry: packet.itemName,
      value: packet.value,
      phase: state.phase,
      stage: state.stage, round: state.round, role: state.role, serverTick: state.serverTick,
      at: new Date().toISOString(),
    });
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
    state.observations.teamPackets += 1;
    if (state.teamHistory.length < 256) {
      state.teamHistory.push({
        name: packet.name || null,
        mode: packet.mode ?? packet.action ?? null,
        players: Array.isArray(packet.players) ? packet.players.slice(0, 64) : [],
      });
    }
    if (currentReconnect) {
      currentReconnect.teamPacketsAfter = Math.max(0,
        state.observations.teamPackets - currentReconnect.teamPacketsBefore);
    }
  });
  trackViewerPackets(client, state, data);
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
  for (const packetName of ['system_chat', 'action_bar', 'set_title_text', 'set_title_subtitle', 'scoreboard_objective', 'scoreboard_score', 'teams']) {
    client.on(packetName, packet => {
      if (['system_chat', 'action_bar', 'set_title_text', 'set_title_subtitle'].includes(packetName))
        evidence('messages', { packet: packetName, text: packet.content ?? packet.text ?? packet.title ?? packet });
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
  client.on('boss_bar', packet => probes.boss(packet, tick));
  client.on('custom_payload', packet => observe('custom_payload', packet));
  client.on('login', packet => {
    registerTelemetry(client);
    if (state.loggedIn && state.pendingReconnect) {
      currentReconnect = {
        ...state.pendingReconnect,
        uuidAfter: connectionUuid,
        identityPreserved: !!connectionUuid && state.pendingReconnect.uuidBefore === connectionUuid,
        teamPacketsAfter: 0,
        gameModePacketsAfter: 0,
        worldReadyAfter: false,
      };
      state.reconnectHistory.push(currentReconnect);
      awaitingReconnectTimer = true;
      state.pendingReconnect = null;
    }
    resetWorld(state.loggedIn === true);
    state.dead = false;
    state.respawnRequested = false;
    state.entityId = packet?.entityId ?? null;
    state.active = true;
    increment('playLogins');
    if (!state.loggedIn) {
      state.loggedIn = true;
      result.loggedIn += 1;
    }
  });
  client.on('update_health', packet => { if (packet.health <= 0) died(); });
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
  client.on('start_configuration', () => resetWorld(false));
  const readyWhenTerrainArrives = () => {
    if (state.worldReady || state.dead || !position || !movement.column(position.x, position.z)) return;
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
    if (position && movement.player) movement.rotate(position, packet);
  });
  client.on('position', packet => {
    const previous = position || { x: 0, y: 0, z: 0, yaw: 0, pitch: 0 };
    const next = {};
    for (const key of ['x', 'y', 'z', 'yaw', 'pitch']) {
      next[key] = packet[key] + (packet.flags?.[key] ? previous[key] : 0);
    }
    if (!Object.values(next).every(Number.isFinite)) throw new Error('invalid server position');
    const keys = movement.keys;
    const from = position || lastPosition;
    probes.teleport(tick, from, next, lastWorld, movement.worldName,
      displaced || keys.forward || keys.backward || keys.left || keys.right || movement.destination != null);
    displaced = false;
    position = lastPosition = next;
    lastWorld = movement.worldName;
    movement.teleport(next, packet);
    if (state.stage === 'PROGRESS') probeStart = null;
    if (profile.game !== 'hotycodydusky' || !origin || Math.hypot(previous.x - next.x, previous.z - next.z) > 8) {
      origin = { ...next };
      step = 0;
    }
    // Protocol 777 includes the resolved position/rotation in the confirmation itself.
    client.write('teleport_confirm', { teleportId: packet.teleportId, ...next });
    client.write('tick_end', {});
    result.teleportConfirmations += 1;
    state.teleportConfirmations = (state.teleportConfirmations || 0) + 1;
    state.worldReady = false;
    if (!movement.column(next.x, next.z)) stopActions();
    readyWhenTerrainArrives();
  });
  client.on('show_dialog', packet => {
    const text = JSON.stringify(packet.dialog || packet);
    const register = text.includes('prejoin-register/submit');
    if (!register && !text.includes('prejoin-login/submit')) return;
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
    // Keep the last observed game phase for a reconnect. The server may not repeat its
    // title/actionbar immediately after login, and resuming the wrong lobby actions is worse
    // than waiting for a fresh phase signal.
    resetWorld(true, true);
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
    const transition = phaseTracker.observe(packetName, packet);
    state.phase = phaseTracker.phase;
    if (packetName === 'custom_payload' && phaseTracker.source === 'telemetry') {
      const { stage, ruleIntroduction, totalRounds, timerRemaining, serverTick, movementFrozen } = phaseTracker;
      Object.assign(state, { stage: stage || phaseTracker.phase, ruleIntroduction, totalRounds, timerRemaining, serverTick, movementFrozen });
      const sample = phaseTracker.timerSamples.at(-1);
      if (sample && sample !== state.timerSamples.at(-1)) {
        // A role-only frame often precedes the first remaining-time sample.
        if (awaitingReconnectTimer) {
          sample.reconnected = true;
          awaitingReconnectTimer = false;
        }
        probes.timer(sample);
        settings.onSample?.({ server: phaseTracker.server, serverTick, ts: sample.ts });
      }
    }
    if (transition?.source === 'telemetry') {
      const { game, map, role, round } = transition;
      if (currentReconnect && !currentReconnect.roleAfter)
        Object.assign(currentReconnect, { roleAfter: role, roundAfter: round });
      Object.assign(state, { game, map, role, round, server: transition.server, frameTime: Date.now(), stage: transition.stage || transition.to, phaseSource: 'telemetry' });
      if (automatic) {
        profile = actionProfile({ ...settings, game });
        state.detectedGame = game;
        state.gameWorld = movement.worldName;
      }
    }
    if (transition) {
      probeStart = null;
      if (state.stage !== 'PROGRESS') refereePaused = false;
      probes.phaseChanged();
      expectCommands(settings, index, transition, state, refereePaused);
      settings.onTransition?.({ name: state.name, transition });
      cadenceLeft = 0;
      movement.pendingAction = null;
      pickaxe.cancel();
      movement.navigator.reset();
      memory = {};
      state.phaseTransitions.push(transition);
      if (transition.to === 'VOTING') state.voteSent = false;
      if (transition.to === 'PREPARATION') state.menuSent = false;
      cancelInjection();
      const phase = disconnectAt(settings, index, transition, state);
      if (phase) {
        disconnectTimer = timers.setTimeout(() => {
          disconnectTimer = null;
          if (state.stopRequested || !state.active || trigger(state) !== phase) return;
          state.injectedDisconnectPhases.add(phase);
          beginFault(state, 'disconnect', transition, { paused: refereePaused });
          state.injectedPhase = phase;
          state.chaosEvents.push({ action: 'disconnect', game: state.game, phase, tick, round: state.round, role: state.role, at: Date.now() });
          increment('injectedDisconnects');
          client.end('harness phase disconnect');
        }, settings.disconnectDelayMs || 0);
      }
    }
  }
  return cleanup;
}

function successfulRun(states, result) {
  return states.length === result.count
    && states.every(state => state.loggedIn && state.active && state.worldReady && !state.dead
      && (state.uuidHistory || []).length <= 1)
    && result.fatalErrors.length === 0;
}

module.exports = { attachClient, successfulRun };
