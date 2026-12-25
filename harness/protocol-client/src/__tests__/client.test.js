const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { attachClient, successfulRun } = require('../client');

const { loadGround } = require('./support/terrain');

function fixture(action = 'idle', overrides = {}, index = 0) {
  const client = new EventEmitter();
  client.state = 'play';
  const writes = [];
  client.write = (name, data) => writes.push({ name, data });
  const callbacks = new Set();
  const delayed = new Set();
  const timers = {
    setInterval(callback) { callbacks.add(callback); return callback; },
    clearInterval(callback) { callbacks.delete(callback); },
    setTimeout(callback) { delayed.add(callback); return callback; },
    clearTimeout(callback) { delayed.delete(callback); },
  };
  const state = { active: false, loggedIn: false, stopRequested: false };
  const result = { count: 1, loggedIn: 0, teleportConfirmations: 0,
    authDialogSubmissions: 0, actionPackets: 0, fatalErrors: [] };
  attachClient(client, { action, password: 'ephemeral', ...overrides }, index, result, state, timers);
  const position = (overrides, withTerrain = true) => {
    const packet = { teleportId: 7, x: 10, y: 64, z: -5, yaw: 90, pitch: 0, flags: {}, ...overrides };
    if (withTerrain) loadGround(client, packet.x, packet.z);
    client.emit('position', packet);
  };
  const settle = () => {
    const callback = delayed.values().next().value;
    if (callback) { delayed.delete(callback); callback(); }
  };
  return { client, writes, callbacks, delayed, state, result, position, settle };
}

test('server teleports are confirmed without echoing a movement packet', () => {
  const f = fixture();
  f.client.emit('login');
  assert.deepEqual(f.writes.shift(), { name: 'custom_payload',
    data: { channel: 'minecraft:register', data: Buffer.from('cc:test_telemetry') } });
  f.position();
  f.position({ teleportId: 8, x: 2, y: 1, z: 4, yaw: 5, pitch: -3,
    flags: { x: true, y: true, z: true, yaw: true, pitch: true } });
  assert.deepEqual(f.writes.map(write => write.name), [
    'teleport_confirm', 'tick_end', 'player_loaded', 'teleport_confirm', 'tick_end',
  ]);
  assert.equal(f.writes[3].data.teleportId, 8);
  assert.equal(f.writes[3].data.x, 12);
  assert.equal(f.writes[3].data.y, 65);
  assert.equal(f.writes[3].data.yaw, 95);
  assert.equal(f.result.teleportConfirmations, 2);
  assert.equal(f.callbacks.size, 0);
  assert.equal(f.delayed.size, 1);
});

test('protocol 777 teleport confirmation serializes finite coordinates and rotations', () => {
  const protocol = require('@wp2508/minecraft-protocol');
  const serializer = protocol.createSerializer({ state: 'play', isServer: false, version: '26.3' });
  const deserializer = protocol.createDeserializer({ state: 'play', isServer: true, version: '26.3' });
  const f = fixture();
  f.client.emit('login');
  assert.deepEqual(f.writes.shift(), { name: 'custom_payload',
    data: { channel: 'minecraft:register', data: Buffer.from('cc:test_telemetry') } });
  f.position();
  const bytes = serializer.createPacketBuffer({ name: f.writes[0].name, params: f.writes[0].data });
  const decoded = deserializer.parsePacketBuffer(bytes).data;
  assert.equal(decoded.name, 'teleport_confirm');
  for (const key of ['x', 'y', 'z', 'yaw', 'pitch']) {
    assert.ok(Number.isFinite(decoded.params[key]), key);
    assert.equal(decoded.params[key], f.writes[0].data[key]);
  }
});

