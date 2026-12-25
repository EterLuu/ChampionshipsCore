const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const { ClientMovement, detachChunkBytes } = require('../movement');
const { WorkerChunkPool } = require('../world/chunk-pool');
const { attachClient } = require('../client');
const { PhaseTracker } = require('../phase');
const { startSquadWorker, destroyClientStreams } = require('../competition/squad-worker');
const { SQUAD_STATES, MATCH_STATES } = require('../competition/state-machine');
const { loadGround } = require('./support/terrain');

function makeChunkPayload(seed) {
  const Chunk = require('@wp2508/prismarine-chunk')('26.3');
  const data = require('minecraft-data')('26.3');
  const chunk = new Chunk({ minY: -64, worldHeight: 384 });
  const blockIds = [
    data.blocksByName.stone.defaultState,
    data.blocksByName.dirt.defaultState,
    data.blocksByName.oak_planks.defaultState,
    data.blocksByName.cobblestone.defaultState,
  ];
  chunk.setBlockStateId(new Vec3(seed & 15, 63, (seed >> 4) & 15), blockIds[seed % blockIds.length]);
  chunk.setBlockStateId(new Vec3((seed + 3) & 15, 62, (seed + 5) & 15), blockIds[(seed + 1) % blockIds.length]);
  return chunk.dump();
}

test('detachChunkBytes copies slices out of oversized parent ArrayBuffers and leaves tight buffers intact', () => {
  const parent = Buffer.alloc(128 * 1024);
  for (let i = 0; i < 64; i++) parent[4096 + i] = (i * 7) & 0xff;
  const slice = parent.subarray(4096, 4096 + 64);
  assert.ok(slice.buffer.byteLength >= 128 * 1024);

  const detached = detachChunkBytes(slice);
  assert.notEqual(detached.buffer, parent.buffer);
  assert.equal(detached.byteLength, 64);
  assert.equal(detached.buffer.byteLength, 64);
  assert.deepEqual(detached, slice);

  const tight = Buffer.allocUnsafeSlow(128);
  assert.equal(detachChunkBytes(tight), tight);

  // Verify ClientMovement map_chunk detaches oversized parent buffers.
  const client = new EventEmitter();
  client.write = () => {};
  const movement = new ClientMovement(client, '26.3', { viewDistance: 4 });
  client.emit('login', { entityId: 1 });
  client.emit('map_chunk', { x: 0, z: 0, chunkData: slice });
  const stored = movement.columns.get('0,0').bytes;
  assert.equal(stored.buffer.byteLength, 64);
});

