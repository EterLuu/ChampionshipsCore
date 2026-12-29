const test = require('node:test');
const assert = require('node:assert/strict');
const { Probes } = require('../src/probes');
const { beginFault } = require('../src/chaos');
const { recoveryErrors } = require('../src/validation');

const play = { round: 1, roleAfter: 'PLAYER', dead: false, stage: 'PROGRESS', minHeight: -64,
  position: { x: 1, y: 60, z: 1 }, world: 'minecraft:inst_battlebox_test',
  verified: true, displacement: 1, actions: 2, inventory: ['stone_sword', 'bow'] };

test('returning to a lobby, dead, without equipment or without renewed play fails', () => {
  const fault = { phase: 'COUNTDOWN', game: 'battlebox', round: 1, play };
  assert.deepEqual(recoveryErrors(fault), []);
  for (const change of [{ world: 'world' }, { world: 'minecraft:overworld' }, { position: { x: 0, y: -70, z: 0 } },
    { inventory: ['stone_sword'] }, { roleAfter: 'SPECTATOR' }, { dead: true }, { actions: 0 },
    { displacement: 0.99 }, { expectedWorld: 'elsewhere' }])
    assert.ok(recoveryErrors({ ...fault, play: { ...play, ...change } }).length);
});

test('elimination requires safe spectator landing and fresh movement and kit next round', () => {
  const fault = { phase: 'PROGRESS', round: 1, totalRounds: 2, game: 'tntrun',
    spectator: { ...play, world: 'minecraft:run_tntrun_test', roleAfter: 'SPECTATOR' } };
  assert.ok(recoveryErrors(fault).length);
  fault.nextRound = { ...play, world: 'minecraft:run_tntrun_next', round: 2, inventory: ['elytra', 'leather_boots', 'leather_chestplate'] };
  assert.deepEqual(recoveryErrors(fault), []);
  assert.ok(recoveryErrors({ ...fault, play }).length);
  assert.ok(recoveryErrors({ ...fault, spectator: null }).length);
});

test('FrostHunter replays PEACE but requires spectator recovery after kit delivery or freeze', () => {
  const active = { ...play, world: 'minecraft:run_frosthunter_test', inventory: [] };
  const fault = { game: 'frosthunter', action: 'disconnect', phase: 'PROGRESS', round: 1, totalRounds: 2,
    inventoryBefore: [], play: active };
  assert.deepEqual(recoveryErrors(fault), []);
  assert.ok(recoveryErrors({ ...fault, play: { ...active, inventory: ['bow'] } }).includes('missing kit compass'));
  for (const inventoryBefore of [['bow', 'diamond_pickaxe'], ['ice'], ['bow']]) {
    const out = { ...fault, inventoryBefore, spectator: { ...active, roleAfter: 'SPECTATOR' },
      nextRound: { ...active, round: 2 } };
    assert.ok(recoveryErrors(out).includes('eliminated player resumed in the same round'));
    assert.deepEqual(recoveryErrors({ ...out, play: null }), []);
    assert.ok(recoveryErrors({ ...out, play: null, nextRound: null }).length);
  }
});

test('survival credit cannot accumulate while the eliminated player spectates', () => {
  const fault = { phase: 'PROGRESS', round: 1, totalRounds: 1, game: 'skywars',
    spectator: { ...play, world: 'minecraft:run_skywars_test', roleAfter: 'SPECTATOR' },
    serverTrace: { play: { spectator: 30, specScores: ['16.0', '16'] } } };
  assert.deepEqual(recoveryErrors(fault), []);
  for (const scores of [[], ['16', '24'], ['NaN']]) {
    fault.serverTrace.play.specScores = scores;
    assert.ok(recoveryErrors(fault).length);
  }
});

test('the injected drop and one rescue leave both independent arrival teleports visible', () => {
  const s = { game: 'tgttos', stage: 'COUNTDOWN', round: 2 };
  const p = new Probes(s);
  const at = y => ({ x: 1, y, z: 1 });
  p.teleport(1, at(60), at(80), 'arena', 'arena');
  beginFault(s, 'void', s);
  p.teleport(2, at(80), at(-70), 'arena', 'arena');
  p.teleport(3, at(-70), at(80), 'arena', 'arena');
  assert.equal(s.doubleTeleportAnomalies.length, 0);
  p.teleport(4, at(80), at(90), 'arena', 'arena');
  assert.equal(s.doubleTeleportAnomalies.length, 1);
});

