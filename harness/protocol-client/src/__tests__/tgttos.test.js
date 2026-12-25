const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const { attachClient } = require('../client');
const { visibleSpecificFace } = require('../mining');
const { bridgeStep } = require('../squad/tactics');
const { SquadBlackboard } = require('../squad/blackboard');
const { playTGTTOS } = require('../profiles/movement');
const { runner, physics, air, solid } = require('./support/course');
const profile = { mechanism: 'parkour-finish' };
const goal = { x: 14.5, y: 64, z: 8.5 };

test('only exposed cardinal faces qualify, waiting for movement and respecting placement cooldown', () => {
  const ctx = runner(p => p.y === 63 && !p.z ? solid() : air);
  const support = new Vec3(0, 63, 0), target = { x: 0.5, y: 64, z: 9 };
  const eye = new Vec3(0.5, 65.27, 1.1);
  assert.equal(visibleSpecificFace(ctx.client, eye, support, 1, 4), null);
  assert.equal(visibleSpecificFace(ctx.client, eye, support, 2, 4), null);
  assert.equal(visibleSpecificFace(ctx.client, eye, support, 3, 4).face, 3);
  bridgeStep(ctx, target, 1);
  assert.ok(ctx.client.sneaking);
  assert.equal(ctx.writes.at(-1).name, 'position');
  ctx.client.player.pos.z = ctx.position.z = 1.1;
  for (ctx.tick = 1; ctx.tick <= 5; ctx.tick++) {
    bridgeStep(ctx, target, 1);
    assert.ok(ctx.writes.at(-1).name !== 'block_place');
    ctx.flush();
  }
  const placed = ctx.writes.filter(p => p.name === 'block_place');
  assert.deepEqual(placed.map(p => p.tick), [1, 5]);
  assert.ok(placed.every(p => p.data.hand === 1 && p.data.hitResult.direction === 3));
});

test('competition physics walks onto confirmed main-hand bridge blocks and keeps building', t => {
  const ctx = physics(t, { maxTurnDeg: 24 });
  ctx.competitionMode = true;
  for (let x = 8; x < 16; x++) for (let z = 0; z < 16; z++) ctx.client.updateBlock({ x, y: 63, z }, 0);
  const blocks = [];
  for (let i = 0; i < 65; i++) {
    ctx.advance(() => bridgeStep(ctx, goal));
    const packet = ctx.writes.at(-1);
    if (packet.name !== 'block_place') continue;
    const { location, direction } = packet.data.hitResult;
    assert.equal(direction, 5);
    assert.equal(packet.data.hand, 0);
    ctx.client.updateBlock(location.offset(1, 0, 0), 1);
    blocks.push(location.x);
  }
  assert.deepEqual(blocks, [7, 8, 9, 10]);
  assert.ok(ctx.position.x > 11 && ctx.client.player.onGround);
});

test('20 ticks of horizontal stall interrupt building for 30 ticks, mining only authorized obstructions', () => {
  const ctx = runner(p => p.y === 63 ? solid() : p.y === 64 && p.x === 1 ? solid('red_concrete') : air);
  ctx.hotbar = [{ name: 'diamond_pickaxe' }];
  ctx.game = 'tgttos';
  ctx.allowWorldMutation = true;
  bridgeStep(ctx, goal);
  ctx.tick = 20;
  ctx.client.player.pos.y += 0.2;
  bridgeStep(ctx, goal);
  ctx.flush();
  assert.equal(ctx.memory.bridgeRecoverUntil, 50);
  assert.equal(ctx.writes.find(w => w.name === 'block_dig').data.status, 0);
  ctx.allowWorldMutation = false;
  ctx.tick++;
  ctx.navigate = (g, mode, opts) => {
    assert.equal(mode, 'bridge-side');
    assert.equal(opts.parkour, true);
    return { angle: 0 };
  };
  bridgeStep(ctx, goal);
});

test('finish is shared across four runners, with a low crosshair attack on a chicken', t => {
  const squad = new SquadBlackboard('tgttos');
  for (let i = 0; i < 4; i++) {
    const ctx = runner();
    ctx.squad = squad;
    ctx.botId = 'bot-' + i;
    if (!i) ctx.entities.set(2, { entityId: 2, type: 'chicken', x: 110, y: 64, z: 1 });
    playTGTTOS(ctx, profile);
    assert.ok(ctx.writes.find(w => w.name === 'position_look').data.x > ctx.position.x + 0.25);
  }
  const ctx = physics(t);
  const bird = { entityId: 2, type: 'chicken', x: 10, y: 64, z: 8.5 };
  ctx.entities.set(2, bird);
  assert.equal(ctx.client.crosshairIntersection(bird, ctx.entities), null);
  ctx.advance(() => playTGTTOS(ctx, profile));
  const hit = ctx.client.crosshairIntersection(bird, ctx.entities);
  assert.ok(hit.y < 0.7 && Math.abs(hit.x + 0.25) < 1e-6);
  assert.ok(ctx.writes.some(w => w.name === 'attack'));
});

