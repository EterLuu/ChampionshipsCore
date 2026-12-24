const test = require('node:test');
const assert = require('node:assert/strict');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const { telemetryFrame, FINALE_GAMES } = require('../packets');
const { SQUAD_STATES, MATCH_STATES, SquadLifecycleStateMachine } = require('../competition/state-machine');
const { FleetSupervisor } = require('../competition/fleet-supervisor');

function makeFixture(squadDefs) {
  const deactivated = [];
  const heartbeats = [];
  const spawnCalls = [];
  let manifestSquads = squadDefs.map(s => ({ ...s }));

  const api = {
    async fetchManifest() {
      return {
        eventId: 'evt-finale',
        eventName: 'Championship Finals',
        lifecycleStatus: 'IN_PROGRESS',
        hasHumanTeams: false,
        desiredState: 'ONLINE',
        squads: manifestSquads.map(s => ({ ...s })),
      };
    },
    async requestCredentials({ usernames }) {
      return {
        credentials: Object.fromEntries(usernames.map(u => [u, { password: `pw-${u}` }])),
        pendingOutboxIds: [],
        outboxAcknowledged: true,
      };
    },
    async waitForOutboxAck() { return { acknowledged: true }; },
    async deactivateCredentials({ deploymentId }) { deactivated.push(deploymentId); return { ok: true }; },
    async sendHeartbeat(payload) { heartbeats.push(payload); return { ok: true }; },
  };

  const childrenByKey = new Map();
  const forkImpl = (modulePath, args, opts) => {
    const child = new EventEmitter();
    child.connected = true;
    child.sent = [];
    child.send = msg => {
      child.sent.push(msg);
      if (msg.type === 'start') {
        childrenByKey.set(msg.config.deploymentId, child);
      } else if (msg.type === 'drain') {
        setImmediate(() => {
          child.connected = false;
          child.emit('exit', 0);
        });
      }
    };
    child.kill = () => {
      child.connected = false;
      child.emit('exit', 0);
    };
    spawnCalls.push({ modulePath, args, opts, child });
    return child;
  };

  return {
    api,
    forkImpl,
    deactivated,
    heartbeats,
    spawnCalls,
    childrenByKey,
    setManifestSquads(next) { manifestSquads = next; },
  };
}

function reportStatus(child, squadState, bots) {
  child.emit('message', {
    type: 'status',
    status: {
      squadState,
      eventLoopP99Ms: 2.5,
      chunkPool: { size: 4, hits: 10, misses: 2 },
      bots,
    },
  });
}

test('telemetryFrame parses optional finale and participant booleans and FINALE_GAMES lists all 3 finales', () => {
  assert.deepEqual([...FINALE_GAMES].sort(), ['dodgebolt', 'dragoneggcarnival', 'sulfursoccer']);
  const good = telemetryFrame({
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'dodgebolt', map: 'arena', phase: 'PROGRESS',
      round: 1, role: 'SPECTATOR', ts: 500, finale: true, participant: false,
    })),
  });
  assert.equal(good.finale, true);
  assert.equal(good.participant, false);

  const bad = telemetryFrame({
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'dodgebolt', map: 'arena', phase: 'PROGRESS',
      round: 1, role: 'SPECTATOR', ts: 500, finale: 'yes',
    })),
  });
  assert.equal(bad, null);

  const fsm = new SquadLifecycleStateMachine('evt:team', SQUAD_STATES.LOBBY_READY);
  assert.equal(fsm.transition(SQUAD_STATES.HIBERNATED, 'finale'), true);
  assert.equal(fsm.state, SQUAD_STATES.HIBERNATED);
  assert.equal(fsm.transition(SQUAD_STATES.DRAINING, 'offline'), true);
});

