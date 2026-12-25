const assert = require('node:assert/strict');
const test = require('node:test');
const { shardPlans, aggregateShards } = require('../shards');

const settings = { count: 18, startIndex: 4, clientsPerProcess: 8, prefix: 'autobot' };
function reports(plans) {
  return plans.map(p => ({ count: p.count, activeAtFinish: p.count, connected: p.count,
    loggedIn: p.count, success: true, exitCode: 0,
    players: Array.from({ length: p.count }, (_, i) => ({
      name: `autobot${String(p.startIndex + i).padStart(2, '0')}`,
      loggedIn: true, activeAtFinish: true, worldReady: true })) }));
}
test('shards cover the exact requested seats including a partial process and nonzero offset', () => {
  const plans = shardPlans(settings);
  assert.deepEqual(plans, [{ startIndex: 4, count: 8 }, { startIndex: 12, count: 8 },
    { startIndex: 20, count: 2 }]);
  const total = aggregateShards(settings, plans, reports(plans), 'start');
  assert.equal(total.success, true);
  assert.equal(total.activeAtFinish, 18);
  assert.equal(total.players.length, 18);
});
test('missing reports, failed exits, disconnected seats and duplicate names cannot pass aggregation', () => {
  const plans = shardPlans(settings);
  for (const change of [r => { r[1] = undefined; }, r => { r[0].exitCode = 1; },
    r => { r[0].players[0].activeAtFinish = false; },
    r => { r[0].players[0].worldReady = false; },
    r => { r[0].players[0].deadAtFinish = true; },
    r => { r[0].players[0].name = r[0].players[1].name; }]) {
    const values = reports(plans);
    change(values);
    assert.equal(aggregateShards(settings, plans, values, 'start').success, false);
  }
});
test('the coordinator validates the whole roster against automatic Bingo expectations', () => {
  const { applyMatrixExpectations } = require('../cli');
  const plans = shardPlans(settings);
  const values = reports(plans);
  const matrix = applyMatrixExpectations({ ...settings, coreAutoSession: true, game: 'bingo', action: 'game' });
  const incomplete = aggregateShards(matrix, plans, values, 'start');
  assert.equal(incomplete.success, false);
  assert.ok(incomplete.validation.errors.includes('missing phase END'));
  assert.ok(incomplete.validation.errors.includes('missing mechanism task-progress'));
  const one = values[0].players[0];
  one.phaseTransitions = [{ from: 'WAITING', to: 'PROGRESS' }, { from: 'PROGRESS', to: 'END' }];
  one.mechanismPackets = { 'task-progress': 2 };
  one.mechanismPhases = { 'task-progress': { PROGRESS: 2 } };
  one.actionTypes = { 'move-ground': 3, 'use-item': 1, 'entity-interact': 1 };
  one.actionPhases = Object.fromEntries(Object.keys(one.actionTypes).map(k => [k, { PROGRESS: 1 }]));
  const another = values[1].players[0];
  another.serverEvidence = { item: 1, scoreboard: 2 };
  another.serverEvidencePhases = { item: { PROGRESS: 1 }, scoreboard: { PROGRESS: 1, END: 1 } };
  another.scoreHistory = [{ phase: 'END', objective: 'result', value: 1 }];
  values[1].scorePackets = 2;
  one.virtualMaps = { ids: { 1200000: { items: 1 } } };
  const noPixels = aggregateShards(matrix, plans, values, 'start');
  assert.ok(noPixels.validation.errors.includes('missing leased 128x128 map'));
  assert.ok(noPixels.validation.errors.includes('missing full maps: 1200000'));
  another.virtualMaps = { leased: 1, ids: { 1200000: { full: 1 } } };
  const passed = aggregateShards(matrix, plans, values, 'start');
  assert.equal(passed.success, true);
  assert.deepEqual(passed.validation.expectedPhases, ['WAITING', 'PROGRESS', 'END']);
  const invalid = aggregateShards({ ...matrix, expectedScorePackets: 3 }, plans, values, 'start');
  assert.equal(invalid.success, false);
  assert.deepEqual(invalid.validation.errors, ['expected at least 3 scoreboard packet(s)']);
});
test('workers receive their assigned seats without controller credentials or whole-run expectations', () => {
  const { shardSettings } = require('../shards');
  const credentials = { autobot03: { password: 'other' }, autobot04: { password: 'local' } };
  const authorized = { ...settings, game: 'bingo', mode: 'resident', intervalMs: 300, credentials,
    coreAutoSession: true, allowWorldMutation: true, coreRcon: { password: 'console' },
    expectedPhases: 'PROGRESS', expectedScorePackets: 64, webHmacSecret: 'web', password: 'fallback' };
  const worker = shardSettings(authorized, { startIndex: 4, count: 1 }, '/tmp/report', 8);
  assert.deepEqual(worker.credentials, { autobot04: credentials.autobot04 });
  assert.equal(worker.game, 'bingo');
  assert.equal(worker.allowWorldMutation, true);
  assert.equal(worker.intervalMs, 2400);
  for (const key of ['expectedPhases', 'expectedScorePackets', 'coreRcon', 'webHmacSecret', 'coreAutoSession', 'password'])
    assert.equal(worker[key], undefined);
  assert.throws(() => shardSettings(authorized, { startIndex: 4, count: 2 }, '/tmp/report', 8),
    /Missing Bot credential for autobot05/);
});

test('single and sharded reports merge the same individual observations exactly once', () => {
  const { collectEvidence } = require('../validation');
  const plans = shardPlans(settings);
  const values = reports(plans);
  for (const player of values.flatMap(value => value.players)) {
    player.phaseTransitions = [{ from: 'PROGRESS', to: 'END' }];
    player.reconnectHistory = [{ phase: 'PROGRESS', identityPreserved: true, worldReadyAfter: true }];
    player.scoreHistory = [{ phase: 'END', value: 1 }];
    player.serverEvidence = { item: 2 };
    player.serverEvidencePhases = { item: { PROGRESS: 2 } };
    player.evidence = { items: Array(5).fill(player.name) };
  }
  const single = collectEvidence(values.flatMap(value => value.players));
  const total = aggregateShards(settings, plans, values, 'start');
  for (const [key, field] of Object.entries(single)) assert.deepEqual(total[key], field, key);
  assert.equal(total.evidence.items.length, 64);
  assert.equal(total.scoreHistory.length, 18);
  assert.equal(total.serverEvidencePhases.item.PROGRESS, 36);
});

test('M28 shard shutdown escalates an ignored SIGTERM and cancels pending launches', { timeout: 3000 }, async t => {
  const { runShards } = require('../shards');
  const { EventEmitter } = require('node:events');
  const fs = require('node:fs');
  t.mock.method(require('node:os'), 'tmpdir', () => __dirname);
  const abort = new AbortController();
  const signals = [];
  let forks = 0;
  const fork = () => {
    forks++;
    const child = new EventEmitter();
    child.stderr = new EventEmitter();
    child.send = () => setImmediate(() => abort.abort());
    child.kill = signal => {
      signals.push(signal);
      if (signal === 'SIGKILL') child.emit('exit', null, signal);
    };
    return child;
  };
  const report = await runShards({ ...settings, intervalMs: 10000, shardShutdownTimeoutMs: 10 }, abort.signal, fork);
  t.after(() => fs.rmSync(report.workerReports, { recursive: true }));
  assert.equal(forks, 1);
  assert.deepEqual(signals, ['SIGTERM', 'SIGKILL']);
  assert.equal(report.success, false);
});