test('passenger ownership ignores unrelated boats and clears on dismount and reset', t => {
  const wire = new EventEmitter(), state = {};
  wire.write = () => {};
  wire.state = 'play';
  const close = attachClient(wire, { action: 'game', game: 'tgttos' }, 0,
    { count: 1, loggedIn: 0, actionPackets: 0, fatalErrors: [] }, state);
  t.after(() => { close(); wire.emit('end'); });
  wire.emit('login', { entityId: 4 });
  const mount = () => wire.emit('set_passengers', { entityId: 8, passengers: [4] });
  mount();
  wire.emit('set_passengers', { entityId: 5, passengers: [] });
  assert.equal(state.vehicleId, 8);
  wire.emit('set_passengers', { entityId: 8, passengers: [] });
  assert.equal(state.vehicleId, null);
  mount();
  wire.emit('respawn', {});
  assert.equal(state.vehicleId, null);
});

test('place on ice, mount oak boat, steer, dismount near finish and punch', t => {
  const ctx = physics(t);
  const world = ctx.client;
  const ice = require('minecraft-data')('26.3').blocksByName.blue_ice.defaultState;
  for (let x = 0; x < 16; x++) for (let z = 6; z < 11; z++) world.updateBlock({ x, y: 63, z }, ice);
  ctx.hotbar[0] = { name: 'oak_boat' };
  const play = () => playTGTTOS(ctx, profile);
  ctx.advance(play);
  assert.ok(ctx.writes.some(w => w.name === 'block_place'));
  const boat = { entityId: 3, type: 'oak_boat', x: 9.5, y: 64, z: 8.5 };
  ctx.entities.set(3, boat);
  ctx.hotbar = [];
  ctx.advance(play);
  assert.ok(ctx.writes.some(w => w.name === 'use_entity' && w.data.target === 3));
  world.setVehicle(3, boat);
  ctx.writes.length = 0;
  for (let i = 0; i < 5; i++) ctx.advance(play);
  assert.ok(ctx.position.x > boat.x);
  assert.equal(ctx.writes.filter(w => w.name === 'vehicle_move').length, 5);
  assert.ok(ctx.writes.some(w => w.name === 'steer_boat'));
  assert.ok(!ctx.writes.some(w => ['position', 'position_look'].includes(w.name)));
  const serializer = require('@wp2508/minecraft-protocol').createSerializer({ state: 'play', version: '26.3', isServer: false });
  for (const w of ctx.writes) serializer.createPacketBuffer({ name: w.name, params: w.data });
  ctx.entities.set(4, { ...boat, entityId: 4, type: 'chicken', x: ctx.position.x + 2 });
  ctx.advance(play);
  assert.ok(ctx.writes.some(w => w.name === 'player_input' && w.data.inputs.shift));
  world.setVehicle(null);
  ctx.advance(play);
  assert.ok(ctx.writes.some(w => w.name === 'attack'));
});

test('a stalled boat dismounts at the finish fence without a visible chicken', () => {
  const ctx = runner(p => p.y === 64 ? solid('oak_fence') : air);
  ctx.vehicleId = 8;
  playTGTTOS(ctx, profile);
  ctx.tick = 20;
  playTGTTOS(ctx, profile);
  assert.equal(ctx.writes.at(-1).data.inputs.shift, true);
});

test('Elytra runners keep spawn bearing from every deck row, then dive and level out', () => {
  for (let x = 0; x < 8; x++) {
    const ctx = runner(p => p.x < 8 && p.y === 63 ? solid() : air);
    ctx.inventory[6] = { name: 'elytra' };
    ctx.origin.yaw = -89.7;
    ctx.position.x = x + 0.5;
    for (ctx.tick = 0; ctx.tick < 10; ctx.tick++) playTGTTOS(ctx, profile);
    assert.ok(ctx.writes.filter(w => w.name === 'position_look').every(w =>
      w.data.x > ctx.position.x && Math.abs(w.data.yaw + 89.7) < 0.01));
    assert.ok(!ctx.writes.some(w => w.data.inputs?.jump));
    ctx.client.player.onGround = false;
    ctx.client.player.vel.y = -0.2;
    ctx.position.x = 8.5;
    ctx.position.y = 63;
    playTGTTOS(ctx, profile);
    assert.ok(ctx.writes.some(w => w.data.actionId === 'start_elytra_flying'));
    assert.ok(ctx.writes.at(-1).data.pitch > 30);
    ctx.position.y = 53;
    playTGTTOS(ctx, profile);
    assert.ok(ctx.writes.at(-1).data.pitch <= 0);
    ctx.teleportSerial = 2;
    ctx.client.player.onGround = true;
    ctx.client.getBlock = () => null;
    playTGTTOS(ctx, profile);
    assert.equal(ctx.memory.track.deckY, undefined);
  }
});