test('FleetSupervisor spawns workers with memory/GC governance flags and hibernates explicit finale non-participants without deactivating credentials', async () => {
  const fx = makeFixture([
    {
      deploymentId: 'evt:teamA', eventId: 'evt', teamId: 'teamA', teamName: 'Alpha',
      desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot00', seat: 0, skillTier: 'COMPETITIVE' }],
    },
    {
      deploymentId: 'evt:teamB', eventId: 'evt', teamId: 'teamB', teamName: 'Beta',
      desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot04', seat: 0, skillTier: 'COMPETITIVE' }],
    },
  ]);

  const sup = new FleetSupervisor({
    pollIntervalMs: 60000,
    heartbeatIntervalMs: 60000,
    finaleHibernateHoldMs: 3000,
  }, { api: fx.api, forkImpl: fx.forkImpl });

  await sup.reconcile();
  assert.equal(fx.spawnCalls.length, 2);

  // Verify worker memory & GC governance flags.
  const opts = fx.spawnCalls[0].opts;
  assert.equal(opts.env.MALLOC_ARENA_MAX, '2');
  assert.equal(opts.env.UV_THREADPOOL_SIZE, '2');
  assert.deepEqual(opts.execArgv, [
    '--max-old-space-size=160',
    '--max-semi-space-size=8',
    '--expose-gc',
  ]);

  const childA = fx.childrenByKey.get('evt:teamA');
  const childB = fx.childrenByKey.get('evt:teamB');

  // Team A enters Dodgebolt as participant; Team B receives finale=true, participant=false.
  reportStatus(childA, SQUAD_STATES.IN_MATCH, [{
    username: 'bot00', seat: 0, active: true, loggedIn: true, worldReady: true,
    game: 'dodgebolt', phase: 'PROGRESS', stage: 'PROGRESS', role: 'PLAYER',
    finale: true, participant: true, matchState: MATCH_STATES.ACTIVE_PLAY,
  }]);
  reportStatus(childB, SQUAD_STATES.LOBBY_READY, [{
    username: 'bot04', seat: 0, active: true, loggedIn: true, worldReady: true,
    game: 'event', phase: 'WAITING', stage: 'WAITING', role: 'SPECTATOR',
    finale: true, participant: false, matchState: MATCH_STATES.LOBBY_STANDBY,
  }]);

  await new Promise(r => setTimeout(r, 20));

  const entryA = sup.squads.get('evt:teamA');
  const entryB = sup.squads.get('evt:teamB');
  assert.equal(entryA.hibernated, false);
  assert.equal(entryA.lifecycle.state, SQUAD_STATES.IN_MATCH);
  assert.equal(entryB.hibernated, true);
  assert.equal(entryB.lifecycle.state, SQUAD_STATES.HIBERNATED);
  assert.equal(entryB.child, null, 'hibernated worker child exited cleanly');
  assert.deepEqual(fx.deactivated, [], 'hibernation must NOT call deactivateCredentials');

  // Heartbeat reports HIBERNATED with 0 online for Team B.
  await sup.publishHeartbeat();
  const hbB = fx.heartbeats.at(-1).deployments.find(d => d.deploymentId === 'evt:teamB');
  assert.equal(hbB.state, SQUAD_STATES.HIBERNATED);
  assert.equal(hbB.onlineCount, 0);

  // Reconcile must NOT respawn hibernated Team B while still ONLINE in manifest.
  await sup.reconcile();
  assert.equal(fx.spawnCalls.length, 2);
  assert.equal(sup.squads.get('evt:teamB').hibernated, true);

  // Remote DRAINING/OFFLINE on hibernated Team B calls deactivateCredentials and removes it cleanly.
  fx.setManifestSquads([
    {
      deploymentId: 'evt:teamA', eventId: 'evt', teamId: 'teamA', teamName: 'Alpha',
      desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot00', seat: 0, skillTier: 'COMPETITIVE' }],
    },
    {
      deploymentId: 'evt:teamB', eventId: 'evt', teamId: 'teamB', teamName: 'Beta',
      desiredState: 'OFFLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot04', seat: 0, skillTier: 'COMPETITIVE' }],
    },
  ]);
  await sup.reconcile();
  assert.equal(sup.squads.has('evt:teamB'), false);
  assert.deepEqual(fx.deactivated, ['evt:teamB']);

  await sup.stop();
});

