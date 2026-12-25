const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter, once } = require('node:events');
const { fork } = require('node:child_process');
const { setImmediate: turn, setTimeout: delay } = require('node:timers/promises');
const { FleetSupervisor } = require('../competition/fleet-supervisor');
const { BotRuntimeApiClient } = require('../competition/runtime-api');
const { startSquadWorker } = require('../competition/squad-worker');

const bundle = { credentials: {}, outboxAcknowledged: true };
function fleet(count = 1, config = {}) {
  const rows = Array.from({ length: count }, (_, i) => ({
    deploymentId: 's' + i, teamId: String(i), desiredState: 'ONLINE', rosterConfirmed: true,
    members: [{ username: 'bot' + i }],
  }));
  const reports = [], children = [], revoked = [];
  const api = {
    fetchManifest: async () => ({ squads: rows.map(s => ({ ...s })) }),
    requestCredentials: async () => bundle,
    deactivateCredentials: async ({ deploymentId }) => { revoked.push(deploymentId); return { ok: true }; },
    sendHeartbeat: async data => reports.push(data),
  };
  const forkImpl = () => {
    const child = new EventEmitter();
    children.push(child);
    child.connected = true;
    child.send = msg => {
      if (msg.type === 'start') child.config = msg.config;
      if (msg.type === 'drain') {
        child.drain = msg;
        child.emit('exit', 0);
      }
    };
    child.kill = signal => { child.killed = signal; };
    return child;
  };
  const sup = new FleetSupervisor({ shutdownTimeoutMs: 1000, ...config }, { api, forkImpl });
  return { sup, api, children, reports, rows, revoked };
}

function runtime(fetchImpl) {
  return new BotRuntimeApiClient({
    webBaseUrl: 'https://runner.invalid', webKeyId: 'fixture', webHmacSecret: 'x'.repeat(32),
  }, fetchImpl);
}

test('H01 shutdown retries unresolved revocations and publishes the final zero-seat STOPPED report', async () => {
  const { sup, api, reports } = fleet();
  let calls = 0;
  api.deactivateCredentials = async () => {
    if (++calls === 1) throw new Error('temporarily unavailable');
    if (calls === 2) return { status: 409, ok: true, skipped: true };
    return { disabled: true };
  };
  await sup.reconcile();
  await Promise.all([sup.stop(), sup.stop()]);
  assert.equal(calls, 3);
  assert.equal(sup.pendingDeactivations.size, 0);
  const [report] = reports.at(-1).deployments;
  assert.equal(report.state, 'STOPPED');
  assert.equal(report.onlineCount + report.authenticatedCount, 0);
});

test('H01 unverified conflicts fail shutdown within the deadline even when the API hangs', async () => {
  let body = { desiredState: 'ONLINE' };
  const api = runtime(async () => ({ ok: false, status: 409, json: async () => body }));
  const request = { deploymentId: 's0', usernames: ['a', 'b'] };
  await assert.rejects(api.deactivateCredentials(request), /409/);
  body = { disabled: ['a'] };
  await assert.rejects(api.deactivateCredentials(request), /409/);
  body = { disabled: ['b', 'a'] };
  assert.equal((await api.deactivateCredentials(request)).ok, true);
  const { sup } = fleet(1, { shutdownTimeoutMs: 25 });
  sup.api.deactivateCredentials = () => new Promise(() => {});
  await sup.reconcile();
  await assert.rejects(sup.stop(), /unresolved credential/);
  assert.ok(sup.pendingDeactivations.has('s0'));
});

for (const action of ['drainSquad', 'hibernateSquad']) {
  for (const stage of ['requestCredentials', 'waitForOutboxAck']) {
    test(`H02/H03 ${action} invalidates a launch during ${stage} and revokes before reuse`, async () => {
      const { sup, api, children, revoked } = fleet();
      const gate = Promise.withResolvers();
      const entered = Promise.withResolvers();
      api.requestCredentials = async () => ({ ...bundle, outboxAcknowledged: false, maxOutboxId: 42 });
      api[stage] = () => { entered.resolve(); return gate.promise; };
      const start = sup.reconcile();
      await entered.promise;
      const cancellation = sup[action]('s0');
      gate.resolve(stage === 'requestCredentials' ? bundle : { acknowledged: true });
      await Promise.all([start, cancellation]);
      assert.equal(children.length, 0);
      assert.deepEqual(revoked, ['s0']);
      assert.equal(sup.squads.has('s0'), action === 'hibernateSquad');
      await sup.stop();
    });
  }
}