test('cross-server login/respawn stops old actions until a fresh teleport arrives', () => {
  const f = fixture('walk');
  f.client.emit('login');
  assert.equal(f.callbacks.size, 0);
  f.position();
  f.settle();
  const tick = [...f.callbacks][0];
  tick();
  assert.ok(f.writes.at(-2).data.x > 10 && f.writes.at(-2).data.x < 10.05);
  assert.equal(f.writes.at(-1).name, 'tick_end');
  f.position();
  f.settle();
  assert.equal(f.callbacks.size, 1);
  f.client.emit('respawn');
  assert.equal(f.callbacks.size, 0);
  f.position({ x: 200 });
  f.client.emit('login');
  assert.equal(f.callbacks.size, 0);
  assert.equal(f.result.loggedIn, 1);
  f.position({ x: 1000 });
  f.settle();
  [...f.callbacks][0]();
  assert.ok(f.writes.at(-2).data.x > 1000 && f.writes.at(-2).data.x < 1000.05);
  f.client.emit('end');
  assert.equal(f.callbacks.size, 0);
  assert.equal(f.state.active, false);
});

test('a previously logged-in client disconnected without an error cannot pass', () => {
  const f = fixture();
  f.client.emit('login');
  assert.equal(successfulRun([f.state], f.result), false);
  f.position();
  f.settle();
  assert.equal(successfulRun([f.state], f.result), true);
  f.client.emit('end');
  assert.equal(f.result.loggedIn, 1);
  assert.equal(successfulRun([f.state], f.result), false);
});

test('reconnect history records phase, identity and restored world evidence', () => {
  const f = fixture('game', { game: 'tntrun' });
  f.client.emit('success', { uuid: 'same-player' });
  f.client.emit('login', { entityId: 42 });
  f.position();
  f.client.emit('teams', { name: 'red', mode: 0, players: ['autobot00'] });
  f.client.emit('system_chat', { content: 'Game in progress' });
  f.client.emit('end', 'injected phase disconnect');
  f.client.emit('success', { uuid: 'same-player' });
  f.client.emit('login', { entityId: 43 });
  f.position({ teleportId: 8 });
  assert.deepEqual(f.state.reconnectHistory.map(item => item.phase), ['PROGRESS']);
  assert.equal(f.state.reconnectHistory[0].identityPreserved, true);
  assert.equal(f.state.reconnectHistory[0].worldReadyAfter, true);
});

test('health and own combat death request one real protocol respawn and stop old movement', () => {
  const f = fixture('walk');
  f.client.emit('login', { entityId: 42 });
  f.position();
  f.settle();
  f.client.emit('death_combat_event', { playerId: 12 });
  assert.equal(f.state.dead, false);
  f.client.emit('update_health', { health: 0 });
  f.client.emit('death_combat_event', { playerId: 42 });
  f.client.emit('update_health', { health: 0 });
  assert.equal(f.callbacks.size, 0);
  assert.equal(f.result.deaths, 1);
  assert.equal(f.result.respawnRequests, 1);
  assert.equal(successfulRun([f.state], f.result), false);
  const request = f.writes.find(w => w.name === 'client_command');
  const protocol = require('@wp2508/minecraft-protocol');
  const encoder = protocol.createSerializer({ state: 'play', isServer: false, version: '26.3' });
  const decoder = protocol.createDeserializer({ state: 'play', isServer: true, version: '26.3' });
  const decoded = decoder.parsePacketBuffer(encoder.createPacketBuffer({
    name: request.name, params: request.data,
  })).data;
  assert.equal(decoded.name, 'client_command');
  assert.equal(decoded.params.actionId, 0);
  // Even a teleport while dead must not restart movement or make the run pass.
  const at = f.writes.length;
  f.position({ x: 20 });
  assert.deepEqual(f.writes.slice(at).map(w => w.name), ['teleport_confirm', 'tick_end']);
  assert.equal(f.callbacks.size, 0);
  f.client.emit('respawn');
  assert.equal(f.result.deathRespawns, 1);
  assert.equal(successfulRun([f.state], f.result), false);
  f.position({ x: 300 });
  f.settle();
  assert.equal(successfulRun([f.state], f.result), true);
  f.client.emit('death_combat_event', { playerId: 42 });
  assert.equal(f.result.deaths, 2);
  assert.equal(f.result.respawnRequests, 2);
});