test('corrections and reconnect alone cannot establish displacement', () => {
  const s = { game: 'battlebox', stage: 'PROGRESS', role: 'PLAYER', round: 1, dead: false,
    worldReady: true, inventorySlots: play.inventory.map(name => ({ name })), attempts: 1 };
  const p = new Probes(s);
  const fault = beginFault(s, 'disconnect', s);
  const tick = (t, x) => p.recovery(t, { x, y: 80, z: 0 }, 'arena', -64);
  tick(1, 0);
  assert.equal(fault.play, undefined);
  s.attempts++;
  tick(2, 0);
  s.playActions = 2;
  p.teleport(5, play.position, { x: 25, y: 80, z: 0 }, 'arena', 'arena');
  tick(9, 25);
  assert.ok(recoveryErrors(fault).length);
  s.playActions++;
  tick(19, 26);
  tick(29, 26);
  assert.deepEqual(recoveryErrors(fault), []);
});

test('score credit must be exactly one valid kill and the two games have different outcomes', () => {
  const combat = { phase: 'PROGRESS', game: 'battlebox', round: 1, action: 'disconnect', combatLog: true,
    spectator: { ...play, roleAfter: 'SPECTATOR' } };
  for (const after of [0, 30, undefined]) {
    combat.killCredit = { opponent: 'blue', before: 0, after, expected: 15 };
    assert.ok(recoveryErrors(combat).length);
  }
  combat.killCredit.after = 15;
  assert.deepEqual(recoveryErrors(combat), []);
  assert.ok(recoveryErrors({ ...combat, play }).length);
  const frozen = { ...combat, game: 'frostbite-showdown', combatLog: false, frozenDisconnect: true,
    killCredit: { opponent: 'blue', before: 6, after: 12, expected: 6 } };
  assert.ok(recoveryErrors(frozen).length);
  frozen.play = { ...play, world: 'minecraft:run_frostbite-showdown_test', inventory: ['leather_helmet', 'leather_leggings'] };
  assert.deepEqual(recoveryErrors(frozen), []);
});

test('countdown world, equipment and awake role matter after cooldown', () => {
  const f = { phase: 'PROGRESS', game: 'laserbox', round: 1, action: 'death',
    spectator: { ...play, world: 'arena', roleAfter: 'SPECTATOR' } };
  assert.ok(recoveryErrors(f).length);
  f.play = { ...play, inventory: ['copper_hoe'] };
  assert.ok(recoveryErrors(f).includes('wrong arena world'));
  f.play.world = 'minecraft:inst_laserbox_test';
  assert.deepEqual(recoveryErrors(f), []);
});

test('only a surviving player can prove free settlement movement across a spectator hold', () => {
  for (const role of ['PLAYER', 'SPECTATOR']) {
    const s = { game: 'tgttos', stage: 'PROGRESS', role, round: 1, worldReady: true };
    const p = new Probes(s);
    const at = x => ({ x, y: 12, z: 0 });
    for (const stage of ['END', 'HELD_INTERMISSION']) {
      s.stage = stage;
      s.role = 'SPECTATOR';
      p.phaseChanged();
      p.recovery(1, at(0), 'arena', -64);
      p.recovery(20, at(2), 'arena', -64);
    }
    p.teleport(30, at(2), at(55), 'arena', 'arena2');
    Object.assign(s, { stage: 'PROGRESS', round: 2, role: 'PLAYER' });
    p.phaseChanged();
    if (role === 'SPECTATOR') assert.equal(s.survivorTransitions.length, 0);
    else {
      const [record] = s.survivorTransitions;
      assert.equal(record.endDistance, 2);
      assert.equal(record.holdDistance, 2);
      assert.equal(record.arrivals.length, 1);
      assert.equal(record.roleAfter, 'PLAYER');
    }
  }
});

test('a server trace overrides client predictions and detects the stale native spectator mode', () => {
  const trace = { world: 'inst_battlebox_test', mode: 'SURVIVAL', distance: 1.2, kit: ['STONE_SWORD', 'BOW'] };
  const f = { game: 'battlebox', phase: 'COUNTDOWN', round: 1, play, serverTrace: { play: trace } };
  assert.deepEqual(recoveryErrors(f), []);
  for (const change of [{ mode: 'SPECTATOR' }, { world: 'world' }, { distance: 0.98 }, { kit: ['BOW'] }]) {
    f.serverTrace.play = { ...trace, ...change };
    assert.ok(recoveryErrors(f).length);
  }
});

test('a held intermission requires the following bout even when totalRounds is missing', () => {
  const f = { game: 'battlebox', phase: 'HELD_INTERMISSION', round: 1, landing: play };
  assert.ok(recoveryErrors(f).length);
  f.nextRound = { ...play, round: 2 };
  assert.deepEqual(recoveryErrors(f), []);
});

