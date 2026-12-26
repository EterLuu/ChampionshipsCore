const test = require('node:test');
const assert = require('node:assert/strict');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const {
  SQUAD_STATES,
  MATCH_STATES,
  SquadLifecycleStateMachine,
  MatchSubStateMachine,
  deriveSquadOperationalState,
} = require('../competition/state-machine');
const { BotRuntimeApiClient, signRequest } = require('../competition/runtime-api');
const { FleetSupervisor } = require('../competition/fleet-supervisor');

test('SquadLifecycleStateMachine enforces valid transitions and rejects illegal shortcuts', () => {
  const fsm = new SquadLifecycleStateMachine('evt1:team1');
  assert.equal(fsm.state, SQUAD_STATES.IDLE);
  assert.throws(() => fsm.transition(SQUAD_STATES.IN_MATCH, 'illegal'), /Illegal squad transition/);
  fsm.transition(SQUAD_STATES.POLLING_ROSTER, 'poll');
  fsm.transition(SQUAD_STATES.PROVISIONING_CREDENTIALS, 'creds');
  fsm.transition(SQUAD_STATES.CONNECTING, 'spawn');
  fsm.transition(SQUAD_STATES.LOBBY_READY, 'all-online');
  fsm.transition(SQUAD_STATES.IN_MATCH, 'game-start');
  fsm.transition(SQUAD_STATES.TRANSFERRING_WORKER, 'remote-bingo');
  fsm.transition(SQUAD_STATES.IN_MATCH, 'worker-ready');
  fsm.transition(SQUAD_STATES.INTERMISSION, 'round-end');
  fsm.transition(SQUAD_STATES.DRAINING, 'event-complete');
  fsm.transition(SQUAD_STATES.STOPPED, 'done');
  assert.equal(fsm.state, SQUAD_STATES.STOPPED);
  assert.equal(fsm.snapshot().transitions.length, 10);
});

test('MatchSubStateMachine transitions deterministically across every tournament phase', () => {
  const m = new MatchSubStateMachine();
  assert.equal(m.state, MATCH_STATES.LOBBY_STANDBY);
  assert.equal(m.sync({ phase: 'VOTING', worldReady: true }), MATCH_STATES.VOTING);
  assert.equal(m.sync({ phase: 'PREPARATION', stage: 'LOADING', worldReady: false }), MATCH_STATES.MATCH_LOADING);
  assert.equal(m.sync({ phase: 'PREPARATION', ruleIntroduction: true, worldReady: true }), MATCH_STATES.RULE_INTRO);
  assert.equal(m.sync({ phase: 'PREPARATION', worldReady: true }), MATCH_STATES.PREPARATION);
  assert.equal(m.sync({ phase: 'COUNTDOWN', worldReady: true }), MATCH_STATES.COUNTDOWN);
  assert.equal(m.sync({ phase: 'PROGRESS', role: 'PLAYER', worldReady: true }), MATCH_STATES.ACTIVE_PLAY);
  assert.equal(m.sync({ phase: 'PROGRESS', role: 'PLAYER', dead: true, worldReady: true }), MATCH_STATES.RESPAWNING);
  assert.equal(m.sync({ phase: 'PROGRESS', role: 'SPECTATOR', dead: false, worldReady: true }), MATCH_STATES.ELIMINATED_SPECTATING);
  assert.equal(m.sync({ phase: 'END', worldReady: true }), MATCH_STATES.ROUND_END);
  assert.equal(m.sync({ phase: 'WAITING', worldReady: true }), MATCH_STATES.LOBBY_STANDBY);
});