test('H17 missing confirmation blocks initial admission and a withdrawn roster cancels a retry', async () => {
  const { sup, api, rows, children, revoked } = fleet();
  delete rows[0].rosterConfirmed;
  await sup.reconcile();
  assert.equal(sup.squads.size, 0);
  rows[0].rosterConfirmed = true;
  const gate = Promise.withResolvers();
  api.requestCredentials = () => gate.promise;
  const launch = sup.reconcile();
  await turn();
  rows[0].rosterConfirmed = false;
  const withdrawal = sup.reconcile();
  await turn();
  gate.resolve(bundle);
  await Promise.all([launch, withdrawal]);
  assert.equal(children.length, 0);
  assert.deepEqual(revoked, ['s0']);
  assert.equal(sup.lifecycle.state, 'IDLE');
  await sup.stop();
});

test('H04 mixed finale seats override stale flags and partial non-participation needs a continuous hold', async () => {
  const { sup, rows } = fleet();
  rows[0].members.push({ username: 'second' });
  await sup.reconcile();
  const entry = sup.squads.get('s0');
  const seat = participant => ({ active: true, loggedIn: true, finale: true, participant, role: 'SPECTATOR' });
  entry.status = { bots: [seat(false), seat(true)] };
  await sup.evaluateFinaleHibernation(100);
  await sup.evaluateFinaleHibernation(5000);
  assert.ok(entry.child);
  entry.status.bots[1].active = false;
  await sup.evaluateFinaleHibernation(5100);
  assert.ok(entry.child);
  await sup.evaluateFinaleHibernation(8200);
  assert.equal(entry.hibernated, true);
  await sup.stop();
});

test('H05 wake reserves the fifth deployment across concurrent polling and repeated wake', async () => {
  const { sup, api, children } = fleet(5);
  await sup.reconcile();
  await sup.handleControlCommand('hibernate');
  const gate = Promise.withResolvers();
  api.requestCredentials = () => gate.promise;
  const waking = sup.wakeHibernatedSquads();
  await turn();
  assert.equal(sup.squads.size, 5);
  assert.deepEqual(await sup.wakeHibernatedSquads(), []);
  const poll = sup.reconcile();
  await turn();
  gate.resolve(bundle);
  await Promise.all([waking, poll]);
  assert.equal(children.length, 10);
  assert.equal(new Set(children.slice(5).map(c => c.config.deploymentId)).size, 5);
  await sup.stop();
  assert.deepEqual(children.slice(5).map(c => c.drain.staggerMs), [0, 80, 160, 240, 320]);
});

test('H06 worker errors without exit and missing startup reports clear the child exactly once', async () => {
  const { sup, children, reports } = fleet(2, { workerStartupTimeoutMs: 10 });
  await sup.reconcile();
  const [first, silent] = children;
  first.emit('message', { type: 'status', status: { squadState: 'LOBBY_READY',
    bots: [{ active: true, loggedIn: true }] } });
  first.emit('error', new Error('fork failed'));
  first.emit('exit', 1);
  await delay(25);
  for (const entry of sup.squads.values()) {
    assert.equal(entry.child, null);
    assert.equal(entry.restarts, 1);
    assert.ok(entry.restartTimer);
  }
  assert.equal(first.killed, 'SIGKILL');
  assert.equal(silent.killed, 'SIGKILL');
  await sup.publishHeartbeat();
  assert.equal(reports.at(-1).deployments[0].onlineCount, 0);
  assert.equal(reports.at(-1).deployments[0].authenticatedCount, 0);
  await sup.stop();
});

test('H07 unsynced empty outbox waits for maxOutboxId, and missing cursors fail closed', async () => {
  let polls = 0;
  const api = runtime(async (url, init) => {
    if (url.endsWith('/credentials')) return { ok: true, json: async () => ({
      pendingOutboxIds: [], maxOutboxId: 42, outboxSynced: false, credentials: {},
    }) };
    assert.deepEqual(JSON.parse(init.body), { outboxIds: ['42'] });
    return { ok: true, json: async () => ({ allAcknowledged: ++polls > 1 }) };
  });
  const result = await api.requestCredentials({ deploymentId: 's0', usernames: [] });
  assert.equal(result.outboxAcknowledged, false);
  assert.ok((await api.waitForOutboxAck({ ...result, pollMs: 1 })).acknowledged);
  assert.equal(polls, 2);
  await assert.rejects(api.waitForOutboxAck({ pendingOutboxIds: [] }), /cursor/);
});

test('H12 a real competition worker exits on loss of its parent IPC channel', { timeout: 10000 }, async t => {
  const child = fork(require.resolve('../competition/squad-worker'), [], {
    execArgv: [], stdio: ['ignore', 'ignore', 'ignore', 'ipc'],
  });
  t.after(() => { if (child.exitCode == null) child.kill('SIGKILL'); });
  const exit = once(child, 'exit');
  child.send({ type: 'start', config: { members: [], teamId: 'local' } });
  const [msg] = await once(child, 'message');
  assert.equal(msg.type, 'status');
  child.disconnect();
  assert.deepEqual(await exit, [0, null]);
});