test('death and dimension transfers preserve the observed match phase', () => {
  const f = fixture('game', { game: 'bingo', disconnectPhase: 'PROGRESS' });
  f.client.emit('login', { entityId: 42 });
  f.client.emit('death_combat_event', { playerId: 25 });
  f.client.emit('respawn');
  assert.equal(f.state.phase, 'WAITING');
  f.client.emit('action_bar', { text: '比赛开始倒计时' });
  f.client.emit('death_combat_event', { playerId: 42 });
  f.client.emit('respawn');
  assert.equal(f.state.phase, 'COUNTDOWN');
  assert.equal(f.result.injectedDisconnects || 0, 0);
  f.client.emit('set_title_subtitle', { text: { type: 'string', value: '卡片已发放' } });
  assert.equal(f.state.phase, 'PROGRESS');
  let reason;
  f.client.end = why => { reason = why; };
  f.settle();
  assert.equal(reason, 'harness phase disconnect');
  assert.equal(f.result.injectedDisconnects, 1);
  f.client.emit('system_chat', { content: '本场结束' });
  f.client.emit('respawn');
  assert.equal(f.state.phase, 'END');
});

test('world switches and configuration are not completed death respawns or ready worlds', () => {
  const f = fixture();
  f.client.emit('login');
  f.position();
  f.client.emit('respawn');
  assert.equal(f.result.respawnPackets, 1);
  assert.equal(f.result.deathRespawns || 0, 0);
  f.position();
  f.client.emit('start_configuration');
  assert.equal(successfulRun([f.state], f.result), false);
  f.client.state = 'configuration';
  f.client.emit('update_health', { health: 0 });
  assert.equal(f.result.respawnRequests || 0, 0);
  f.client.state = 'play';
  f.client.emit('login', { entityId: 90 });
  f.position();
  f.state.stopRequested = true;
  f.client.emit('update_health', { health: 0 });
  assert.equal(f.result.respawnRequests || 0, 0);
});

test('unrelated dialogs are ignored and AuthMe payloads remain protocol NBT', () => {
  const f = fixture();
  f.client.emit('show_dialog', { dialog: 'unrelated:button' });
  assert.equal(f.writes.length, 0);
  f.client.emit('show_dialog', { dialog: 'authme:prejoin-login/submit' });
  assert.equal(f.writes[0].data.id, 'authme:prejoin-login/submit');
  assert.equal(f.writes[0].data.nbt.value.password.type, 'string');
  assert.equal(f.result.authDialogSubmissions, 1);
});

test('all profiles close each client tick, including idle and teleport echoes', () => {
  for (const action of ['idle', 'look', 'walk', 'bingo-walk']) {
    const f = fixture(action);
    f.client.emit('login');
    f.position();
    f.settle();
    const tick = [...f.callbacks][0];
    for (let index = 0; index < 100; index += 1) tick();
    let positionsInTick = 0;
    for (const write of f.writes) {
      if (write.name === 'tick_end') positionsInTick = 0;
      if (write.name === 'position') {
        positionsInTick += 1;
        assert.ok(positionsInTick <= 1, action);
      }
    }
    assert.equal(f.writes.at(-1).name, 'tick_end');
    assert.equal(f.result.actionPackets, ({ walk: 100, 'bingo-walk': 20, look: 10, idle: 0 })[action]);
  }
});

test('airborne Bingo client waits for terrain, falls and lands on the received floor', () => {
  const f = fixture('bingo-walk');
  f.client.emit('login');
  f.position({ y: 68 }, false);
  loadGround(f.client, 128, 128);
  assert.equal(f.state.worldReady, false);
  assert.equal(f.writes.some(w => w.name === 'player_loaded'), false);
  loadGround(f.client, 10, -5);
  assert.equal(f.state.worldReady, true);
  assert.equal(f.writes.filter(w => w.name === 'player_loaded').length, 1);
  f.settle();
  const tick = [...f.callbacks][0];
  for (let i = 0; i < 40; i++) tick();
  const moves = f.writes.filter(w => w.name === 'position').map(w => w.data);
  assert.ok(moves.some(p => p.y < 68 && p.y > 64 && !p.flags.onGround));
  assert.ok(moves.every(p => p.y >= 64 && (!p.flags.onGround || p.y === 64)));
  assert.equal(moves.at(-1).flags.onGround, true);
  assert.equal(moves.at(-1).y, 64);
});

