const test = require('node:test');
const assert = require('node:assert/strict');
const { validateSettings, applyMatrixExpectations } = require('../cli');

function settings(overrides = {}) {
  return {
    mode: 'window', action: 'idle', count: 1, startIndex: 0, clientsPerProcess: 1,
    stopFile: null, ...overrides,
  };
}

test('resident mode requires idle or a game action and a new absolute stop file', () => {
  assert.throws(() => validateSettings(settings({ mode: 'resident' }), () => false), /requires CC_TEST_STOP_FILE/);
  assert.throws(() => validateSettings(settings({ mode: 'resident', stopFile: '/tmp/stop', action: 'walk' }), () => false), /requires CC_TEST_ACTION=idle/);
  assert.doesNotThrow(() => validateSettings(settings({ mode: 'resident', stopFile: '/tmp/stop' }), () => false));
  assert.doesNotThrow(() => validateSettings(settings({ mode: 'resident', stopFile: '/tmp/stop', action: 'game', game: 'tntrun' }), () => false));
  assert.doesNotThrow(() => validateSettings(settings({ mode: 'resident', stopFile: '/tmp/stop', action: 'game' }), () => false));
});

test('window mode retains the existing action profiles and stop-file checks', () => {
  for (const action of ['idle', 'look', 'walk', 'bingo-walk'])
    assert.doesNotThrow(() => validateSettings(settings({ action }), () => false));
  assert.doesNotThrow(() => validateSettings(settings({ action: 'game', game: 'tntrun' }), () => false));
  assert.throws(() => validateSettings(settings({ stopFile: 'relative.finished' }), () => false), /absolute path/);
  assert.throws(() => validateSettings(settings({ stopFile: '/tmp/old.finished' }), () => true), /does not already exist/);
});

test('CI disconnect injection accepts only known game phases', () => {
  assert.doesNotThrow(() => validateSettings(settings({ disconnectPhase: 'progress' }), () => false));
  assert.doesNotThrow(() => validateSettings(settings({ disconnectPhases: ['PREPARATION', 'PROGRESS'] }), () => false));
  assert.throws(() => validateSettings(settings({ disconnectPhase: 'playing' }), () => false), /unsupported disconnect phase/);
});

test('matrix expectations derive reconnect phases from injected disconnect phases', () => {
  const settingsValue = settings({
    coreAutoSession: true, action: 'game', game: 'tntrun',
    disconnectPhases: ['COUNTDOWN', 'PROGRESS'],
  });
  applyMatrixExpectations(settingsValue);
  assert.equal(settingsValue.expectedReconnectPhases, 'COUNTDOWN,PROGRESS');
  assert.equal(settingsValue.expectedReconnects, 2);
});

test('Core auto session accepts a game profile while retaining the default idle mode', () => {
  const base = settings({
    mode: 'resident', action: 'game', game: 'tntrun', stopFile: '/tmp/stop',
    identityMode: 'cc-web', coreAutoSession: true, count: 64, startIndex: 0,
    prefix: 'autobot', clientsPerProcess: 8, coreSessionMode: 'single',
    coreGame: 'tntrun', coreMap: 'astra', coreRcon: { host: 'core', password: 'secret' },
  });
  assert.doesNotThrow(() => validateSettings(base, () => false));
});

test('game mode rejects a token without a matrix profile', () => {
  assert.throws(() => validateSettings(settings({ action: 'game', game: 'unknown-game' }), () => false), /unsupported CC_TEST_GAME/);
});

test('window action slots are bounded and resident manual mode cannot mutate blocks', () => {
  assert.doesNotThrow(() => validateSettings(settings({ voteSlot: 12, submitSlot: 20 }), () => false));
  assert.throws(() => validateSettings(settings({ voteSlot: 54 }), () => false), /window action slots/);
  assert.throws(() => validateSettings(settings({ mode: 'resident', action: 'idle', stopFile: '/tmp/stop', allowWorldMutation: true }), () => false), /requires a window or Core automatic session/);
});

