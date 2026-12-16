const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { attachClient } = require('../client');
const { AdaptiveTickGovernor, parseMspt } = require('../tick-governor');
const { loadGround } = require('./support/terrain');
const { PhaseTracker } = require('../phase');
const { telemetryFrame } = require('../packets');

const payload = overrides => ({ channel: 'cc:test_telemetry', data: Buffer.from(JSON.stringify({
  v: 1, source: 'core', game: 'tntrun', map: 'arena', phase: 'COUNTDOWN', stage: 'COUNTDOWN',
  role: 'PLAYER', round: 2, totalRounds: 3, timerRemaining: 17, serverTick: 200, ts: 1000,
  movementFrozen: false, ...overrides,
})) });

test('v1 optional telemetry validation, timer-only updates, bounded samples and stage-only transitions', () => {
  for (const bad of [{ stage: 'bogus' }, { movementFrozen: 1 }, { serverTick: '123' },
    { timerRemaining: -1 }, { totalRounds: 1 }, { serverTick: 0.5 }])
    assert.equal(telemetryFrame(payload(bad)), null);
  const p = new PhaseTracker();
  const feed = data => p.observe('custom_payload', payload(data));
  assert.equal(feed({ stage: 'SCHEDULE_COUNTDOWN' }).stage, 'SCHEDULE_COUNTDOWN');
  assert.equal(feed().stage, 'COUNTDOWN');
  assert.equal(feed({ movementFrozen: true }).movementFrozen, true);
  for (let i = 1; i <= 520; i++)
    assert.equal(feed({ movementFrozen: true, serverTick: 200 + i * 20, timerRemaining: 520 - i }), null);
  assert.equal(p.serverTick, 10600);
  assert.equal(p.timerRemaining, 0);
  assert.equal(p.timerSamples.length, 512);
  assert.deepEqual(p.stageHistory, ['SCHEDULE_COUNTDOWN', 'COUNTDOWN']);
  assert.equal(p.totalRounds, 3);
  p.reset();
  assert.deepEqual(p.timerSamples, []);
});

function bot(settings = {}) {
  const client = new EventEmitter();
  const writes = [], intervals = new Map(), timeouts = new Set();
  const state = { name: 'autobot00' };
  client.state = 'play';
  client.write = (name, params) => writes.push({ name, params });
  const timers = {
    setInterval(fn, ms) { intervals.set(fn, ms); return fn; },
    clearInterval(fn) { intervals.delete(fn); },
    setTimeout(fn) { timeouts.add(fn); return fn; },
    clearTimeout(fn) { timeouts.delete(fn); },
  };
  const stop = attachClient(client, { action: 'game', ...settings }, 0,
    { actionPackets: 0, teleportConfirmations: 0, loggedIn: 0 }, state, timers);
  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  client.emit('position', { teleportId: 1, x: 8, y: 64, z: 8, yaw: 0, pitch: 0 });
  for (const fn of timeouts) { timeouts.delete(fn); fn(); }
  return { client, writes, state, intervals, stop,
    tick(n) { for (let i = 0; i < n; i++) for (const fn of intervals.keys()) fn(); } };
}

test('26.3 play clock respects protocol aliases and frozen steps without extra intervals', () => {
  const b = bot();
  const { client, state, intervals } = b;
  assert.deepEqual([...intervals.values()], [50]);
  client.emit('custom_payload', payload());
  client.emit('custom_payload', payload({ timerRemaining: 16, serverTick: 220, ts: 1200 }));
  assert.equal(state.timerSamples.length, 2);
  assert.equal(state.timerRemaining, 16);
  assert.equal(state.phaseTransitions.length, 1);
  client.emit('boss_bar', { title: { text: 'Time 00:16' } });
  assert.equal(state.bossBarSamples[0].timerRemaining, 16);
  client.emit('set_ticking_state', { tick_rate: 80, is_frozen: false });
  assert.deepEqual([...intervals.values()], [13]);
  b.tick(3);
  client.emit('ticking_state', { tickRate: 100, isFrozen: false });
  assert.deepEqual([...intervals.values()], [10]);
  b.tick(2);
  client.emit('ticking_state', { tickRate: 100, isFrozen: true });
  assert.equal(intervals.size, 0);
  b.tick(10);
  assert.equal(state.clientTick, 5);
  client.emit('step_tick', { tick_steps: 3 });
  client.emit('ticking_step', { tickSteps: 2 });
  assert.equal(state.clientTick, 10);
  client.emit('ticking_state', { tickRate: 400, isFrozen: false });
  assert.deepEqual([...intervals.values()], [5]);
  assert.equal(state.lastTickRate, 400);
  b.stop();
  assert.equal(intervals.size, 0);
});

