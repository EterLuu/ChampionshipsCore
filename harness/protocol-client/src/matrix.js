/**
 * The executable part of docs/06-unattended-testing/02-game-test-matrix.md.
 *
 * This file intentionally contains test intent rather than game rules.  A profile
 * consumes the action and evidence declarations, while Core/Worker remains the
 * authority for the resulting state and score.
 */

function deepFreeze(value) {
  if (!value || typeof value !== 'object' || Object.isFrozen(value)) return value;
  Object.freeze(value);
  for (const child of Object.values(value)) deepFreeze(child);
  return value;
}

const phases = deepFreeze(['WAITING', 'VOTING', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'END']);
const ACTION_TYPES = deepFreeze([
  'move', 'move-ground', 'sprint', 'jump', 'look', 'swing', 'use-item', 'attack',
  'entity-interact', 'block-dig', 'block-place', 'block-interact', 'submit', 'menu-select',
]);
const SERVER_EVIDENCE_TYPES = deepFreeze([
  'item', 'scoreboard', 'block-change', 'entity-spawn', 'entity-destroy',
  'freeze', 'thaw', 'elimination', 'border',
]);

// The mechanic-defining action families a profile must actually exercise.  The
// full `actions` list is the legal vocabulary; the signature is the subset that
// proves the game-specific behavior ran (jumps/aims are legal everywhere but do
// not by themselves demonstrate a mechanic).
const SIGNATURE_ACTIONS = {
  iamnotarobot: ['block-dig'],
  craftingfeast: ['entity-interact'],
  minehunt: ['move', 'use-item'],
  bingo: ['move-ground', 'use-item', 'entity-interact'],
  tntrun: ['move', 'sprint', 'jump', 'swing'],
  parkourtag: ['move', 'attack', 'use-item'],
  battlebox: ['attack', 'use-item'],
  lasershowdown: ['look', 'swing', 'use-item'],
  skywars: ['move', 'use-item', 'attack'],
  skyblockle: ['move', 'use-item', 'attack'],
  tgttos: ['move', 'sprint', 'jump', 'look'],
  dragoneggcarnival: ['entity-interact'],
  parkourwarrior: ['move', 'sprint', 'jump', 'look'],
  hotycodydusky: ['move', 'entity-interact', 'use-item', 'attack'],
  buildmart: ['block-dig', 'block-place'],
  dodgebolt: ['look', 'use-item'],
  acerace: ['move', 'sprint', 'jump', 'look'],
  riptide: ['move', 'sprint', 'jump'],
  'frostbite-conquest': ['move', 'look', 'attack'],
  frosthunter: ['move', 'look', 'use-item', 'attack'],
  'frostbite-showdown': ['look', 'use-item'],
  laserbox: ['look', 'swing', 'use-item'],
  sulfursoccer: ['attack', 'use-item'],
};

const SERVER_EVIDENCE = {
  iamnotarobot: ['item', 'block-change'],
  craftingfeast: ['entity-spawn', 'scoreboard'],
  minehunt: ['item', 'scoreboard'],
  bingo: ['item', 'scoreboard'], tntrun: ['block-change', 'scoreboard'],
  parkourtag: ['entity-destroy', 'scoreboard'], battlebox: ['entity-destroy', 'scoreboard'],
  lasershowdown: ['entity-destroy', 'scoreboard'], skywars: ['item', 'entity-destroy', 'scoreboard'],
  skyblockle: ['item', 'entity-destroy', 'scoreboard'],
  tgttos: ['scoreboard'], dragoneggcarnival: ['entity-spawn', 'scoreboard'],
  parkourwarrior: ['scoreboard'], hotycodydusky: ['entity-spawn', 'entity-destroy', 'item', 'scoreboard'],
  buildmart: ['block-change', 'item', 'scoreboard'], dodgebolt: ['entity-destroy', 'scoreboard'],
  acerace: ['scoreboard'], riptide: ['entity-destroy', 'scoreboard'],
  'frostbite-conquest': ['entity-spawn', 'item', 'scoreboard'],
  frosthunter: ['item', 'scoreboard', 'freeze', 'thaw', 'elimination', 'border'],
  'frostbite-showdown': ['item', 'scoreboard'], laserbox: ['entity-destroy', 'scoreboard'],
  sulfursoccer: ['entity-spawn', 'scoreboard'],
};