test('deriveSquadOperationalState distinguishes READY, IN_MATCH, TRANSFERRING, DEGRADED and DRAINING', () => {
  const mk = (overrides = {}) => ({ active: true, loggedIn: true, worldReady: true, matchState: MATCH_STATES.LOBBY_STANDBY, ...overrides });
  assert.equal(deriveSquadOperationalState(SQUAD_STATES.CONNECTING, [mk(), mk(), mk(), mk()]), SQUAD_STATES.LOBBY_READY);
  assert.equal(deriveSquadOperationalState(SQUAD_STATES.LOBBY_READY, [mk({ matchState: MATCH_STATES.ACTIVE_PLAY }), mk(), mk(), mk()]), SQUAD_STATES.IN_MATCH);
  assert.equal(deriveSquadOperationalState(SQUAD_STATES.IN_MATCH, [mk({ transferring: true, worldReady: false }), mk(), mk(), mk()]), SQUAD_STATES.TRANSFERRING_WORKER);
  assert.equal(deriveSquadOperationalState(SQUAD_STATES.LOBBY_READY, [mk(), mk(), mk(), mk({ active: false })]), SQUAD_STATES.DEGRADED);
  assert.equal(deriveSquadOperationalState(SQUAD_STATES.IN_MATCH, [mk({ active: false }), mk({ active: false })], true), SQUAD_STATES.STOPPED);
});

test('BotRuntimeApiClient signs BOT_RUNNER HMAC headers and pulls manifest/credentials/outbox/heartbeat', async () => {
  const secret = 's'.repeat(40);
  const requests = [];
  const fetchMock = async (url, init) => {
    requests.push({ url, method: init.method, headers: init.headers, body: init.body });
    const reqPath = new URL(url).pathname;
    const expectedSig = signRequest(init.method, reqPath, init.body || '', secret,
      init.headers['x-cc-timestamp'], init.headers['x-cc-request-id']);
    assert.equal(init.headers['x-cc-signature'], expectedSig);
    if (reqPath.endsWith('/manifest')) {
      return { ok: true, json: async () => ({
        generatedAt: '2026-12-24T10:00:00.000Z',
        uuidMode: 'PROFILE_UUID',
        deployments: [{
          deploymentId: '11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222',
          championshipId: '11111111-1111-1111-1111-111111111111',
          championshipTitle: 'Winter Championship',
          lifecycleStatus: 'REGISTRATION_CLOSED',
          desiredState: 'ONLINE',
          rosterConfirmed: true,
          teamId: '22222222-2222-2222-2222-222222222222',
          teamName: '红队',
          skillTier: 'COMPETITIVE',
          strategyPreset: 'BALANCED',
          hasHumanTeams: true,
          members: [{ username: 'autobot00', seat: 0, slot: 0, role: 'CAPTAIN' }],
        }],
      }) };
    }
    if (reqPath.endsWith('/credentials')) {
      const parsed = JSON.parse(init.body);
      assert.equal(parsed.deploymentId, '11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222');
      return { ok: true, json: async () => ({
        deploymentId: parsed.deploymentId,
        outboxSynced: false,
        pendingOutboxIds: ['42'],
        credentials: { autobot00: { password: 'ephemeral-secret-pw', minecraftUuid: 'uuid-0', slot: 0 } },
      }) };
    }
    if (reqPath.endsWith('/outbox-status')) {
      const parsed = JSON.parse(init.body);
      assert.deepEqual(parsed.outboxIds, ['42']);
      return { ok: true, json: async () => ({ allAcknowledged: true, pendingIds: [] }) };
    }
    if (reqPath.endsWith('/deactivate')) {
      const parsed = JSON.parse(init.body);
      assert.equal(parsed.deploymentId, '11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222');
      return { ok: true, json: async () => ({ deploymentId: parsed.deploymentId, disabled: ['autobot00'], desiredState: 'OFFLINE' }) };
    }
    return { ok: true, json: async () => ({ ok: true }) };
  };

  const api = new BotRuntimeApiClient({
    webBaseUrl: 'http://cc-web:3000',
    webHmacSecret: secret,
    allowInsecureWebHttp: true,
  }, fetchMock);

  const depId = '11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222';
  const manifest = await api.fetchManifest();
  assert.equal(manifest.squads.length, 1);
  assert.equal(manifest.squads[0].deploymentId, depId);
  assert.equal(manifest.squads[0].voteAbstain, true);
  const creds = await api.requestCredentials({ deploymentId: depId, usernames: ['autobot00'] });
  assert.equal(creds.credentials.autobot00.password, 'ephemeral-secret-pw');
  const ack = await api.waitForOutboxAck({ pendingOutboxIds: creds.pendingOutboxIds });
  assert.equal(ack.acknowledged, true);
  assert.equal(ack.mode, 'outbox-ack');
  const deact = await api.deactivateCredentials({ deploymentId: depId });
  assert.equal(deact.desiredState, 'OFFLINE');
  await api.sendHeartbeat({ deploymentId: depId });
  assert.deepEqual(requests.map(r => new URL(r.url).pathname),
    ['manifest', 'credentials', 'outbox-status', 'deactivate', 'heartbeat']
      .map(name => '/api/internal/bot-runtime/' + name));
  for (const r of requests) assert.equal(r.headers['x-cc-key-id'], 'cc-bot');
});