test('game resident profile follows server phase before emitting mechanism actions', () => {
  const f = fixture('game', { game: 'battlebox' });
  f.client.emit('login', { entityId: 1 });
  f.position();
  f.settle();
  const tick = [...f.callbacks][0];
  for (let index = 0; index < 20; index += 1) tick();
  assert.equal(f.result.actionPackets, 0); // waiting phase is observation-only
  f.client.emit('system_chat', { content: 'GO!' });
  for (let index = 0; index < 20; index += 1) tick();
  assert.ok(f.result.actionPackets > 1);
  assert.equal(f.state.phase, 'PROGRESS');
  assert.ok(f.state.mechanismPackets['weapon-combat'] || f.state.mechanismPackets['weapon-combat-search']);
});

test('scoreboard packets are captured with the phase for CI score assertions', () => {
  const f = fixture();
  f.client.emit('login');
  f.client.emit('scoreboard_score', { itemName: 'autobot00', scoreName: 'points', value: 12 });
  assert.equal(f.state.scorePackets, 1);
  assert.deepEqual(f.state.scores.points.autobot00, 12);
  assert.equal(f.state.scoreHistory[0].phase, 'WAITING');
});

test('server observations expose legal targets and scoreboard/team evidence', () => {
  const f = fixture('game', { game: 'buildmart' });
  f.client.emit('login', { entityId: 42 });
  f.client.emit('spawn_entity', { entityId: 99, type: 'display' });
  f.client.emit('block_change', { location: { x: 4, y: 64, z: -2 }, type: 1 });
  f.client.emit('scoreboard_objective', { name: 'points', mode: 0 });
  f.client.emit('teams', { name: 'red', mode: 0 });
  assert.deepEqual(f.state.targetBlock, { x: 4, y: 64, z: -2 });
  assert.equal(f.state.observations.entitySpawns, 1);
  assert.equal(f.state.observations.blockChanges, 1);
  assert.equal(f.state.observations.scoreboardObjectives, 1);
  assert.equal(f.state.observations.teamPackets, 1);
  assert.equal(f.state.scoreObjectives.points, 0);
  assert.equal(f.state.evidence.blocks[0].event, 'change');
  assert.equal(f.state.evidence.entities[0].event, 'spawn');
  assert.equal(f.state.evidence.windows.length, 0);
});

test('reconnect reports UUID, team and game mode history for identity assertions', () => {
  const f = fixture();
  f.client.emit('success', { uuid: '11111111-1111-4111-8111-111111111111' });
  f.client.emit('teams', { name: 'test01', mode: 0, players: ['autobot00'] });
  f.client.emit('game_state_change', { gameMode: 2 });
  f.client.emit('success', { uuid: '11111111-1111-4111-8111-111111111111' });
  assert.deepEqual(f.state.uuidHistory, ['11111111-1111-4111-8111-111111111111']);
  assert.deepEqual(f.state.teamHistory[0], { name: 'test01', mode: 0, players: ['autobot00'] });
  assert.deepEqual(f.state.gameModeHistory, [2]);
});

test('reconnect keeps the last game phase until the server sends a new phase signal', () => {
  const f = fixture('game', { game: 'tntrun' });
  f.client.emit('login', { entityId: 1 });
  f.client.emit('system_chat', { content: 'GO!' });
  assert.equal(f.state.phase, 'PROGRESS');
  f.client.emit('end', 'network drop');
  assert.equal(f.state.phase, 'PROGRESS');
});

test('recognizes the live verification room title when entering the joint after game start', () => {
  const f = fixture('game');
  f.client.emit('login', { entityId: 42 });
  f.client.emit('set_title_text', { text: '第三关 · 向右推动滑块到底，完全嵌合' });
  assert.equal(f.state.detectedGame, 'iamnotarobot');
  assert.equal(f.state.phase, 'PROGRESS');
});

