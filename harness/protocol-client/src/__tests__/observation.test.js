const test = require('node:test');
const assert = require('node:assert/strict');
const { Probes, bossSeconds, timerErrors } = require('../probes');
const { validateReport, chaosErrors } = require('../validation');
const { CoreTestControl, commandForStart } = require('../core-control');
const { validateSettings, runWithCoreSession } = require('../cli');
const { ChaosInjector, disconnectAt } = require('../chaos');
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
  probes.movement(16, pos(1), true, true);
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
    identityMode: 'offline', leaseSecret: 'z'.repeat(32), leaseServerId: 'local', coreAutoRun: true,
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
      ['local', sessionId, '1', name, offlineUuid(name)]);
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