test('FleetSupervisor reconciles assigned squads, redacts secrets, answers Unix control socket, and drains cleanly', async () => {
  const sockPath = path.join(os.tmpdir(), `cc-bot-test-${process.pid}-${Date.now()}.sock`);
  const sentMessages = [];
  const heartbeats = [];
  const fakeChildren = [];

  const api = {
    async fetchManifest() {
      return {
        eventId: 'evt-9', eventName: 'Test Cup', lifecycleStatus: 'REGISTRATION_CLOSED',
        hasHumanTeams: true, desiredState: 'ONLINE',
        squads: [{
          eventId: 'evt-9', teamId: 'team-1', teamName: '星火队', rosterConfirmed: true, desiredState: 'ONLINE', voteAbstain: true,
          members: [
            { username: 'autobot00', seat: 0, skillTier: 'COMPETITIVE' },
            { username: 'autobot01', seat: 1, skillTier: 'COMPETITIVE' },
          ],
        }],
      };
    },
    async requestCredentials({ usernames }) {
      const credentials = Object.fromEntries(usernames.map(u => [u, { password: `secret-${u}` }]));
      return { credentials, outboxCursor: '99', outboxAcknowledged: true };
    },
    async waitForOutboxAck() { return { acknowledged: true }; },
    async deactivateCredentials() { return { ok: true }; },
    async sendHeartbeat(payload) { heartbeats.push(payload); return { ok: true }; },
  };

  const forkImpl = () => {
    const child = new EventEmitter();
    child.connected = true;
    child.send = msg => {
      sentMessages.push(msg);
      if (msg.type === 'start') {
        setImmediate(() => child.emit('message', {
          type: 'status',
          status: {
            squadState: SQUAD_STATES.LOBBY_READY,
            eventLoopP99Ms: 1.2,
            chunkPool: { size: 4, hits: 3, misses: 1 },
            bots: msg.config.members.map(m => ({
              username: m.username, seat: m.seat, active: true, loggedIn: true, worldReady: true, matchState: MATCH_STATES.LOBBY_STANDBY,
            })),
          },
        }));
      } else if (msg.type === 'drain') {
        setImmediate(() => { child.connected = false; child.emit('exit', 0); });
      }
    };
    child.kill = () => { child.connected = false; child.emit('exit', 0); };
    fakeChildren.push(child);
    return child;
  };

  const supervisor = new FleetSupervisor({
    controlSocket: sockPath,
    pollIntervalMs: 60000,
    heartbeatIntervalMs: 60000,
  }, { api, forkImpl });

  await supervisor.start();
  await new Promise(r => setImmediate(r));
  await supervisor.publishHeartbeat();

  // Query supervisor over real Unix domain socket.
  const ctlResp = await new Promise((resolve, reject) => {
    const conn = net.createConnection(sockPath);
    let data = '';
    conn.on('connect', () => conn.write(JSON.stringify({ command: 'status' }) + '\n'));
    conn.on('data', chunk => { data += chunk.toString('utf8'); });
    conn.on('end', () => resolve(JSON.parse(data)));
    conn.on('error', reject);
  });

  assert.equal(ctlResp.ok, true);
  assert.equal(ctlResp.status.fleetState, SQUAD_STATES.LOBBY_READY);
  assert.equal(ctlResp.status.squads.length, 1);
  // Secrets must NEVER appear in control status or heartbeats!
  assert.equal(JSON.stringify(ctlResp).includes('secret-autobot'), false);
  assert.equal(JSON.stringify(heartbeats).includes('secret-autobot'), false);
  assert.equal(heartbeats.length, 1);
  assert.ok(heartbeats[0].runnerId);
  assert.equal(heartbeats[0].deployments.length, 1);
  assert.equal(heartbeats[0].deployments[0].state, SQUAD_STATES.LOBBY_READY);
  assert.equal(heartbeats[0].deployments[0].onlineCount, 2);
  assert.equal(heartbeats[0].deployments[0].authenticatedCount, 2);

  await supervisor.stop();
  assert.equal(supervisor.lifecycle.state, SQUAD_STATES.STOPPED);
  assert.ok(sentMessages.some(m => m.type === 'drain'));
});