test('resident auto detection switches games, phase gates attacks, and ignores chat naming a game', () => {
  const f = fixture('game');
  const tick = () => { for (const callback of f.callbacks) callback(); };
  f.client.emit('login', { entityId: 42 });
  f.position({});
  f.settle();
  f.client.emit('system_chat', { content: '烫手鳕鱼 • 开赛' });
  tick();
  assert.equal(f.state.detectedGame, null);
  assert.deepEqual(f.state.actionTypes, {});
  f.client.emit('set_title_text', { text: '烫手鳕鱼' });
  f.client.emit('set_title_subtitle', { text: '烫手鳕鱼 • 即将开始' });
  const data = require('minecraft-data')('26.3');
  const slot = name => ({ itemId: data.itemsByName[name].id, itemCount: 1 });
  f.client.emit('set_player_inventory', { slotId: 2, contents: slot('structure_void') });
  f.client.emit('set_player_inventory', { slotId: 4, contents: slot('sugar') });
  f.client.emit('spawn_entity', { entityId: 93, type: data.entitiesByName.player.id, x: 11, y: 64, z: -5 });
  f.client.emit('entity_equipment', { entityId: 93, equipments: [{ slot: 5, item: slot('leather_helmet') }] });
  for (let i = 0; i < 10; i++) tick();
  assert.ok(!f.state.actionTypes.attack);
  f.client.emit('action_bar', { text: '第 2 趟 • 鳕鱼抓人倒数 25' });
  tick(); tick(); tick();
  assert.equal(f.state.actionTypes.attack, 1);
  const count = f.state.mechanismPackets['fish-pass'];
  f.client.emit('set_slot', { windowId: 0, slot: 40, item: { itemCount: 0 } });
  for (let i = 0; i < 24; i++) tick();
  assert.equal(f.state.mechanismPackets['fish-pass'], count, 'eliminated player no longer acts');
  f.client.emit('action_bar', { text: '斗战方框 • 开赛' });
  tick(); tick(); tick(); tick();
  assert.equal(f.state.detectedGame, 'battlebox');
  assert.ok(f.state.mechanismPackets['weapon-combat']);
  f.client.emit('action_bar', { text: '未知比赛 • 开赛' });
  assert.equal(f.state.detectedGame, null);
});

test('entity aim tracks 26.3 spawn, deltas, path sync, relative teleport and despawn', () => {
  const f = fixture('game', { game: 'hotycodydusky' });
  f.client.emit('spawn_entity', { entityId: 3, type: 159, x: 10, y: 64, z: -4 });
  const e = f.state.entities.get(3);
  assert.equal(e.type, 'player');
  f.client.emit('entity_move_look', { entityId: 3, delta: { dX: 0.5, dY: -1, dZ: 2 } });
  assert.deepEqual([e.x, e.y, e.z], [10.5, 63, -2]);
  f.client.emit('sync_entity_position', { entityId: 3, position: { path: { steps: [
    { position: { x: 21, y: 70, z: 2 } }, { position: { x: 23, y: 69, z: 1 } },
  ] } } });
  f.client.emit('entity_teleport', { entityId: 3, flags: 1, x: -1, y: 80, z: 20 });
  assert.deepEqual([e.x, e.y, e.z], [22, 80, 20]);
  f.client.emit('entity_destroy', { entityIds: [3] });
  assert.equal(f.state.entities.size, 0);
});

test('same-world corrections keep the action clock running while the terrain is loaded', () => {
  const f = fixture('walk');
  f.client.emit('login');
  f.position();
  f.settle();
  const loop = [...f.callbacks][0];
  for (let id = 8; id < 20; id++) {
    f.position({ teleportId: id }, false);
    assert.equal([...f.callbacks][0], loop);
    assert.equal(f.delayed.size, 0);
    loop();
  }
  f.position({ x: 200 }, false);
  assert.equal(f.state.worldReady, false);
  assert.equal(f.callbacks.size, 0);
  loadGround(f.client, 200, -5);
  f.settle();
  assert.equal(f.callbacks.size, 1);
});
test('identity must be observed on the new connection and cannot rewrite an earlier reconnect', () => {
  const f = fixture();
  f.client.emit('success', { uuid: 'original' });
  f.client.emit('login', { entityId: 1 });
  f.client.emit('end', 'lost');
  f.client.emit('login', { entityId: 2 });
  assert.equal(f.state.reconnectHistory[0].identityPreserved, false);
  f.client.emit('end', 'lost');
  f.client.emit('success', { uuid: 'another' });
  assert.equal(f.state.reconnectHistory[0].uuidAfter, null);
});