test('Core automatic sessions inherit matrix evidence expectations', () => {
  const settingsValue = settings({ coreAutoSession: true, action: 'game', game: 'buildmart' });
  applyMatrixExpectations(settingsValue);
  assert.equal(settingsValue.expectedPhases, 'WAITING,PROGRESS,END');
  assert.equal(settingsValue.expectedMechanisms, 'collect-place-submit');
  assert.match(settingsValue.expectedActions, /block-dig/);
  assert.equal(settingsValue.expectedScorePackets, 1);
  assert.equal(settingsValue.expectedServerEvidence, 'block-change,item,scoreboard');
});

test('lease failure releases the Core session and Web identities even when stop fails', async () => {
  const { runWithCoreSession } = require('../cli');
  const calls = [];
  const control = {
    async start() { calls.push('start'); return { sessionId: 'owner' }; },
    async status() { return { state: 'STOPPING', sessionId: 'owner' }; },
    async leaseWeb() { throw Error('lease failed'); },
    async stop() { calls.push('stop'); throw Error('stop failed'); },
  };
  await assert.rejects(runWithCoreSession({ coreAutoStop: true, webDisableOnFinish: true }, control,
    () => assert.fail('clients must wait for leases'), async () => calls.push('disable')),
  error => error instanceof AggregateError && error.errors.map(e => e.message).join(',') === 'lease failed,stop failed');
  assert.deepEqual(calls, ['start', 'stop', 'disable']);
});
test('a rejected or superseded session cannot rotate or disable the new roster', async () => {
  const { runWithCoreSession } = require('../cli');
  const calls = [];
  const control = {
    async start() { throw Error('rejected'); },
    async leaseWeb() { throw Error('replaced'); },
    async status() { return { state: 'READY', sessionId: 'replacement' }; },
    async stop() { calls.push('stop'); },
  };
  const run = () => runWithCoreSession({ identityMode: 'cc-web', webDisableOnFinish: true }, control,
    () => assert.fail('no clients'), async () => calls.push('disable'),
    async () => { calls.push('provision'); return { credentials: {} }; });
  await assert.rejects(run(), /rejected/);
  assert.deepEqual(calls, []);
  control.start = async () => { calls.push('start'); return { sessionId: 'owner' }; };
  await assert.rejects(run(), /Refusing to disable/);
  assert.deepEqual(calls, ['start', 'provision']);
});

test('preconfigured Bot slots require an explicit password for every assigned identity', () => {
  const config = settings({ prefix: 'autobot', count: 2, credentials: { autobot00: { password: 'one' } } });
  assert.throws(() => validateSettings(config), /Missing Bot credential for autobot01/);
  config.credentials.autobot01 = { password: 'two' };
  assert.doesNotThrow(() => validateSettings(config));
});

test('the feast menu keeps the case of its paths and reaches client workers', t => {
  const file = require('node:path').join(require('node:os').tmpdir(), `Feast-${process.pid}.yml`);
  require('node:fs').writeFileSync(file, 'requests:\n  a:\n    name: 蓝冰\n    material: BLUE_ICE\n');
  Object.assign(process.env, { CC_TEST_FEAST_MENU: file, CC_TEST_FEAST_PRACTICE: 'blue_ice, bread' });
  t.after(() => {
    require('node:fs').rmSync(file);
    delete process.env.CC_TEST_FEAST_MENU;
    delete process.env.CC_TEST_FEAST_PRACTICE;
  });
  assert.deepEqual(require('../cli').config().feast, { dishes: { 蓝冰: ['blue_ice'] }, practice: ['blue_ice', 'bread'] });
});

test('only explicit cooking opts a manual resident into kitchen block actions', () => {
  const s = settings({ mode: 'resident', action: 'game', stopFile: '/tmp/stop', allowWorldMutation: true });
  assert.throws(() => validateSettings(s, () => false), /explicit Feast menu/);
  s.feast = { dishes: { 面包: ['bread'] } };
  assert.doesNotThrow(() => validateSettings(s, () => false));
  assert.throws(() => validateSettings({ ...s, game: 'tgttos' }, () => false), /explicit Feast menu/);
});