test('a short gap, bridge, low ceiling or missing chunks cannot arm a dive', () => {
  for (const get of [
    p => p.y === 63 && p.z !== 2 ? solid() : air,
    p => p.y === 63 ? solid() : air,
    p => p.y === 65 ? solid() : air,
    () => null,
  ]) {
    const ctx = runner(get);
    ctx.inventory[6] = { name: 'elytra' };
    playTGTTOS(ctx, profile);
    assert.equal(ctx.memory.track.deckY, undefined);
  }
});

test('passenger list marks occupied boats and ejects only the rear rider', t => {
  const wire = new EventEmitter(), state = {}, sent = [];
  wire.state = 'play';
  wire.write = (name, data) => sent.push({ name, data });
  const close = attachClient(wire, { action: 'game', game: 'tgttos' }, 0,
    { count: 1, loggedIn: 0, actionPackets: 0, fatalErrors: [] }, state);
  t.after(() => { close(); wire.emit('end'); });
  wire.emit('login', { entityId: 4 });
  const boat = { entityId: 8, type: 'oak_boat', x: 1, y: 64, z: 1 };
  state.entities.set(8, boat);
  const seats = passengers => wire.emit('set_passengers', { entityId: 8, passengers });
  seats([5]);
  assert.equal(boat.occupied, true);
  seats([4, 5]);
  assert.equal(state.vehicleId, 8);
  assert.ok(!sent.some(w => w.data.inputs?.shift));
  seats([5, 4]);
  seats([5, 4]);
  assert.equal(sent.filter(w => w.data.inputs?.shift).length, 1);
  seats([5]);
  assert.equal(state.vehicleId, null);
  assert.equal(boat.occupied, true);
  seats([]);
  assert.equal(boat.occupied, false);
});

test('driver honors server corrections and stops sending movement on seat change or shift', t => {
  const ctx = physics(t), world = ctx.client;
  const boat = { x: 9, y: 64, z: 8 };
  world.setVehicle(3, boat);
  world.client.emit('vehicle_move', { movingTo: { position: { ...boat, x: 10 }, yaw: 20 } });
  world.setVehicle(3, boat);
  const tick = () => ctx.advance(() => {});
  tick();
  assert.equal(ctx.writes.at(-1).data.movingTo.position.x, 10);
  world.setVehicle(3, boat, true);
  ctx.writes.length = 0;
  world.client.emit('vehicle_move', { movingTo: { position: boat, yaw: 0 } });
  tick();
  assert.equal(world.boat, null);
  assert.equal(ctx.writes.length, 0);
  world.setVehicle(3, boat);
  tick();
  ctx.advance(() => world.holdSneak());
  tick();
  assert.equal(ctx.writes.filter(w => w.name === 'vehicle_move').length, 1);
  assert.equal(ctx.writes.at(-1).data.inputs.shift, true);
});

test('mount attempts recheck occupancy after aiming', () => {
  const ctx = runner();
  const boat = { entityId: 3, type: 'oak_boat', x: 0.5, y: 64, z: 2 };
  ctx.entities.set(3, boat);
  playTGTTOS(ctx, profile);
  assert.equal(ctx.memory.boatPhase, 'MOUNT');
  boat.occupied = true;
  ctx.flush();
  assert.ok(!ctx.writes.some(w => w.name === 'use_entity'));
});

test('driver caps drift, sweeps the hull and immediately snaps to a correction', t => {
  const ctx = physics(t), world = ctx.client;
  world.setVehicle(9, { x: 8.5, y: 64, z: 8.5 });
  world.boat.vx = 2;
  ctx.advance(() => {});
  assert.ok(world.boat.x - 8.5 <= 0.551);
  world.updateBlock({ x: 10, y: 64, z: 8 }, 1);
  for (let i = 0; i < 5; i++) ctx.advance(() => { world.boat.vx = 1; });
  assert.ok(world.boat.x + 0.6875 <= 10);
  world.client.emit('vehicle_move', { movingTo: { position: { x: 7, y: 64, z: 8 }, yaw: 20 } });
  assert.equal(world.player.pos.x, 7);
  assert.equal(world.boat.vx, 0);
  world.setVehicle(4, { type: 'block_display' });
  ctx.writes.length = 0;
  ctx.advance(() => world.write('look', { yaw: 30, pitch: -12 }));
  assert.deepEqual(ctx.writes.map(w => w.name), ['look']);
});

