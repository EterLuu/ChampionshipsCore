const { expectedChannel, unmatchedMaps, legacyMapFiles } = require('./virtual-map-probe');
const { timerErrors } = require('./probes');

function list(value) {
  return String(value || '').split(',').map(item => item.trim().toUpperCase()).filter(Boolean);
}

function mergePhaseMaps(players, field) {
  const merged = {};
  for (const player of players || []) {
    for (const [action, phases] of Object.entries(player[field] || {})) {
      const target = merged[action] || (merged[action] = {});
      for (const [phase, count] of Object.entries(phases || {}))
        target[phase] = (target[phase] || 0) + Number(count || 0);
    }
  }
  return merged;
}

// Single-process runs and sharded runs both derive evidence from the same player records.
function collectEvidence(players) {
  const summary = {
    phaseTransitions: [], scoreHistory: [], faultRecoveries: [], survivorTransitions: [], reconnectHistory: [], chaosEvents: [],
    doubleTeleportAnomalies: [], setbackStormAnomalies: [], movementLockAnomalies: [], timerAnomalies: [],
    mechanismPackets: {}, actionTypes: {}, serverEvidence: {}, scoreObjectives: {},
    observations: { entitySpawns: 0, entityDestroys: 0, blockChanges: 0, scoreboardObjectives: 0, teamPackets: 0 },
    evidence: { blocks: [], items: [], windows: [], entities: [], messages: [] },
  };
  for (const player of players) {
    for (const message of player.timerAnomalies ?? timerErrors(player.timerSamples || []))
      summary.timerAnomalies.push({ player: player.name, message });
    for (const key of ['phaseTransitions', 'scoreHistory', 'faultRecoveries', 'survivorTransitions', 'reconnectHistory', 'chaosEvents',
      'doubleTeleportAnomalies', 'setbackStormAnomalies', 'movementLockAnomalies'])
      for (const item of player[key] || []) summary[key].push({ ...item, player: player.name });
    for (const key of ['mechanismPackets', 'actionTypes', 'serverEvidence', 'observations'])
      for (const [name, count] of Object.entries(player[key] || {}))
        summary[key][name] = (summary[key][name] || 0) + Number(count || 0);
    for (const [objective, value] of Object.entries(player.scoreObjectives || {}))
      summary.scoreObjectives[objective] = value;
    for (const [key, samples] of Object.entries(summary.evidence))
      samples.push(...(player.evidence?.[key] || []).slice(0, 64 - samples.length));
  }
  for (const key of ['mechanismPhases', 'actionPhases', 'serverEvidencePhases'])
    summary[key] = mergePhaseMaps(players, key);
  return summary;
}