test('FleetSupervisor hibernates non-participating siblings after >=3000ms of sibling finale and auto-wakes on voting/non-finale game', async () => {
  const fx = makeFixture([
    {
      deploymentId: 'evt:fin1', eventId: 'evt', teamId: 'fin1', teamName: 'Fin1',
      desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot00', seat: 0, skillTier: 'COMPETITIVE' }],
    },
    {
      deploymentId: 'evt:idle1', eventId: 'evt', teamId: 'idle1', teamName: 'Idle1',
      desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
      members: [{ username: 'bot08', seat: 0, skillTier: 'COMPETITIVE' }],
    },
  ]);

  const sup = new FleetSupervisor({
    pollIntervalMs: 60000,
    heartbeatIntervalMs: 60000,
    finaleHibernateHoldMs: 3000,
  }, { api: fx.api, forkImpl: fx.forkImpl });

  await sup.reconcile();
  const childFin = fx.childrenByKey.get('evt:fin1');
  const childIdle = fx.childrenByKey.get('evt:idle1');

  // Set status directly without implicit explicit-finale flags (tests sibling heuristic).
  sup.squads.get('evt:fin1').status = {
    squadState: SQUAD_STATES.IN_MATCH,
    bots: [{
      username: 'bot00', seat: 0, active: true, loggedIn: true, worldReady: true,
      game: 'sulfursoccer', phase: 'PROGRESS', stage: 'PROGRESS', role: 'PLAYER',
      matchState: MATCH_STATES.ACTIVE_PLAY,
    }],
  };
  sup.squads.get('evt:idle1').status = {
    squadState: SQUAD_STATES.LOBBY_READY,
    bots: [{
      username: 'bot08', seat: 0, active: true, loggedIn: true, worldReady: true,
      game: 'event', phase: 'WAITING', stage: 'SCHEDULE_COUNTDOWN', role: 'SPECTATOR',
      matchState: MATCH_STATES.LOBBY_STANDBY,
    }],
  };

  // At t=10000: starts hold timer; does NOT hibernate yet.
  const r1 = await sup.evaluateFinaleHibernation(10000);
  assert.deepEqual(r1.hibernated, []);
  assert.equal(sup.squads.get('evt:idle1').hibernated, false);

  // At t=12500 (< 3000ms): still does NOT hibernate.
  const r2 = await sup.evaluateFinaleHibernation(12500);
  assert.deepEqual(r2.hibernated, []);
  assert.equal(sup.squads.get('evt:idle1').hibernated, false);

  // At t=13000 (>= 3000ms): hibernates idle1 while keeping fin1 active!
  const r3 = await sup.evaluateFinaleHibernation(13000);
  assert.deepEqual(r3.hibernated, ['evt:idle1']);
  assert.equal(sup.squads.get('evt:idle1').hibernated, true);
  assert.equal(sup.squads.get('evt:fin1').hibernated, false);
  assert.ok(childIdle.sent.some(m => m.type === 'drain'));
  assert.deepEqual(fx.deactivated, []);

  // When fin1 enters VOTING (non-finale activity), idle1 wakes automatically!
  sup.squads.get('evt:fin1').status = {
    squadState: SQUAD_STATES.LOBBY_READY,
    bots: [{
      username: 'bot00', seat: 0, active: true, loggedIn: true, worldReady: true,
      game: 'event', phase: 'VOTING', stage: 'VOTING', role: 'PLAYER',
      matchState: MATCH_STATES.VOTING,
    }],
  };
  const r4 = await sup.evaluateFinaleHibernation(15000);
  assert.deepEqual(r4.woken, ['evt:idle1']);
  assert.equal(sup.squads.get('evt:idle1').hibernated, false);
  assert.ok(sup.squads.get('evt:idle1').child, 'woken squad spawned a fresh child worker');
  assert.ok(childFin.connected);

  await sup.stop();
});

test('FleetSupervisor Unix control socket handles hibernate and wake commands', async () => {
  const sockPath = path.join(os.tmpdir(), `cc-bot-hib-${process.pid}-${Date.now()}.sock`);
  const fx = makeFixture([{
    deploymentId: 'evt:team1', eventId: 'evt', teamId: 'team1', teamName: 'Team1',
    desiredState: 'ONLINE', rosterConfirmed: true, voteAbstain: false,
    members: [{ username: 'bot00', seat: 0, skillTier: 'COMPETITIVE' }],
  }]);
  const sup = new FleetSupervisor({
    controlSocket: sockPath,
    pollIntervalMs: 60000,
    heartbeatIntervalMs: 60000,
  }, { api: fx.api, forkImpl: fx.forkImpl });

  const sendCtl = payload => new Promise((resolve, reject) => {
    const conn = net.createConnection(sockPath);
    let data = '';
    conn.on('connect', () => conn.write(JSON.stringify(payload) + '\n'));
    conn.on('data', chunk => { data += chunk.toString('utf8'); });
    conn.on('end', () => resolve(JSON.parse(data)));
    conn.on('error', reject);
  });

  await sup.start();
  const hibRes = await sendCtl({ command: 'hibernate', squad: 'evt:team1' });
  assert.equal(hibRes.ok, true);
  assert.deepEqual(hibRes.hibernated, ['evt:team1']);
  assert.equal(hibRes.status.squads[0].state, SQUAD_STATES.HIBERNATED);

  const wakeRes = await sendCtl({ command: 'wake', squad: 'evt:team1' });
  assert.equal(wakeRes.ok, true);
  assert.deepEqual(wakeRes.woken, ['evt:team1']);
  assert.equal(wakeRes.status.squads[0].hibernated, false);

  await sup.stop();
});