test('equal tick counts yield the same physics path regardless of wall cadence', () => {
  function path(rate) {
    const b = bot();
    b.client.emit('ticking_state', { tick_rate: rate, is_frozen: false });
    b.client.emit('custom_payload', payload({ phase: 'PROGRESS', stage: 'PROGRESS' }));
    b.tick(30);
    b.stop();
    return b.writes.filter(w => w.name.startsWith('position'));
  }
  const baseline = path(20);
  assert.ok(baseline.length > 12);
  for (const rate of [40, 60, 80, 100]) assert.deepEqual(path(rate), baseline);
});

test('reactive spectator probes target visible bodies and interactive terrain only while spectating', () => {
  for (const settings of [{ action: 'spectator-probe' }, { spectatorProbe: true }]) {
    const b = bot(settings);
    const data = require('minecraft-data')('26.3');
    b.client.emit('custom_payload', payload({ phase: 'PROGRESS', stage: 'PROGRESS', role: 'SPECTATOR' }));
    b.client.emit('spawn_entity', { entityId: 3, type: data.entitiesByName.happy_ghast.id, x: 8, y: 64, z: 8.4 });
    b.client.emit('block_change', { location: { x: 8, y: 64, z: 8 }, type: data.blocksByName.stone_pressure_plate.defaultState });
    b.tick(10);
    for (const name of ['attack', 'use_entity', 'use_item', 'window_click', 'block_place'])
      assert.ok(b.writes.some(w => w.name === name), name);
    assert.ok(b.writes.filter(w => w.name === 'window_click').every(w => ![5, 40, 41].includes(w.params.slot)));
    assert.equal(b.state.spectatorProbeStats.bodyPassThroughs, 1);
    assert.equal(b.state.spectatorProbeStats.entityAttacksAttempted, 1);
    assert.equal(b.state.spectatorProbeStats.blockInteractsAttempted, 1);
    b.client.emit('custom_payload', payload({ role: 'PLAYER' }));
    b.tick(12);
    assert.equal(b.state.spectatorProbeStats.entityAttacksAttempted, 1);
    b.stop();
  }
});

test('governor samples CPU deltas, load and Paper average, applies hysteresis and always restores', async () => {
  const commands = [];
  let user = 10, idle = 90, load = 0;
  const host = { cpus: () => [{ times: { idle, user } }], loadavg: () => [load] };
  const rcon = { async execute(cmd) { commands.push(cmd); return '§a◴ 5.2/1.1/19.0, 6/2/21'; } };
  assert.equal(parseMspt('MSPT: 12.4'), 12.4);
  const g = new AdaptiveTickGovernor(rcon, { host, maxTps: 80 });
  await g.start();
  try {
    user += 20; idle += 80;
    await g.sample();
    assert.equal(g.targetTps, 40);
    assert.equal(g.history[0].mspt, 5.2);
    assert.equal(await g.adjust({ cpuUsage: 0.8, mspt: 5 }), 40);
    assert.equal(await g.adjust({ cpuUsage: 0.5, mspt: 23 }), 20);
    assert.equal(await g.adjust({ cpuUsage: 0.1, achievedTps: 20 }), 40);
    assert.equal(await g.adjust({ cpuUsage: 0.1, achievedTps: 30 }), 20);
    assert.equal(await g.adjust({ cpuUsage: 0.2, mspt: 5 }), 40);
    idle += 100; load = 0.91;
    await g.sample();
    assert.equal(g.targetTps, 20);
  } finally { await g.stop(); }
  assert.equal(commands.at(-1), 'tick rate 20');
  const pinned = new AdaptiveTickGovernor(rcon, { pinned: true });
  assert.equal(await pinned.adjust({ cpuUsage: 0.2, mspt: 1 }), 20);
  pinned.failure = new Error('sample failure');
  await assert.rejects(pinned.stop(), /sample failure/);
  assert.equal(commands.at(-1), 'tick rate 20');
});

test('coordinator isolates client host and login cadence and restores the server when clients fail', async () => {
  const { runBotProcesses } = require('../cli');
  const commands = [];
  const rcon = { async execute(command) { commands.push(command); } };
  await assert.rejects(runBotProcesses({ host: '127.0.0.1', intervalMs: 0, tickGovernor: true, minTps: 40 },
    undefined, async settings => {
      settings.onSample({ server: 'core', serverTick: 40, ts: 1000 });
      throw new Error('client failure');
    }, rcon), /client failure/);
  assert.deepEqual(commands, ['tick rate 40', 'tick rate 20']);
});