function validateReport(report, settings = {}) {
  const expectedPhases = list(settings.expectedPhases);
  const matrix = report.matrix || null;
  const progressRequired = expectedPhases.includes('PROGRESS');
  const expectedMechanisms = String(settings.expectedMechanisms || (progressRequired && matrix ? matrix.mechanism : ''))
    .split(',').map(item => item.trim()).filter(Boolean);
  const expectedActions = String(settings.expectedActions || (progressRequired && matrix ? (matrix.signatureActions || matrix.actions).join(',') : ''))
    .split(',').map(item => item.trim()).filter(Boolean);
  const expectedObjective = settings.expectedScoreObjective || null;
  const expectedServerEvidence = String(settings.expectedServerEvidence || '')
    .split(',').map(item => item.trim().toLowerCase()).filter(Boolean);
  const expectedReconnectPhases = list(settings.expectedReconnectPhases);
  const scoreRequired = expectedPhases.includes('END') && matrix;
  const expectedScorePackets = settings.expectedScorePackets == null
    ? (scoreRequired ? 1 : null)
    : Number(settings.expectedScorePackets);
  const phaseSet = new Set((report.players || []).flatMap(player => [
    player.phase || 'WAITING', ...(player.stageHistory || []), ...(player.phaseTransitions || []).flatMap(transition => [transition.from, transition.to]),
  ]));
  const positiveKeys = counters => Object.keys(counters || {}).filter(key => counters[key] > 0);
  const mechanisms = positiveKeys(report.mechanismPackets);
  const actions = positiveKeys(report.actionTypes);
  const serverEvidence = positiveKeys(report.serverEvidence);
  const serverEvidencePhases = report.serverEvidencePhases || mergePhaseMaps(report.players, 'serverEvidencePhases');
  const mechanismPhases = report.mechanismPhases || mergePhaseMaps(report.players, 'mechanismPhases');
  const actionPhases = report.actionPhases || mergePhaseMaps(report.players, 'actionPhases');
  const errors = [];
  for (const { name, hud, virtualMaps } of report.players || []) {
    for (const issue of [...(hud?.errors || []), ...(virtualMaps?.errors || [])])
      errors.push(`${name}: ${issue}`);
    if (hud?.vote) errors.push(`${name}: incomplete formal vote`);
  }
  if (!settings.shard) {
    const channel = expectedChannel(settings.game);
    if (progressRequired && channel && !report.players?.some(p => p.virtualMaps?.[channel] > 0))
      errors.push('missing ' + channel + ' 128x128 map');
    const missing = unmatchedMaps(report.players || []);
    if (missing.length) errors.push('missing full maps: ' + missing.slice(0, 10).join(', '));
    if (settings.worldRoot) {
      const files = legacyMapFiles(settings.worldRoot);
      report.legacyMapFiles = files.length;
      if (files.length) errors.push('legacy maps: ' + files.slice(0, 5).join(', '));
    }
  }
  if (settings.verifyUxProbes) {
    for (const player of report.players || []) {
      for (const key of ['doubleTeleportAnomalies', 'setbackStormAnomalies', 'movementLockAnomalies'])
        if (player[key]?.length) errors.push(`${player.name}: ${key} (${player[key].length})`);
      // Compare only the bot's own points between two spectator samples. Team totals,
      // initial snapshots and end-of-round awards can legitimately change while watching.
      let previous;
      for (const score of player.scoreHistory || []) {
        if (score.entry !== player.name || score.objective !== (expectedObjective || 'points')) continue;
        if (score.role === 'SPECTATOR' && score.phase === 'PROGRESS'
            && previous?.role === score.role && previous.phase === score.phase
            && previous.game === score.game && previous.round === score.round
            && score.spectatorActions > previous.spectatorActions && score.value !== previous.value)
          errors.push(`${player.name}: personal score changed during spectator probe in round ${score.round}`);
        previous = score;
      }
      const timing = player.timerAnomalies ?? timerErrors(player.timerSamples || []);
      for (const problem of timing) errors.push(`${player.name}: ${problem}`);
    }
  }
  for (const player of report.players || []) {
    for (const f of player.faultRecoveries || []) {
      for (const error of recoveryErrors(f))
        errors.push(`${player.name} ${f.game} ${f.phase} ${f.action}: ${error}`);
    }
  }
  errors.push(...chaosErrors(report.players, report.chaosEvents, settings));
  for (const phase of expectedPhases) if (!phaseSet.has(phase)) errors.push(`missing phase ${phase}`);
  const requireEvidence = (kind, expected, observed, phases) => {
    for (const key of expected) {
      if (!observed.includes(key)) errors.push(`missing ${kind} ${key}`);
      else if (progressRequired && !(phases[key]?.PROGRESS > 0))
        errors.push(`missing ${kind} ${key} in phase PROGRESS`);
    }
  };
  requireEvidence('mechanism', expectedMechanisms, mechanisms, mechanismPhases);
  requireEvidence('action', expectedActions, actions, actionPhases);
  requireEvidence('server evidence', expectedServerEvidence, serverEvidence, serverEvidencePhases);
  if (settings.expectedReconnects != null) {
    const expected = Number(settings.expectedReconnects);
    if (Number(report.reconnects || 0) < expected) errors.push(`expected at least ${expected} reconnect(s)`);
  }
  if (expectedReconnectPhases.length) {
    const reconnects = (report.players || []).flatMap(player => player.reconnectHistory || []);
    for (const phase of expectedReconnectPhases) {
      const matches = reconnects.filter(reconnect => reconnect.phase === phase);
      if (!matches.length) {
        errors.push(`missing reconnect at phase ${phase}`);
        continue;
      }
      if (matches.some(match => match.identityPreserved !== true)) errors.push(`reconnect changed identity at phase ${phase}`);
      if (matches.some(match => !match.worldReadyAfter)) errors.push(`reconnect did not restore world at phase ${phase}`);
    }
  }
  if (expectedScorePackets != null && Number(report.scorePackets || 0) < expectedScorePackets)
    errors.push(`expected at least ${expectedScorePackets} scoreboard packet(s)`);
  if (scoreRequired && !(report.scoreHistory || []).some(score => score.phase === 'END'))
    errors.push('missing scoreboard evidence in phase END');
  if (expectedObjective && !(report.scoreHistory || []).some(score => score.objective === expectedObjective))
    errors.push(`missing scoreboard objective ${expectedObjective}`);
  return {
    expectedPhases,
    expectedMechanisms,
    expectedActions,
    expectedReconnects: settings.expectedReconnects == null ? null : Number(settings.expectedReconnects),
    expectedReconnectPhases,
    expectedScoreObjective: expectedObjective,
    expectedScorePackets,
    observedPhases: [...phaseSet],
    observedMechanisms: mechanisms,
    observedActions: actions,
    observedMechanismPhases: mechanismPhases,
    observedActionPhases: actionPhases,
    expectedServerEvidence,
    observedServerEvidence: serverEvidence,
    observedServerEvidencePhases: serverEvidencePhases,
    scorePackets: Number(report.scorePackets || 0),
    errors,
    passed: errors.length === 0,
  };
}