test('FleetSupervisor retries transient launch failures, finishes remote DRAINING after cold start, and rotates on changedAt', async () => {
  let failCreds = true;
  let changedAt = '2026-12-24T10:00:00.000Z';
  let desiredState = 'ONLINE';
  let credCalls = 0;
  const deactivated = [];

  const api = {
    async fetchManifest() {
      return {
        squads: [{
          deploymentId: 'evt-1:team-1',
          eventId: 'evt-1',
          teamId: 'team-1',
          teamName: '雷霆队',
          desiredState,
          changedAt,
          rosterConfirmed: true,
          voteAbstain: true,
          members: [{ username: 'autobot00', seat: 0, skillTier: 'COMPETITIVE' }],
        }],
      };
    },
    async requestCredentials() {
      credCalls += 1;
      if (failCreds) throw new Error('HTTP 503');
      return {
        credentials: { autobot00: { password: `pw-${credCalls}` } },
        pendingOutboxIds: [],
        outboxAcknowledged: true,
      };
    },
    async waitForOutboxAck() { return { acknowledged: true }; },
    async deactivateCredentials({ deploymentId }) { deactivated.push(deploymentId); return { ok: true }; },
    async sendHeartbeat() { return { ok: true }; },
  };

  const forkImpl = () => {
    const child = new EventEmitter();
    child.connected = true;
    child.send = msg => {
      if (msg.type === 'drain') setImmediate(() => { child.connected = false; child.emit('exit', 0); });
    };
    child.kill = () => { child.connected = false; child.emit('exit', 0); };
    return child;
  };

  const sup = new FleetSupervisor({ pollIntervalMs: 60000, heartbeatIntervalMs: 60000 }, { api, forkImpl });
  await sup.reconcile();
  assert.equal(sup.squads.get('evt-1:team-1').lifecycle.state, SQUAD_STATES.DEGRADED);

  // Expire retry backoff and confirm childless DEGRADED squad recovers automatically!
  failCreds = false;
  sup.squads.get('evt-1:team-1').nextRetryAt = 0;
  await sup.reconcile();
  assert.equal(credCalls, 2);
  assert.ok(sup.squads.get('evt-1:team-1').child);

  // Rapid OFFLINE -> ONLINE between polls updates changedAt and forces fresh credentials!
  changedAt = '2026-12-24T10:00:05.000Z';
  await sup.reconcile();
  assert.equal(credCalls, 3);

  await sup.stop();

  // Cold-started supervisor seeing a remote DRAINING deployment calls deactivate immediately!
  desiredState = 'DRAINING';
  const coldSup = new FleetSupervisor({ pollIntervalMs: 60000, heartbeatIntervalMs: 60000 }, { api, forkImpl });
  await coldSup.reconcile();
  assert.ok(deactivated.includes('evt-1:team-1'));
});