test('M39 draining cancels all scheduled seats before the first stagger delay', async () => {
  const worker = startSquadWorker({ members: [{ username: 'a' }, { username: 'b' }] },
    () => {}, { createClient() { assert.fail('late connection'); } });
  const drain = worker.drain(false, 15);
  assert.ok(worker.botStates.every(b => b.stopRequested && !b.connectTimer));
  await drain;
});

test('manual drain fences a slow manifest and reconcile reports API errors', async () => {
  const { sup, api, rows, children } = fleet();
  const gate = Promise.withResolvers();
  api.fetchManifest = () => gate.promise;
  const poll = sup.reconcile();
  await sup.handleControlCommand('drain');
  gate.resolve({ squads: rows });
  await poll;
  assert.equal(children.length, 0);
  api.fetchManifest = async () => { throw new Error('unavailable'); };
  const response = await sup.handleControlCommand('reconcile');
  assert.equal(response.ok, false);
  assert.equal(response.lastError, 'unavailable');
  await sup.stop();
});

test('H01 SIGTERM returns non-zero for a persistent 409 from the local runtime fixture', { timeout: 10000 }, async t => {
  const http = require('node:http');
  const path = require('node:path');
  const server = http.createServer();
  let attempts = 0;
  const first = Promise.withResolvers();
  server.on('request', (req, res) => {
    req.resume();
    res.setHeader('content-type', 'application/json');
    if (req.url.endsWith('/manifest')) {
      res.end(JSON.stringify({ deployments: [{ deploymentId: 's0', desiredState: 'DRAINING' }] }));
    } else if (req.url.endsWith('/deactivate')) {
      attempts++;
      res.statusCode = 409;
      res.end(JSON.stringify({ credentialsActive: true }));
      first.resolve();
    } else res.end('{}');
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const socket = path.join(__dirname, `shutdown-${process.pid}.sock`);
  const child = fork(require.resolve('../competition/fleet-supervisor'), [], {
    env: {
      CC_BOT_WEB_BASE_URL: `http://127.0.0.1:${server.address().port}`,
      CC_BOT_WEB_KEY_ID: 'fixture', CC_BOT_WEB_HMAC_SECRET: 't'.repeat(32),
      CC_BOT_WEB_ALLOW_INSECURE_HTTP: 'true', CC_BOT_CONTROL_SOCK: socket,
      CC_BOT_SHUTDOWN_TIMEOUT_MS: '300',
    },
    execArgv: [], stdio: ['ignore', 'ignore', 'ignore', 'ipc'],
  });
  t.after(() => {
    if (child.exitCode == null) child.kill('SIGKILL');
    server.closeAllConnections();
    server.close();
    require('node:fs').rmSync(socket, { force: true });
  });
  const exit = once(child, 'exit');
  await first.promise;
  child.kill('SIGTERM');
  assert.deepEqual(await exit, [1, null]);
  assert.ok(attempts >= 2);
});

test('H02 a child returned after cancellation is killed without receiving credentials', async () => {
  const { sup, revoked } = fleet();
  const handle = Promise.withResolvers();
  const fork = sup.forkImpl;
  sup.forkImpl = () => handle.promise;
  const poll = sup.reconcile();
  await turn();
  const drain = sup.drainSquad('s0');
  const child = fork();
  handle.resolve(child);
  await Promise.all([poll, drain]);
  assert.equal(child.config, undefined);
  assert.equal(child.killed, 'SIGKILL');
  assert.deepEqual(revoked, ['s0']);
  await sup.stop();
});

test('M05 a second supervisor cannot unlink a live socket or overwrite a live PID file', async t => {
  const path = require('node:path');
  const fs = require('node:fs');
  const controlSocket = path.join(__dirname, `live-${process.pid}.sock`);
  const pidFile = controlSocket + '.pid';
  const { sup } = fleet(0, { controlSocket, pidFile });
  await sup.start();
  t.after(() => sup.stop());
  const inode = fs.statSync(controlSocket).ino;
  await assert.rejects(fleet(0, { controlSocket, pidFile }).sup.start(), /PID/);
  await assert.rejects(fleet(0, { controlSocket }).sup.start(), /live/);
  assert.equal(fs.statSync(controlSocket).ino, inode);
  assert.equal(Number(fs.readFileSync(pidFile)), process.pid);
});

test('M36 a vote-only configuration change rotates a worker and rejects late IPC', async () => {
  const { sup, rows, children } = fleet();
  await sup.reconcile();
  rows[0].voteAbstain = true;
  await sup.reconcile();
  assert.equal(children.length, 2);
  assert.equal(children[1].config.voteAbstain, true);
  children[0].emit('message', { type: 'status', status: { squadState: 'IN_MATCH', bots: [] } });
  assert.equal(sup.squads.get('s0').status, null);
  rows.length = 0;
  await sup.reconcile();
  assert.equal(sup.lifecycle.state, 'IDLE');
  await sup.stop();
});