const eliminationGames = new Set(['tntrun', 'skywars', 'skyblockle', 'hotycodydusky', 'riptide']);
const laser = /^(golden_shovel|copper_hoe|iron_spear|stone_spear|diamond_axe)$/;
const requiredKit = {
  'frostbite-showdown': ['leather_helmet', 'leather_leggings'],
  'frostbite-conquest': ['filled_map', 'leather_helmet', 'leather_leggings'],
  hotycodydusky: ['leather_boots', 'leather_helmet'],
  laserbox: [laser], lasershowdown: [laser],
  battlebox: ['stone_sword', 'bow'], dodgebolt: ['bow'],
  parkourwarrior: ['leather_boots'], parkourtag: [/^(feather|ender_eye)$/],
  tntrun: ['elytra', 'leather_boots', 'leather_chestplate'],
  tgttos: ['leather_boots', 'leather_helmet'],
  acerace: ['leather_boots', 'leather_helmet'],
  dragoneggcarnival: ['diamond_sword', 'bow', 'diamond_pickaxe'],
  buildmart: ['diamond_pickaxe', 'elytra', 'filled_map'],
  skywars: ['leather_boots'], skyblockle: ['leather_boots'],
  craftingfeast: ['netherite_pickaxe', 'netherite_axe', 'netherite_shovel'],
  bingo: ['filled_map', 'compass', 'stone_pickaxe'], sulfursoccer: ['ender_pearl'],
};