test('a later elimination is distinct from a completed void rescue', () => {
  const active = { ...play, world: 'minecraft:run_riptiderush_test', verifiedAt: 90 };
  const f = { game: 'riptide', phase: 'PROGRESS', action: 'void', round: 1, play: active,
    spectator: { ...active, roleAfter: 'SPECTATOR', tick: 200 } };
  assert.deepEqual(recoveryErrors(f), []);
  f.spectator.tick = 60;
  assert.ok(recoveryErrors(f).includes('eliminated player resumed in the same round'));
});

test('native action counters reject predicted swings with no server input', () => {
  const trace = { world: 'inst_battlebox_test', mode: 'SURVIVAL', distance: 1.2, actions: 0 };
  const f = { game: 'battlebox', phase: 'COUNTDOWN', round: 1, play, serverTrace: { play: trace } };
  assert.ok(recoveryErrors(f).some(message => message.includes('gameplay input')));
  trace.actions = 1;
  assert.deepEqual(recoveryErrors(f), []);
});

test('recovery walk sends a serializable 26.3 arm swing', () => {
  const { EventEmitter } = require('node:events');
  const { attachClient } = require('../src/client');
  const { loadGround } = require('../src/__tests__/support/terrain');
  const serializer = require('@wp2508/minecraft-protocol').createSerializer({
    state: 'play', isServer: false, version: '26.3',
  });
  const client = new EventEmitter();
  client.state = 'play';
  const sent = [];
  client.write = (name, params) => {
    serializer.createPacketBuffer({ name, params });
    sent.push(name);
  };
  let tick, start;
  const timers = {
    setInterval(callback) { tick = callback; return callback; },
    clearInterval() {},
    setTimeout(callback) { start = callback; return callback; },
    clearTimeout() {},
  };
  const state = { active: false, loggedIn: false };
  attachClient(client, { action: 'game', game: 'parkourwarrior' }, 0,
    { count: 1, loggedIn: 0, actionPackets: 0, fatalErrors: [] }, state, timers);
  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  client.emit('position', { teleportId: 1, x: 8, y: 64, z: 8, yaw: 0, pitch: 0, flags: {} });
  start();
  Object.assign(state, { stage: 'PROGRESS', role: 'PLAYER', round: 1, game: 'parkourwarrior' });
  beginFault(state, 'death', state);
  for (let i = 0; i < 12; i++) tick();
  assert.ok(sent.includes('punch'));
});

test('a new match on the same map cannot complete an old recovery', () => {
  const s = { game: 'tgttos', round: 1, stage: 'COUNTDOWN', role: 'PLAYER', worldReady: true };
  const p = new Probes(s);
  const fault = beginFault(s, 'void', s);
  fault.voidAt = 12;
  for (const stage of ['END', 'WAITING', 'PROGRESS']) {
    s.stage = stage;
    p.phaseChanged();
  }
  p.recovery(60, play.position, 'arena', -64);
  assert.equal(fault.closed, true);
  assert.equal(fault.play, undefined);
});

test('world games must recover in their own generation, never in transit or the other slot', () => {
  for (const game of ['bingo', 'minehunt']) {
    const world = 'minecraft:' + game + '_g12';
    const inventory = ['filled_map', 'compass', 'stone_pickaxe'];
    const fault = { phase: 'PROGRESS', round: 1, game, play: { ...play, server: game, world, inventory } };
    assert.deepEqual(recoveryErrors(fault), []);
    for (const bad of ['minecraft:overworld', game === 'bingo' ? 'minehunt_g12' : 'bingo_g12'])
      assert.ok(recoveryErrors({ ...fault, play: { ...fault.play, world: bad } }).length);
  }
});

test('a completed proxy return may clear the current role after verified recovery', () => {
  const { chaosErrors } = require('../src/validation');
  const event = { name: 'bot', game: 'bingo', phase: 'PROGRESS', action: 'disconnect', round: 1, role: 'PLAYER' };
  const bot = { name: 'bot', worldReady: true, activeAtFinish: true, role: null,
    reconnectHistory: [{ phase: 'PROGRESS', identityPreserved: true, worldReadyAfter: true }],
    faultRecoveries: [{ ...event, play }] };
  assert.deepEqual(chaosErrors([bot], [event]), []);
  for (const change of [{ play: { ...play, verified: false } }, { round: 2 }, { game: 'minehunt' }]) {
    assert.ok(chaosErrors([{ ...bot, faultRecoveries: [{ ...event, play, ...change }] }], [event])
      .some(error => error.includes('missing role')));
  }
});