const MATRIX_DEFINITIONS = {
  iamnotarobot: {
    token: 'iamnotarobot', topology: 'partitioned', mechanism: 'joint-excavation',
    actions: ['move', 'look', 'jump', 'swing', 'block-dig', 'sprint', 'block-interact', 'use-item', 'submit'],
    disconnect: ['PROGRESS'], score: ['points'],
    checks: ['matching-gray-blocks', 'forklift-stair-access'],
  },
  craftingfeast: {
    token: 'craftingfeast', topology: 'partitioned', mechanism: 'take-order',
    actions: ['move', 'look', 'entity-interact', 'block-dig', 'submit', 'sprint', 'jump', 'swing', 'block-interact'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'orders'],
    checks: ['order-taking', 'guest-state', 'round-state', 'wall-harvest', 'supply-barrels', 'dish-serving', 'delivery-shelf'],
  },
  minehunt: {
    token: 'minehunt', topology: 'daily-only', mechanism: 'hunter-tracking',
    actions: ['move', 'use-item', 'sprint', 'jump', 'look', 'attack'], disconnect: ['PROGRESS'], score: ['winningFaction', 'elapsedMillis'],
    checks: ['hunter-freeze', 'compass-cycle', 'portal-memory', 'three-world-release'],
  },
  bingo: {
    token: 'bingo', topology: 'remote-worker', mechanism: 'task-progress',
    actions: ['move-ground', 'use-item', 'entity-interact', 'block-dig', 'move', 'sprint', 'jump', 'look'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points'],
    checks: ['manifest-freeze', 'task-event', 'death-respawn', 'three-world-release'],
  },
  tntrun: {
    token: 'tntrun', topology: 'multi-team', mechanism: 'floor-break',
    actions: ['move', 'sprint', 'jump', 'swing', 'look', 'use-item'],
    disconnect: ['COUNTDOWN', 'PROGRESS', 'END'], score: ['points', 'placement'],
    checks: ['floor-removal', 'fall-elimination', 'spectator', 'second-round'],
  },
  parkourtag: {
    token: 'parkourtag', topology: 'paired', mechanism: 'tag-chase',
    actions: ['move', 'sprint', 'jump', 'look', 'attack', 'use-item', 'block-interact'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'survival-time'],
    checks: ['chaser-assignment', 'tag-hit', 'round-reset'],
  },
  battlebox: {
    token: 'battlebox', topology: 'paired', mechanism: 'weapon-combat',
    actions: ['move', 'look', 'sprint', 'jump', 'attack', 'use-item', 'block-interact', 'block-dig', 'block-place'],
    disconnect: ['COUNTDOWN', 'PROGRESS', 'END'], score: ['points', 'round-wins'],
    checks: ['weapon-use', 'damage', 'round-end', 'equipment-clear'],
  },
  lasershowdown: {
    token: 'lasershowdown', topology: 'multi-team', mechanism: 'laser-shot',
    actions: ['look', 'swing', 'use-item', 'move', 'sprint', 'jump', 'menu-select'],
    disconnect: ['PROGRESS', 'END'], score: ['points', 'eliminations'],
    checks: ['laser-fire', 'hit', 'death-protection', 'spectator'],
  },
  skywars: {
    token: 'skywars', topology: 'multi-team', mechanism: 'resource-combat',
    actions: ['move', 'sprint', 'jump', 'use-item', 'attack',
      'look', 'block-interact', 'submit', 'block-place', 'block-dig'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'eliminations'],
    checks: ['resource-pickup', 'combat', 'void-elimination', 'second-round'],
  },
  skyblockle: {
    token: 'skyblockle', topology: 'multi-team', mechanism: 'resource-combat',
    actions: ['move', 'sprint', 'jump', 'use-item', 'attack',
      'look', 'block-interact', 'submit', 'block-place', 'block-dig'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'eliminations'],
    checks: ['resource-pickup', 'combat', 'void-elimination', 'border-shrink'],
  },
  tgttos: {
    token: 'tgttos', topology: 'multi-team', mechanism: 'parkour-finish',
    actions: ['move', 'sprint', 'jump', 'look', 'attack', 'block-place', 'block-dig', 'use-item', 'entity-interact'],
    disconnect: ['COUNTDOWN', 'PROGRESS', 'END'], score: ['points', 'finish-order'],
    checks: ['finish-detection', 'teleport', 'round-map-reset'],
  },
  dragoneggcarnival: {
    token: 'dragoneggcarnival', topology: 'finale', mechanism: 'egg-objective',
    actions: ['move', 'sprint', 'jump', 'entity-interact', 'look', 'attack', 'use-item', 'block-place', 'block-dig'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'objective'],
    checks: ['qualified-teams', 'egg-pickup-submit', 'audience-recovery'],
  },
  parkourwarrior: {
    token: 'parkourwarrior', topology: 'partitioned', mechanism: 'checkpoint',
    actions: ['move', 'sprint', 'jump', 'look', 'use-item'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'finish-order'],
    checks: ['room-assignment', 'checkpoint', 'completion-order', 'room-cleanup'],
  },
  hotycodydusky: {
    token: 'hotycodydusky', topology: 'partitioned', mechanism: 'fish-pass',
    actions: ['move', 'sprint', 'jump', 'look', 'attack', 'use-item', 'entity-interact', 'swing'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'survival'],
    checks: ['holder-transfer', 'loot-pickup', 'skill-use', 'decoy-hit', 'elimination', 'round-state'],
  },
  buildmart: {
    token: 'buildmart', topology: 'multi-team', mechanism: 'collect-place-submit',
    actions: ['move', 'look', 'block-dig', 'block-place', 'entity-interact', 'sprint', 'jump'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'orders'],
    checks: ['material-collect', 'blueprint-place', 'submit', 'independent-restock', 'second-round'],
  },
  dodgebolt: {
    token: 'dodgebolt', topology: 'finale-paired', mechanism: 'arrow-round',
    actions: ['move', 'look', 'use-item', 'menu-select', 'sprint', 'jump'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'round-wins'],
    checks: ['qualified-teams', 'arrow-pickup', 'shoot', 'round-reset'],
  },
  acerace: {
    token: 'acerace', topology: 'multi-team', mechanism: 'checkpoint-race',
    actions: ['move', 'sprint', 'jump', 'look', 'use-item'],
    disconnect: ['COUNTDOWN', 'PROGRESS', 'END'], score: ['points', 'finish-order'],
    checks: ['checkpoint', 'ranking', 'respawn', 'route-reset'],
  },
  riptide: {
    token: 'riptide', topology: 'multi-team', mechanism: 'raft-stage',
    actions: ['move', 'sprint', 'jump', 'look'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'survival', 'top-three'],
    checks: ['five-stages', 'raft', 'water-elimination', 'round-state'],
  },
  'frostbite-conquest': {
    token: 'frostbite-conquest', topology: 'multi-team', mechanism: 'capture-point',
    actions: ['move', 'sprint', 'jump', 'look', 'attack', 'use-item'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'],
    score: ['points'], checks: ['capture-point', 'supply-run', 'team-rescue', 'elimination'],
  },
  frosthunter: {
    token: 'frosthunter', topology: 'multi-team', mechanism: 'hunt-shot',
    actions: ['move', 'sprint', 'jump', 'look', 'attack', 'use-item'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'eliminations', 'placement'],
    checks: ['peace', 'prey-change', 'ice-rescue', 'ice-finish', 'wrong-shot', 'border-shrink', 'overtime', 'spectator'],
  },
  'frostbite-showdown': {
    token: 'frostbite-showdown', topology: 'multi-team', mechanism: 'freeze-cycle',
    actions: ['look', 'use-item', 'move', 'sprint', 'jump', 'attack'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'survival'],
    checks: ['freeze-unfreeze', 'equipment-clear', 'death-recovery'],
  },
  laserbox: {
    token: 'laserbox', topology: 'paired', mechanism: 'two-target-laser',
    actions: ['look', 'swing', 'use-item', 'move', 'sprint', 'jump', 'menu-select'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['points', 'eliminations'],
    checks: ['pairing', 'shoot', 'two-target-limit', 'round-reset'],
  },
  sulfursoccer: {
    token: 'sulfursoccer', topology: 'finale-or-paired', mechanism: 'kick-pearl-score',
    actions: ['move', 'sprint', 'jump', 'attack', 'use-item', 'look'],
    disconnect: ['PREPARATION', 'PROGRESS', 'END'], score: ['goals', 'winner'],
    checks: ['trial-kick', 'kickoff', 'pearl-cooldown', 'goal', 'penalty-reset'],
  },
};

const PREP_ACTIONS = {
  battlebox: ['move', 'jump', 'block-interact'],
  parkourtag: ['move', 'jump', 'block-interact'],
  lasershowdown: ['menu-select'],
  laserbox: ['menu-select'],
  dodgebolt: ['menu-select'],
};

const EXTRA_MECHANISMS = {
  craftingfeast: ['harvest', 'take-supply', 'craft', 'stonecut', 'smelt', 'serve-order', 'fill-delivery'],
  'frostbite-conquest': ['freeze-cycle', 'team-item', 'team-rescue', 'supply-run'],
  frosthunter: ['ice-rescue', 'ice-finish', 'border-retreat', 'wrong-shot', 'border-linger'],
  hotycodydusky: ['fish-quicksand-pull', 'fish-quicksand-rope', 'fish-seek-loot', 'fish-flee',
    'fish-chase', 'fish-roam', 'fish-pickup', 'fish-hit-decoy', 'fish-switch-skill',
    ...['sugar', 'phantom_membrane', 'ink_sac', 'blue_dye', 'blaze_rod', 'rabbit_hide'].map(item => 'fish-cast-' + item),
    ...['red_mushroom', 'chorus_fruit', 'ender_pearl', 'music_disc_cat', 'trident', 'trial_key', 'compass',
      'lingering_potion', 'honey_bottle', 'wind_charge', 'armor_stand', 'slime_ball', 'cobweb', 'clock']
      .map(item => 'fish-tool-' + item)],
};

function phaseMechanisms(game, mechanism) {
  const menu = PREP_ACTIONS[game]?.includes('menu-select');
  return {
    WAITING: [],
    VOTING: ['vote-click', 'vote-next', 'vote-command', 'vote-confirm', 'vote-timeout'],
    PREPARATION: menu ? ['menu-select'] : PREP_ACTIONS[game] ? [mechanism] : [],
    COUNTDOWN: [],
    PROGRESS: [mechanism, ...(menu ? ['menu-select'] : []), ...(EXTRA_MECHANISMS[game] ?? [])],
    END: [],
  };
}

function phaseActions(game, actions) {
  return {
    WAITING: ['observe'],
    VOTING: ['observe', 'vote-window'],
    PREPARATION: ['observe', 'look', ...(PREP_ACTIONS[game] ?? [])],
    COUNTDOWN: ['observe', 'look'],
    PROGRESS: actions,
    END: ['observe'],
  };
}

function reconnectExpectations(disconnect) {
  return disconnect.map(phase => ({
    phase,
    preserve: phase === 'END'
      ? ['identity', 'team', 'settled-score']
      : ['identity', 'team', 'world', 'game-mode', 'current-round'],
  }));
}

const GAME_TEST_MATRIX = deepFreeze(Object.fromEntries(
  Object.entries(MATRIX_DEFINITIONS).map(([game, contract]) => [game, {
    ...contract,
    signatureActions: SIGNATURE_ACTIONS[game],
    serverEvidence: SERVER_EVIDENCE[game],
    phaseActions: phaseActions(game, contract.actions),
    phaseMechanisms: phaseMechanisms(game, contract.mechanism),
    reconnect: reconnectExpectations(contract.disconnect),
  }]),
));

function gameContract(game) {
  const key = String(game || '').toLowerCase();
  const contract = GAME_TEST_MATRIX[key];
  if (!contract) throw new Error(`unknown game matrix profile: ${game}`);
  return contract;
}

function supportedMatrixGames() {
  return Object.keys(GAME_TEST_MATRIX);
}

function validateMatrix(matrix = GAME_TEST_MATRIX) {
  const errors = [];
  for (const [game, contract] of Object.entries(matrix)) {
    if (contract.token !== game) errors.push(`${game}: token must match key`);
    if (!contract.mechanism) errors.push(`${game}: mechanism is required`);
    if (!Array.isArray(contract.actions) || contract.actions.length === 0) errors.push(`${game}: actions are required`);
    if (Array.isArray(contract.actions)) {
      for (const action of contract.actions)
        if (!ACTION_TYPES.includes(action)) errors.push(`${game}: unsupported action ${action}`);
    }
    if (!Array.isArray(contract.disconnect) || contract.disconnect.some(phase => !phases.includes(phase)))
      errors.push(`${game}: invalid disconnect phase`);
    if (!Array.isArray(contract.score) || contract.score.length === 0) errors.push(`${game}: score evidence is required`);
    if (!Array.isArray(contract.serverEvidence) || contract.serverEvidence.length === 0) errors.push(`${game}: server evidence is required`);
    if (Array.isArray(contract.serverEvidence)) {
      for (const evidence of contract.serverEvidence)
        if (!SERVER_EVIDENCE_TYPES.includes(evidence)) errors.push(`${game}: unsupported server evidence ${evidence}`);
    }
    if (!Array.isArray(contract.signatureActions) || contract.signatureActions.length === 0)
      errors.push(`${game}: signature actions are required`);
    if (Array.isArray(contract.signatureActions) && Array.isArray(contract.actions)) {
      for (const action of contract.signatureActions)
        if (!contract.actions.includes(action)) errors.push(`${game}: signature action ${action} is not in actions`);
    }
    if (!Array.isArray(contract.checks) || contract.checks.length === 0) errors.push(`${game}: mechanism checks are required`);
    if (!contract.phaseActions || !contract.reconnect
      || contract.reconnect.length !== contract.disconnect.length)
      errors.push(`${game}: phase/reconnect contract is required`);
  }
  return errors;
}

module.exports = { phases, ACTION_TYPES, SERVER_EVIDENCE_TYPES, GAME_TEST_MATRIX, gameContract, supportedMatrixGames, validateMatrix };