function recoveryErrors(f) {
  const errors = [];
  const arena = (p, round, role) => {
    if (!p || p.stage !== 'PROGRESS' || p.round !== round || p.roleAfter !== role || p.dead !== false
        || !p.world || /^(?:minecraft:)?(?:world|overworld)$/.test(p.world)
        || (p.expectedWorld && p.world !== p.expectedWorld)
        || !Number.isFinite(p.minHeight) || ![p.position?.x, p.position?.y, p.position?.z].every(Number.isFinite)
        || p.position.y < p.minHeight) {
      errors.push(`missing safe arena ${role} in round ${round}`);
      return false;
    }
    const slug = ({ riptide: 'riptiderush', dragoneggcarnival: 'decarnival' })[f.game] || f.game;
    const instance = p.world.replace(/^minecraft:/, '');
    if (['minehunt', 'bingo'].includes(slug) && !new RegExp('^' + slug + '_g[0-9]+(?:_nether|_the_end)?$').test(instance))
      errors.push('wrong world game generation');
    if (/^(run|inst)_/.test(instance) && !instance.startsWith('run_' + slug + '_')
        && !instance.startsWith('inst_' + slug + '_')) errors.push('wrong arena world');
    return true;
  };
  const play = (p, round) => {
    if (!arena(p, round, 'PLAYER')) return;
    if (!p.verified || !Number.isFinite(p.displacement) || p.displacement < 1 || !(p.actions > 0))
      errors.push('missing post-recovery movement or play actions');
    // An isolated server trace can disprove predicted travel and expose a stale
    // native spectator mode even after the roster has published PLAYER again.
    const trace = f.serverTrace?.[round === f.round ? 'play' : 'nextRound'];
    if (f.serverTrace && (!['SURVIVAL', 'ADVENTURE'].includes(trace?.mode)
        || trace.world !== p.world.replace(/^minecraft:/, '')
        || !Number.isFinite(trace.distance) || trace.distance < 1))
      errors.push('missing native active movement in the arena');
    if (trace && 'actions' in trace && !(trace.actions > 0))
      errors.push('no post-recovery gameplay input observed by the server');
    const inventory = trace?.kit?.map(item => item.toLowerCase()) || p.inventory;
    const kit = [...(requiredKit[f.game] || [])];
    // PEACE is already PROGRESS and has no weapons. Overtime keeps the bow.
    if (f.game === 'frosthunter' && inventory?.includes('bow'))
      kit.push('compass', 'filled_map', 'leather_leggings');
    if (f.game === 'parkourtag' && f.phase === 'PROGRESS' && round === f.round)
      kit.push(f.inventoryBefore?.includes('ender_eye') ? 'ender_eye' : 'feather');
    if (f.game === 'acerace' && round === f.round)
      kit.push(...(f.inventoryBefore || []).filter(i => ['elytra', 'trident'].includes(i)));
    if (f.game === 'tgttos' && round === f.round)
      kit.push(...(f.inventoryBefore || []).filter(i => ['elytra', 'diamond_pickaxe', 'oak_boat'].includes(i)));
    for (const item of kit) {
      if (!inventory?.some(i => typeof item === 'string' ? item === i : item.test(i)))
        errors.push(`missing kit ${item}`);
    }
  };
  if (f.combatLog || f.frozenDisconnect) {
    const score = f.killCredit;
    if (!score?.opponent || !Number.isFinite(score.before) || !Number.isFinite(score.after)
        || !(score.expected > 0) || score.after - score.before !== score.expected)
      errors.push('missing or incorrect opponent kill credit');
  }
  // A rescued fall can precede an unrelated elimination later in the same bout.
  const rescued = f.action === 'void' && ['parkourtag', 'riptide', 'hotycodydusky'].includes(f.game)
    && (!f.spectator || (f.play?.verified && f.play.verifiedAt < f.spectator.tick));
  // A FrostHunter can still earn freeze credit after elimination, so the
  // fixed spectator score check for survival games does not apply.
  const hunterOut = f.game === 'frosthunter' && (f.action !== 'disconnect' || f.role === 'SPECTATOR'
    || f.inventoryBefore?.some(item => ['bow', 'diamond_pickaxe', 'ice'].includes(item)));
  const eliminated = f.phase === 'PROGRESS' && ((eliminationGames.has(f.game)
    || (f.game === 'parkourtag' && f.inventoryBefore?.includes('ender_eye')))
    && !rescued
    || hunterOut
    || (f.game === 'battlebox' && (f.combatLog || f.action === 'death'))
    || (f.game === 'dodgebolt' && ['death','void'].includes(f.action) && !f.paused));
  if (eliminated) {
    arena(f.spectator, f.round, 'SPECTATOR');
    if (f.serverTrace && !(f.serverTrace.play?.spectator > 0))
      errors.push('missing native spectator landing');
    const scores = f.serverTrace?.play?.specScores;
    if (scores && (eliminationGames.has(f.game) || f.game === 'parkourtag')
        && (scores.some(score => !Number.isFinite(Number(score))) || new Set(scores.map(Number)).size !== 1))
      errors.push('missing or changing spectator score after elimination');
    if (f.play?.verified) errors.push('eliminated player resumed in the same round');
    if (f.totalRounds > f.round) play(f.nextRound, f.round + 1);
  } else if (['END', 'HELD_INTERMISSION'].includes(f.phase)) {
    if (f.phase === 'HELD_INTERMISSION' || f.totalRounds > f.round) play(f.nextRound, f.round + 1);
    else if (!f.landing) errors.push('no recovery before release');
  } else play(f.play, f.round);
  return errors;
}