test('enforceClientChunkCap tightens default cap to (2*(viewDistance+1)+1)^2 and changeWorld purges pool to 32', () => {
  const pool = new WorkerChunkPool('26.3', 256);
  const client = new EventEmitter();
  client.write = () => {};
  const movement = new ClientMovement(client, '26.3', { chunkPool: pool, viewDistance: 4 });
  client.emit('login', { entityId: 1 });
  movement.teleport({ x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, {});

  // Load 140 chunks around origin -> cap at viewDistance=4 is (2*5+1)^2 = 121.
  let idx = 0;
  for (let x = -7; x <= 6; x++) {
    for (let z = -5; z <= 4; z++) {
      const bytes = makeChunkPayload(idx++);
      client.emit('map_chunk', { x, z, chunkData: bytes });
      // Decode first 50 into pool so pool holds > 32 unique entries.
      if (idx <= 50) movement.column(x * 16, z * 16);
    }
  }
  assert.equal(movement.columns.size, 121);
  assert.ok(pool.stats().size > 32);

  // World switch releases columns and purges unreferenced pool entries down to <= 32.
  movement.changeWorld({ name: 'arena_2', dimension: 0 });
  assert.equal(movement.columns.size, 0);
  assert.ok(pool.stats().size <= 32);

  // Full purgeUnreferenced(0) clears all unreferenced entries.
  pool.purgeUnreferenced(0);
  assert.equal(pool.stats().size, 0);

  // Smaller viewDistance=2 -> cap is (2*3+1)^2 = 49.
  const c2 = new EventEmitter();
  c2.write = () => {};
  const m2 = new ClientMovement(c2, '26.3', { viewDistance: 2 });
  c2.emit('login', { entityId: 2 });
  const sample = makeChunkPayload(0);
  for (let x = 0; x < 10; x++) {
    for (let z = 0; z < 10; z++) {
      c2.emit('map_chunk', { x, z, chunkData: sample });
    }
  }
  assert.equal(m2.columns.size, 49);
});

test('teleport terrain survives a full cache when the view moves before the player', () => {
  const client = new EventEmitter();
  const movement = new ClientMovement(client, '26.3', { viewDistance: 2 });
  client.emit('login', { entityId: 1 });
  movement.teleport({ x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, {});
  const chunkData = makeChunkPayload(0);
  for (let x = -3; x <= 3; x++) for (let z = -3; z <= 3; z++)
    client.emit('map_chunk', { x, z, chunkData });
  client.emit('update_view_position', { chunkX: -10, chunkZ: -7 });
  client.emit('map_chunk', { x:-10, z:-7, chunkData });
  assert.equal(movement.columns.size, 49);
  assert.ok(movement.column(-146.7, -104.1414));
  movement.changeWorld({ name: 'lobby', dimension: 0 });
  assert.equal(movement.viewCenter, null);
});

test('competitionMode gates diagnostic probes/histories while preserving tab, projectedMode, scores and resetWorld cleanup', () => {
  const client = new EventEmitter();
  client.state = 'play';
  client.write = () => {};
  const state = { name: 'bot00' };
  const result = { count: 1, loggedIn: 0, teleportConfirmations: 0, authDialogSubmissions: 0, actionPackets: 0, fatalErrors: [] };
  const stop = attachClient(client, { mode: 'competition', action: 'game', password: 'pw' }, 0, result, state);

  client.emit('login', { entityId: 1, worldState: { name: 'lobby', dimension: 0, gamemode: 'adventure' } });
  assert.equal(state.projectedMode, 2);
  client.emit('player_info', { action: { add_player: true }, data: [{ uuid: 'u1', listed: true, player: { name: 'p1' } }] });
  assert.equal(state.tab.has('u1'), true);

  // Diagnostic histories stay empty in competition mode while live state updates.
  client.emit('scoreboard_score', { scoreName: 'pts', itemName: 'red', value: 42 });
  client.emit('scoreboard_objective', { name: 'pts', mode: 0 });
  client.emit('teams', { team: 'red', mode: 'add', players: ['bot00'] });
  client.emit('world_particles', { particle: { type: 'dust' }, x: 1, y: 64, z: 2 });
  client.emit('open_window', { windowId: 9, title: 'chest' });
  client.emit('system_chat', { content: 'hello lobby' });
  assert.equal(state.scores.pts.red, 42);
  assert.equal(state.teamName, 'red');
  assert.equal(state.scoreHistory.length, 0);
  assert.equal(state.teamHistory.length, 0);
  assert.equal(state.evidence.messages.length, 0);
  assert.equal(Object.keys(state.serverEvidencePhases).length, 0);
  assert.equal(state.teleportHistory, undefined);

  // start_configuration triggers resetWorld -> clears window, scores, scoreObjectives, lastDustBorder.
  client.emit('start_configuration');
  assert.equal(state.window, null);
  assert.deepEqual(state.scores, {});
  assert.deepEqual(state.scoreObjectives, {});
  assert.equal(state.lastDustBorder, null);

  // Transition to WAITING clears recentChat.
  client.emit('login', { entityId: 2, worldState: { name: 'game', dimension: 0 } });
  client.emit('custom_payload', {
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({ v: 1, source: 'core', game: 'tntrun', map: 'm', phase: 'PROGRESS', round: 1, role: 'PLAYER', ts: 1 })),
  });
  client.emit('system_chat', { content: 'in-game msg' });
  assert.ok(state.recentChat.includes('in-game msg'));
  client.emit('custom_payload', {
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({ v: 1, source: 'core', game: 'event', map: 'lobby', phase: 'WAITING', round: 1, role: 'PLAYER', ts: 2 })),
  });
  assert.deepEqual(state.recentChat, []);
  stop();
});

test('PhaseTracker ring-caps histories to <= 32 and clears timerSamples on WAITING transition', () => {
  const tracker = new PhaseTracker();
  for (let i = 1; i <= 50; i++) {
    tracker.observe('custom_payload', {
      channel: 'cc:test_telemetry',
      data: Buffer.from(JSON.stringify({
        v: 1, source: 'core', game: 'tntrun', map: 'm',
        phase: i % 2 === 0 ? 'PROGRESS' : 'COUNTDOWN',
        stage: i % 2 === 0 ? 'PROGRESS' : 'COUNTDOWN',
        round: i, role: 'PLAYER', timerRemaining: 10, serverTick: i * 20, ts: i * 1000,
      })),
    });
  }
  assert.equal(tracker.history.length, 32);
  assert.equal(tracker.stageHistory.length, 32);
  assert.equal(tracker.roundHistory.length, 32);
  assert.ok(tracker.timerSamples.length > 0);

  tracker.observe('custom_payload', {
    channel: 'cc:test_telemetry',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'event', map: 'lobby',
      phase: 'WAITING', stage: 'WAITING', round: 1, role: 'PLAYER', ts: 99000,
    })),
  });
  assert.deepEqual(tracker.timerSamples, []);
});