test('a delayed injection cannot close a later phase or a retired connection', () => {
  for (const end of [false, true]) {
    const f = fixture('game', { game: 'bingo', disconnectPhases: ['PROGRESS'] });
    f.client.end = () => assert.fail('not the original active phase');
    f.client.emit('login', { entityId: 1 });
    f.client.emit('system_chat', { content: 'GO!' });
    if (end) f.client.emit('end', 'network drop');
    else f.client.emit('system_chat', { content: 'results' });
    f.settle();
    assert.equal(f.result.injectedDisconnects || 0, 0);
  }
});

test('client routes telemetry to action state and ignores later text guesses', () => {
  const f = fixture('game');
  f.client.emit('login');
  f.client.emit('custom_payload', { channel: 'cc:test_telemetry', data: Buffer.from(JSON.stringify({
    v: 1, source: 'bingo', game: 'bingo', map: 'forest', phase: 'PROGRESS', round: 3,
    role: 'SPECTATOR', ts: 42,
  })) });
  f.client.emit('system_chat', { text: 'winner' });
  assert.equal(f.state.phase, 'PROGRESS');
  assert.equal(f.state.role, 'SPECTATOR');
  assert.equal(f.state.round, 3);
  assert.equal(f.state.phaseTransitions.at(-1).source, 'telemetry');
});

test('login waits across superseding AuthMe positions before acknowledging or running physics', () => {
  const f = fixture('walk', { identityMode: 'cc-web' });
  f.client.emit('login', { entityId: 1 });
  f.position({ x: 0 });
  const stale = [...f.delayed][0];
  f.position({ x: 29.5, teleportId: 8 });
  stale();
  assert.equal(f.state.worldReady, false);
  assert.equal(f.callbacks.size, 0);
  assert.ok(!f.writes.some(w => w.name === 'teleport_confirm'));
  f.settle();
  assert.deepEqual(f.writes.filter(w => w.name === 'teleport_confirm').map(w => w.data.x), [29.5]);
  f.settle();
  const tick = [...f.callbacks][0];
  f.position({ x: 30, teleportId: 9 });
  f.writes.length = 0;
  tick(); tick();
  assert.deepEqual(f.writes.map(w => w.name), ['tick_end', 'tick_end']);
  f.client.emit('respawn', {});
  tick();
  assert.equal(f.writes.length, 2);
});

test('player tracking restarts at the new spawn and only applies movement to a live entity', () => {
  const packets = [];
  const { client, state } = fixture('idle', {
    onPlayerPacket: (_, packet) => packets.push(packet),
  });
  const type = require('minecraft-data')('26.3').entitiesByName.player.id;
  const spawn = { entityId: 42, type, x: 1, y: 60, z: 10 };
  client.emit('spawn_entity', spawn);
  client.emit('entity_status', { entityId: 42, entityStatus: 3 });
  client.emit('entity_destroy', { entityIds: [42] });
  client.emit('entity_teleport', { ...spawn, x: 500 });
  assert.equal(state.entities.has(42), false);
  client.emit('spawn_entity', { ...spawn, x: 50 });
  client.emit('rel_entity_move', { entityId: 42, delta: { dX: 0.25 } });
  client.emit('entity_move_look', { entityId: 42, delta: { dX: -0.5 }, yaw: 5 });
  client.emit('sync_entity_position', { entityId: 42, position: { path: {
    endPosition: { x: 52.75, y: 60, z: 10 },
  } } });
  client.emit('entity_teleport', { ...spawn, x: 1, flags: 1 });
  assert.equal(state.entities.get(42).dead, undefined);
  assert.deepEqual(packets.map(p => [p.kind, p.x, p.distance]), [
    ['spawn_entity', 1, 0], ['entity_destroy', 1, 0], ['spawn_entity', 50, 0],
    ['rel_entity_move', 50.25, 0.25], ['entity_move_look', 49.75, 0.5],
    ['sync_entity_position', 52.75, 3], ['entity_teleport', 53.75, 1],
  ]);
});