function chaosErrors(players = [], events = [], settings = {}) {
  const errors = [];
  for (const event of events) {
    const name = event.name ?? event.player;
    const p = players.find(player => player.name === name);
    if (event.error) errors.push(`${name}: ${event.action} failed: ${event.error}`);
    if (!p?.worldReady || p.deadAtFinish || !p.activeAtFinish)
      errors.push(`${name}: no recovery after ${event.action} in ${event.phase}`);
    if (!p) continue;
    if (event.game && !p.faultRecoveries?.some(f => f.action === event.action && f.game === event.game
      && f.phase === event.phase && f.round === event.round)) errors.push(`${name}: missing fault probe in ${event.phase}`);
    // A completed Worker transfer clears the live role in the Core lobby. Use only
    // verified play from this fault as evidence of the role before that handoff.
    const recovered = p.faultRecoveries?.find(f => f.action === event.action && f.game === event.game
      && f.phase === event.phase && f.round === event.round && f.play?.verified);
    if (event.role && !['SPECTATOR', 'PLAYER'].includes(p.role ?? recovered?.play.roleAfter))
      errors.push(`${name}: missing role after ${event.action}`);
    if (event.action === 'disconnect' && !p.reconnectHistory?.some(r =>
      r.phase === event.phase && r.identityPreserved && r.worldReadyAfter))
      errors.push(`${name}: missing reconnect recovery in ${event.phase}`);
    if (event.action === 'disconnect' && !['laserbox', 'lasershowdown', 'frostbite-conquest',
        'frostbite-showdown', 'dragoneggcarnival'].includes(event.game) && p.reconnectHistory?.some(r => r.phase === event.phase
        && r.roleBefore === 'SPECTATOR' && r.roleAfter === 'PLAYER' && r.roundBefore === r.roundAfter
        && event.phase === 'PROGRESS'))
      errors.push(`${name}: spectator resumed as player in the same round`);
    if (p.scoreHistory?.some(score => !Number.isFinite(score.value))
        || (settings.expectedScoreObjective && !p.scoreHistory?.some(score => score.objective === settings.expectedScoreObjective)))
      errors.push(`${name}: invalid score after ${event.action}`);
  }
  return errors;
}

function lobby(s) {
  return s.role === 'LOBBY_IDLE' && s.mode === 'ADVENTURE' && s.world === 'world' && !s.flight &&
    !s.flying && !s.invulnerable && s.collidable && !s.kit.includes('SPYGLASS');
}
function viewer(s, c, online = 68) {
  return s.role === 'EXTERNAL_SPECTATOR' && s.mode === 'SPECTATOR' && s.world === s.arena &&
    c.role === 'SPECTATOR' && c.map === s.map && c.projectedMode === 2 &&
    c.tab === online && ['compass', 'red_dye', 'feather', 'spyglass'].every((item, i) =>
      c.hotbar[[1,5,7,8][i]] === item) && ['coal','sea_lantern'].includes(c.hotbar[0]);
}
module.exports = { viewer, lobby, collectEvidence, list, validateReport, chaosErrors, recoveryErrors };
