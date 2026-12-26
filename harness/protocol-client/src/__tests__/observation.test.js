const test = require('node:test');
const assert = require('node:assert/strict');
const { Probes, bossSeconds, timerErrors } = require('../probes');
const { collectEvidence, validateReport, chaosErrors } = require('../validation');
const { CoreTestControl, commandForStart } = require('../core-control');
const { validateSettings, runWithCoreSession } = require('../cli');
const { ChaosInjector, disconnectAt, trigger, phases } = require('../chaos');
const { shardSettings } = require('../shards');
const { offlineUuid } = require('../lease-token');

const pos = x => ({ x, y: 64, z: 0 });
const participant = () => ({ name: 'bot00', game: 'tntrun', round: 2, phase: 'COUNTDOWN',
  role: 'PLAYER', stage: 'COUNTDOWN', movementFrozen: false });
const validate = player => validateReport({ players: [player] }, { verifyUxProbes: true });

test('inter-round teleports survive world changes and distinguish introductions', () => {
  const state = participant(), probes = new Probes(state);
  probes.teleport(1, pos(0), pos(0), 'lobby', 'arena', false);
  assert.ok(validate(state).passed);
  probes.teleport(2, pos(0), pos(4), 'arena', 'arena', false);
  assert.equal(state.doubleTeleportAnomalies.length, 1);
  assert.match(validate(state).errors[0], /doubleTeleport/);
  const introduction = { ...participant(), ruleIntroduction: true };
  const intro = new Probes(introduction);
  for (let i = 0; i < 150; i++) intro.teleport(i, pos(1), pos(30), 'arena', 'arena', false);
  assert.equal(introduction.teleportHistory.length, 128);
  assert.equal(introduction.doubleTeleportAnomalies.length, 0);
});

test('lobby fall setbacks require active movement, clustered corrections and an unlocked phase', () => {
  const state = { ...participant(), phase: 'WAITING', stage: 'HELD_INTERMISSION' };
  const probes = new Probes(state);
  for (const t of [1, 2, 3, 4]) probes.teleport(t, pos(0.2), pos(0), 'a', 'a', false);
  for (const t of [5, 40, 46, 52]) probes.teleport(t, pos(0.2), pos(0), 'a', 'a', true);
  assert.ok(validate(state).passed);
  probes.teleport(60, pos(0.2), pos(0), 'a', 'a', true);
  assert.match(validate(state).errors[0], /setbackStorm/);
  state.movementFrozen = true;
  for (const t of [61, 62, 63, 64]) probes.teleport(t, pos(0.2), pos(0), 'a', 'a', true);
  assert.equal(state.setbackStormAnomalies.length, 1);
});

test('unobstructed movement checks distinguish a wall, a lock, free travel and countdown escape', () => {
  for (const stage of ['HELD_INTERMISSION', 'COUNTDOWN', 'PROGRESS']) {
    const state = { ...participant(), stage }, probes = new Probes(state);
    for (let t = 0; t < 20; t++) probes.movement(t, pos(0), true, false);
    for (let t = 20; t <= 35; t++) probes.movement(t, pos(t * 0.1), true, true);
    assert.ok(validate(state).passed);
    for (let t = 36; t <= 51; t++) probes.movement(t, pos(4), true, true);
    assert.match(validate(state).errors[0], /movementLock/);
  }
  const state = { ...participant(), movementFrozen: true }, probes = new Probes(state);
  for (let t = 0; t <= 15; t++) probes.movement(t, pos(0), true, true);
  assert.ok(validate(state).passed);
  for (let t = 16; t <= 31; t++) probes.movement(t, pos(1), true, true);
  assert.equal(state.movementLockAnomalies.length, 1);
});

test('100 TPS countdown uses server ticks and excludes schedule and rule introduction from pacing', () => {
  const samples = Array.from({ length: 18 }, (_, i) => ({ ...participant(),
    timerRemaining: 17 - i, serverTick: 100 + i * 20, ts: 1000 + i * 200 }));
  assert.deepEqual(timerErrors(samples), []);
  const short = samples.slice(-6);
  assert.match(timerErrors([{ ...samples[0], stage: 'SCHEDULE_COUNTDOWN' }, ...short])[0], /below 15/);
  assert.match(timerErrors([{ ...samples[0], stage: 'PREPARATION', ruleIntroduction: true }, ...short])[0], /below 15/);
  assert.deepEqual(timerErrors([{ ...samples[5], stage: 'PREPARATION' }, ...short]), []);
  assert.match(timerErrors([samples[0], { ...samples[1], serverTick: 125 }])[0], /drift/);
  assert.match(timerErrors([samples[1], samples[0]])[0], /increased/);
  assert.equal(bossSeconds({ text: '剩余 1:07' }), 67);
  assert.equal(bossSeconds('准备 17 秒'), 17);
  const state = participant(), probes = new Probes(state);
  short.forEach(sample => probes.timer(sample));
  for (let i = 0; i < 550; i++) probes.timer({ ...samples[0], stage: 'PROGRESS', timerRemaining: 600 - i, serverTick: i * 20 });
  assert.equal(state.timerSamples.length, 512);
  assert.match(validate(state).errors[0], /below 15/);
});