test('squad-worker lowers default maxCachedChunks to 256, purges on lobby return with throttled gc, and destroys streams', async () => {
  const fakeClients = [];
  const fakeProtocol = {
    createClient() {
      const c = new EventEmitter();
      c.state = 'play';
      c.write = () => {};
      c.end = () => { c.emit('end', 'closed'); };
      c.splitter = { buffer: Buffer.alloc(65536), unpiped: false, destroyed: false, unpipe() { this.unpiped = true; }, destroy() { this.destroyed = true; } };
      c.framer = { unpiped: false, destroyed: false, unpipe() { this.unpiped = true; }, destroy() { this.destroyed = true; } };
      c.socket = { destroyed: false, unpipe() {}, destroy() { this.destroyed = true; } };
      fakeClients.push(c);
      return c;
    },
  };

  let gcCalls = 0;
  const origGc = global.gc;
  global.gc = () => { gcCalls += 1; };
  try {
    const worker = startSquadWorker({
      eventId: 'e1',
      teamId: 't1',
      teamName: 'Red',
      intervalMs: 1,
      members: [{ username: 'bot00', seat: 0, skillTier: 'COMPETITIVE' }],
      credentials: { bot00: { password: 'pw' } },
    }, () => {}, fakeProtocol);

    assert.equal(worker.chunkPool.maxEntries, 256);

    // Put an unreferenced chunk into the pool.
    const entry = worker.chunkPool.acquire(makeChunkPayload(1), { minY: -64, worldHeight: 384 });
    worker.chunkPool.release(entry.key);
    assert.equal(worker.chunkPool.stats().size, 1);

    // Drive squad state CONNECTING -> LOBBY_READY -> IN_MATCH -> LOBBY_READY.
    const bs = worker.botStates[0];
    bs.active = true; bs.loggedIn = true; bs.worldReady = true; bs.matchState = MATCH_STATES.LOBBY_STANDBY;
    worker.syncAndReport('lobby');
    assert.equal(worker.lifecycle.state, SQUAD_STATES.LOBBY_READY);

    bs.matchState = MATCH_STATES.ACTIVE_PLAY;
    worker.syncAndReport('match');
    assert.equal(worker.lifecycle.state, SQUAD_STATES.IN_MATCH);

    bs.matchState = MATCH_STATES.LOBBY_STANDBY;
    worker.syncAndReport('return');
    assert.equal(worker.lifecycle.state, SQUAD_STATES.LOBBY_READY);
    assert.equal(worker.chunkPool.stats().size, 0, 'unreferenced chunks purged on return to LOBBY_READY');
    assert.equal(gcCalls, 1, 'gc triggered on lobby return');

    // Second immediate return within 30s must NOT trigger gc again (throttled).
    bs.matchState = MATCH_STATES.ACTIVE_PLAY;
    worker.syncAndReport('match2');
    bs.matchState = MATCH_STATES.LOBBY_STANDBY;
    worker.syncAndReport('return2');
    assert.equal(gcCalls, 1, 'gc throttled within 30s cooldown');

    // destroyClientStreams empties splitter.buffer and destroys transform streams.
    const mockClient = {
      splitter: { buffer: Buffer.alloc(1024), unpipe() { this.unpiped = true; }, destroy() { this.destroyed = true; } },
      decompressor: { unpipe() { this.unpiped = true; }, destroy() { this.destroyed = true; } },
      socket: { destroyed: false, unpipe() { this.unpiped = true; }, destroy() { this.destroyed = true; } },
    };
    destroyClientStreams(mockClient);
    assert.equal(mockClient.splitter.buffer.length, 0);
    assert.equal(mockClient.splitter.destroyed, true);
    assert.equal(mockClient.decompressor.destroyed, true);
    assert.equal(mockClient.socket.destroyed, true);

    await worker.drain(true);
  } finally {
    global.gc = origGc;
  }
});