for (const edge of ['death', 'spectator', 'blink']) {
  test('disconnects once at the ' + edge + ' packet boundary before confirming', () => {
    const f = fixture('idle', { disconnectEdge: () => edge });
    let closes = 0;
    f.client.end = () => closes++;
    f.client.emit('login', { entityId: 7 });
    const role = role => f.client.emit('custom_payload', { channel: 'cc:bot_state', data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'lasershowdown', map: 'area1', phase: 'PROGRESS', round: 1, role, ts: 1,
    })) });
    role('PLAYER');
    f.position();
    f.writes.length = 0;
    if (edge === 'death') {
      f.client.emit('update_health', { health: 0 });
      f.client.emit('death_combat_event', { playerId: 7 });
    } else {
      role('SPECTATOR');
      if (edge === 'blink') f.position({ x: 22 });
    }
    assert.equal(closes, 1);
    assert.equal(f.state.chaosEvents[0].edge, edge);
    assert.equal(f.state.faultRecoveries[0].edge, edge);
    assert.equal(f.writes.some(w => ['client_command', 'teleport_confirm'].includes(w.name)), false);
  });
}

function competitionFrame(phase, extra = {}) {
  return { channel: 'cc:bot_state', data: Buffer.from(JSON.stringify({
    v: 1, source: 'core', game: 'tgttos', map: 'ice', phase, stage: phase,
    round: 1, role: 'PLAYER', ts: 1000, ...extra,
  })) };
}

test('H14 pending confirmation keeps the original server pose and absorbs rotation without an early look', () => {
  const f = fixture('idle', { identityMode: 'cc-web' });
  f.client.emit('login', { entityId: 1 });
  f.position();
  f.client.emit('player_rotation', { yaw: 30, pitch: 20, relativeYaw: true });
  assert.equal(f.writes.some(w => ['look', 'teleport_confirm'].includes(w.name)), false);
  f.settle();
  assert.deepEqual(f.writes.find(w => w.name === 'teleport_confirm').data,
    { teleportId: 7, x: 10, y: 64, z: -5, yaw: 90, pitch: 0 });
  f.client.emit('player_rotation', { yaw: 10, pitch: 5, relativeYaw: true, relativePitch: true });
  assert.equal(f.writes.at(-1).data.yaw, 130);
  assert.equal(f.writes.at(-1).data.pitch, 25);
});

for (const cutoff of ['SPECTATOR', 'WAITING', 'END', 'dead', 'unmount']) {
  test(`H13/M40 late boat spawn enables the driver until ${cutoff}, then releases inputs once`, () => {
    const f = fixture('idle', { mode: 'competition' });
    f.client.emit('login', { entityId: 1 });
    f.position();
    f.settle();
    f.client.emit('custom_payload', competitionFrame('PROGRESS'));
    f.client.emit('set_passengers', { entityId: 2, passengers: [1] });
    const tick = () => { for (const advance of f.callbacks) advance(); };
    tick();
    assert.equal(f.writes.some(w => w.name === 'vehicle_move'), false);
    f.client.emit('spawn_entity', { entityId: 2, type: 'oak_boat', x: 10, y: 64, z: -5 });
    tick();
    assert.equal(f.writes.filter(w => w.name === 'vehicle_move').length, 1);
    f.writes.length = 0;
    if (cutoff === 'unmount') f.client.emit('set_passengers', { entityId: 2, passengers: [] });
    else if (cutoff === 'dead') f.client.emit('update_health', { health: 0 });
    else f.client.emit('custom_payload', cutoff === 'SPECTATOR'
      ? competitionFrame('PROGRESS', { role: 'SPECTATOR' }) : competitionFrame(cutoff));
    assert.deepEqual(f.writes.find(w => w.name === 'steer_boat')?.data, { leftPaddle: false, rightPaddle: false });
    for (let i = 0; i < 20; i++) tick();
    assert.equal(f.writes.filter(w => w.name === 'steer_boat').length, 1);
    assert.equal(f.writes.some(w => w.name === 'vehicle_move'), false);
  });
}