test('OBSERVE signs flexible offline leases and waits without running a test match', async () => {
  const settings = { mode: 'resident', action: 'game', stopFile: '/tmp/unused', coreSessionMode: 'observe',
    identityMode: 'offline', leaseSecret: require('../lease-token').deriveLeaseSecret('z'.repeat(32)), leaseServerId: 'cc-core', coreAutoRun: true,
    coreAutoStop: true, coreAutoSession: true, coreRcon: { host: 'local', password: 'fake' },
    clientsPerProcess: 8, prefix: 'bot', startIndex: 4, count: 2 };
  validateSettings(settings, () => false);
  const sessionId = '01234567-1234-4234-8123-123456789abc';
  const commands = [];
  let closed = false;
  const control = new CoreTestControl(settings, { async execute(command) {
    commands.push(command);
    const action = command.split(' ')[4];
    if (action === 'status') return JSON.stringify(closed ? { action: 'none' } : { action, session: {
      sessionId, state: 'READY', mode: 'OBSERVE', bound: 2, transientTeams: 0, eventRound: -1,
      standings: 0, webLeases: 0, leaseFailed: false, cleanupFailed: false,
    } });
    if (action === 'stop') closed = true;
    return JSON.stringify({ action: action === 'observe' ? 'created' : action, sessionId });
  } });
  await runWithCoreSession(settings, control, async () => ({ success: true }));
  assert.equal(commands[0], 'cc game test --json observe start 2 bot 4');
  for (const [i, name] of ['bot04', 'bot05'].entries()) {
    const line = commands[i + 1];
    assert.ok(line.startsWith('cc game test --json lease-token v1.'));
    assert.ok(line.endsWith(sessionId));
    assert.deepEqual(Buffer.from(line.split('.')[1], 'base64url').toString().split('\n').slice(0, 5),
      ['cc-core', sessionId, '1', name, offlineUuid(name)]);
  }
  assert.equal(closed, true);
  assert.ok(!commands.some(command => command.includes(' run ')));
  assert.throws(() => commandForStart({ ...settings, prefix: 'evil command' }));
  assert.throws(() => validateSettings({ ...settings, coreSessionMode: 'single' }, () => false), /64-seat/);
  assert.throws(() => validateSettings({ ...settings, identityMode: 'cc-web', count: 64 }, () => false), /roster/);
});

test('phase chaos targets global seats across shards, deduplicates and checks recovery', async () => {
  const settings = { count: 64, startIndex: 3, prefix: 'bot', intervalMs: 0, disconnectBotLimit: 4,
    chaosBotLimit: 1, voidPhases: ['SCHEDULE_COUNTDOWN'], deathPhases: ['HELD_INTERMISSION'],
    disconnectPhases: ['SCHEDULE_COUNTDOWN', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'HELD_INTERMISSION', 'END'] };
  const worker = shardSettings(settings, { startIndex: 11, count: 8 }, '/tmp/unused', 8);
  const state = { injectedDisconnectPhases: new Set() };
  for (const stage of settings.disconnectPhases) {
    assert.equal(disconnectAt(settings, 6, { stage }, state), stage);
    assert.equal(disconnectAt(worker, 11, { stage }, state), null);
    assert.equal(disconnectAt({ ...worker, disconnectBotLimit: null }, 11, { stage }, state), stage);
  }
  const sent = [];
  const chaos = new ChaosInjector(settings, { async execute(cmd) { sent.push(cmd); return 'ok'; } });
  for (const stage of settings.disconnectPhases)
    for (const name of ['bot03', 'bot03', 'bot04', '@a'])
      chaos.transition({ name, transition: { source: 'telemetry', stage, round: 2, role: 'PLAYER' } });
  const events = await chaos.finish();
  assert.deepEqual(sent, ['execute at bot03 run tp bot03 ~ -70 ~', 'minecraft:kill bot03']);
  const p = { name: 'bot03', role: 'SPECTATOR', worldReady: true, activeAtFinish: true, deadAtFinish: false };
  assert.deepEqual(chaosErrors([p], events), []);
  assert.ok(chaosErrors([{ ...p, deadAtFinish: true }], events).length);
  assert.ok(chaosErrors([{ ...p, scoreHistory: [{ value: NaN }] }], events).length);
});

test('spectator interference checks distinguish own score changes from team or settlement updates', () => {
  const player = participant();
  const base = { entry: player.name, objective: 'points', phase: 'PROGRESS', role: 'SPECTATOR',
    game: player.game, round: 2, spectatorActions: 0, value: 0 };
  player.scoreHistory = [base, { ...base, entry: 'red', spectatorActions: 2, value: 10 }];
  assert.ok(validate(player).passed);
  player.scoreHistory.push({ ...base, spectatorActions: 2, value: 10 });
  assert.match(validate(player).errors[0], /score changed during spectator probe/);
  player.scoreHistory.at(-1).phase = 'END';
  assert.ok(validate(player).passed);
});