test('cave flight turns around an obstruction and flares above visible chickens', () => {
  const ctx = runner(p => p.y >= 72 || p.y < 48 || (p.x >= 13 && p.z < 2) ? solid() : air);
  ctx.client.player.onGround = false;
  ctx.client.serverGliding = true;
  ctx.client.player.vel.set(1.35, -0.18, 0);
  ctx.inventory[6] = { name: 'elytra' };
  ctx.origin.yaw = -90;
  playTGTTOS(ctx, profile);
  assert.equal(ctx.memory.track.tunnel, true);
  assert.ok(ctx.writes.find(w => w.name === 'position_look').data.yaw > -90);
  ctx.entities.set(3, { entityId: 3, type: 'chicken', x: 6, y: 62, z: 0 });
  ctx.client.player.vel.y = -0.7;
  ctx.tick++;
  playTGTTOS(ctx, profile);
  assert.ok(ctx.writes.at(-1).data.pitch < 0);
});

test('a rope release loses the old web drag before applying the escape impulse', t => {
  const ctx = physics(t), w = ctx.client;
  w.player.isInWeb = true;
  w.teleport(ctx.position, { dx: -0.55, dy: 0.38 });
  ctx.advance(() => {});
  assert.ok(ctx.position.x < 7.1 && ctx.position.y > 64.3);
});

test('the server dismount teleport keeps the runner on foot for the drop to the birds', () => {
  const ctx = runner();
  ctx.teleportSerial = 2;
  ctx.memory.tgTeleport = 1;
  ctx.memory.boatPhase = 'DISMOUNT';
  ctx.entities.set(3, { type: 'oak_boat', x: 1, y: 64, z: 1, entityId: 3 });
  ctx.entities.set(4, { type: 'chicken', x: 1, y: 59, z: 12, entityId: 4 });
  playTGTTOS(ctx, profile);
  ctx.flush();
  assert.equal(ctx.memory.boatPhase, 'DISMOUNT');
  assert.ok(ctx.writes.some(w => w.name === 'position_look' && w.data.z > ctx.position.z));
  assert.ok(!ctx.writes.some(w => w.name === 'use_entity'));
});

test('a failed launch in a crowd changes position before retrying the placement', () => {
  const ctx = runner(p => p.y === 63 ? solid('blue_ice') : air);
  ctx.hotbar[0] = { name: 'oak_boat' };
  ctx.memory.placeAttempts = 3;
  playTGTTOS(ctx, profile);
  ctx.flush();
  assert.ok(ctx.writes.some(w => w.name === 'position_look'));
  assert.ok(!ctx.writes.some(w => w.name === 'use_item'));
  ctx.tick = 3;
  playTGTTOS(ctx, profile);
  ctx.flush();
  assert.ok(ctx.writes.some(w => w.name === 'use_item'));
});

test('the ice hull stops at a void even after its center passes the lip', t => {
  const ctx = physics(t), w = ctx.client;
  const ice = require('minecraft-data')('26.3').blocksByName.blue_ice.defaultState;
  for (let z = 0; z < 16; z++) for (let x = 7; x < 16; x++)
    w.updateBlock({ x, y: 63, z }, x < 9 ? ice : 0);
  w.setVehicle(9, { x: 8.5, y: 64, z: 8.5 });
  for (let i = 0; i < 12; i++) ctx.advance(() => { w.boat.vx = 0.5; });
  assert.ok(w.boat.x > 9 && w.boat.x < 9.6875);
});

test('the ice route follows a hairpin across one missing tile but never a wider gap', () => {
  for (const gap of [1, 2]) {
    const ctx = runner(p => p.y === 63 && (p.x === 0 && p.z >= 0 && p.z < 6 ||
      p.z === 5 && p.x >= 1 && p.x <= 7 || p.x === 7 && p.z > 5 + gap && p.z <= 20)
      ? solid('blue_ice') : air);
    ctx.vehicleId = 1;
    playTGTTOS(ctx, profile);
    assert.equal(ctx.memory.route.at(-1).z, gap === 1 ? 20.5 : 5.5);
  }
});