test('H15 a tick between open_window and window_items never casts the mock ballot', () => {
  const f = fixture('game', { mode: 'competition', game: 'tntrun' });
  f.client.emit('login', { entityId: 1 });
  f.position();
  f.settle();
  f.client.emit('custom_payload', competitionFrame('VOTING', { game: 'event' }));
  f.client.emit('open_window', { windowId: 5, title: 'Vote' });
  const tick = [...f.callbacks][0];
  tick();
  assert.equal(f.state.voteSent, false);
  assert.equal(f.writes.some(w => w.name === 'window_click'), false);
  const items = new Array(90).fill(null);
  items[12] = { name: 'tnt', itemCount: 1 };
  items[40] = { name: 'paper', itemCount: 1 };
  f.client.emit('window_items', { windowId: 5, items, stateId: 17 });
  for (let i = 0; i < 10; i++) tick();
  const clicks = f.writes.filter(w => w.name === 'window_click');
  assert.equal(clicks.length, 1);
  assert.equal(clicks[0].data.slot, 12);
  assert.equal(clicks[0].data.stateId, 17);
});

test('M23/M24/M37 staggered preparation preserves claims, death and disconnect release them, reconnect needs telemetry', () => {
  const { SquadBlackboard } = require('../squad/blackboard');
  const squad = new SquadBlackboard('team');
  const seats = [0, 1, 2, 3].map(seat => {
    const f = fixture('game', { mode: 'competition', game: 'tntrun', squad, seat }, seat);
    f.client.emit('login', { entityId: seat });
    f.position();
    f.settle();
    return f;
  });
  assert.equal(squad.members.size, 4);
  const prepare = f => f.client.emit('custom_payload', competitionFrame('PREPARATION'));
  prepare(seats[0]);
  squad.claim('first', 'bot-0', 20, 20000);
  for (const f of seats.slice(1)) prepare(f);
  assert.equal(squad.ownerOf('first', 100000), 'bot-0');
  const f = seats[0];
  f.client.emit('custom_payload', competitionFrame('PROGRESS', { game: 'tntrun', finale: true, participant: true }));
  [...f.callbacks][0]();
  assert.ok(squad.members.get('bot-0').alive);
  f.client.emit('update_health', { health: 0 });
  assert.equal(squad.members.get('bot-0').alive, false);
  assert.equal(squad.ownerOf('first'), null);
  f.client.emit('respawn');
  f.position();
  f.settle();
  [...f.callbacks][0]();
  assert.ok(squad.members.get('bot-0').alive);
  f.client.emit('end', 'lost');
  assert.equal(squad.members.get('bot-0').alive, false);
  assert.equal(f.state.participant, null);
  assert.equal(f.state.finale, null);
  assert.equal(f.state.loggedIn, false);
  f.client.emit('login', { entityId: 7 });
  f.position();
  f.settle();
  assert.equal(f.state.phase, 'WAITING');
  assert.equal(f.state.role, null);
  const actions = f.result.actionPackets;
  f.client.emit('system_chat', { content: 'GO!' });
  for (let i = 0; i < 12; i++) [...f.callbacks][0]();
  assert.equal(f.result.actionPackets, actions);
  f.client.emit('custom_payload', competitionFrame('PROGRESS', { game: 'tntrun' }));
  [...f.callbacks][0]();
  assert.ok(f.result.actionPackets > actions);
  f.client.emit('custom_payload', competitionFrame('PREPARATION', { round: 2 }));
  squad.claim('next', 'bot-0');
  seats[1].client.emit('custom_payload', competitionFrame('PREPARATION', { round: 2 }));
  assert.equal(squad.ownerOf('next'), 'bot-0');
});

test('M26 a resident client bounds score diagnostics without losing cumulative counts', () => {
  const f = fixture('idle', { mode: 'resident' });
  for (let value = 0; value < 4200; value++) {
    f.client.emit('scoreboard_score', { scoreName: 'score', itemName: 'seat', value });
  }
  assert.equal(f.state.scorePackets, 4200);
  assert.equal(f.state.scoreHistory.length, 4096);
  assert.equal(f.state.scoreHistory.at(-1).value, 4199);
});