test('chaos distinguishes loading, rule introduction and arena preparation within one round', async () => {
  const selected = ['LOADING', 'INTRODUCTION', 'PREPARATION'];
  const settings = { count: 1, startIndex: 0, prefix: 'bot', voidPhases: selected,
    disconnectPhases: selected };
  const chaos = new ChaosInjector(settings, { execute: async () => 'ok' });
  const state = { injectedDisconnectPhases: new Set() };
  for (const phase of selected) {
    assert.ok(phases.includes(phase));
    const transition = { source: 'telemetry', game: 'tntrun', round: 1, to: 'PREPARATION',
      stage: phase === 'LOADING' ? phase : 'PREPARATION', ruleIntroduction: phase === 'INTRODUCTION' };
    assert.equal(disconnectAt(settings, 0, transition, state), phase);
    assert.equal(trigger({ ...transition, to: undefined, phase: 'PREPARATION' }), phase);
    state.injectedDisconnectPhases.add(phase);
    assert.equal(disconnectAt(settings, 0, transition, state), null);
    for (let i = 0; i < 2; i++) chaos.transition({ name: 'bot00', transition });
  }
  assert.deepEqual((await chaos.finish()).map(event => event.phase), selected);
});

test('both held frames belong to the same handoff across the schedule countdown', () => {
  const state = { ...participant(), round: 1, phase: 'WAITING', stage: 'HELD_INTERMISSION' };
  const probes = new Probes(state);
  probes.teleport(1, pos(0), pos(100), 'a', 'a', false);
  state.round = 2;
  for (const stage of ['SCHEDULE_COUNTDOWN', 'HELD_INTERMISSION', 'LOADING']) {
    state.stage = stage;
    probes.phaseChanged();
  }
  probes.teleport(2, pos(100), pos(200), 'a', 'a', false);
  assert.deepEqual(state.doubleTeleportAnomalies.map(e => e.round), [2]);
});

test('aggregate evidence retains the player and message for every timer anomaly', () => {
  const player = { ...participant(), timerAnomalies: ['round 2 COUNTDOWN timer stalled'] };
  assert.deepEqual(collectEvidence([player]).timerAnomalies,
    [{ player: player.name, message: player.timerAnomalies[0] }]);
});

test('a turn back to the origin and a corrected initial prediction do not indicate a lock change', () => {
  for (const movementFrozen of [true, false]) {
    const state = { ...participant(), movementFrozen };
    const probes = new Probes(state);
    for (let t = 0; t <= 15; t++) probes.movement(t, pos(t === 4 ? 0.43 : 0), true, true);
    assert.equal(state.movementProbes.length, 1);
    assert.equal(state.movementProbes[0].furthest, 0.43);
    assert.deepEqual(state.movementLockAnomalies, []);
  }
});

test('a frozen client may predict movement again after the first observation window', () => {
  const state = { ...participant(), movementFrozen: true }, probes = new Probes(state);
  for (let t = 0; t <= 60; t++) {
    if (t === 21) probes.teleport(t, pos(0.63), pos(0), 'arena', 'arena', true);
    probes.movement(t, pos(t >= 17 && t < 21 ? 0.43 : 0), true, true);
  }
  assert.deepEqual(state.movementLockAnomalies, []);
  for (let t = 61; t <= 85; t++) probes.movement(t, pos(0.43), true, true);
  assert.equal(state.movementLockAnomalies.length, 1);
});

test('a mid-countdown reconnect cannot time the full window but still measures drift and later rounds', () => {
  const first = { ...participant(), round: 3, timerRemaining: 14, serverTick: 10329, reconnected: true };
  const next = { ...first, reconnected: false, timerRemaining: 13, serverTick: 10349 };
  assert.deepEqual(timerErrors([first, next]), []);
  assert.match(timerErrors([first, { ...next, serverTick: 10360 }])[0], /drift/);
  assert.match(timerErrors([first, next, { ...next, round: 4 }])[0], /below 15/);
});

test('Parkour Tag selection expiry separates the team platform and cage teleports', () => {
  const state = { ...participant(), game: 'parkourtag', stage: 'PREPARATION', phase: 'PREPARATION' };
  const probes = new Probes(state);
  const arrive = tick => probes.teleport(tick, pos(0), pos(40), 'arena', 'arena', false);
  const timer = (serverTick, timerRemaining) => probes.timer({ game: state.game, round: 2,
    stage: 'PREPARATION', serverTick, timerRemaining });
  arrive(1);
  timer(1, 20);
  timer(401, 0);
  arrive(401);
  assert.deepEqual(state.doubleTeleportAnomalies, []);
  timer(401, 0);
  arrive(402);
  assert.equal(state.doubleTeleportAnomalies.length, 1);
});
