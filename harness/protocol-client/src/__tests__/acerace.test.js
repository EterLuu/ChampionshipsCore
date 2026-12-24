const test = require('node:test');
const assert = require('node:assert/strict');
const { playAceRace, playTGTTOS } = require('../profiles/movement');
const { glidePitch, surfaceScore } = require('../profiles/course');
const { runner, physics, air, solid } = require('./support/course');
const profile = { mechanism: 'race' };

test('metadata plus chest equipment enables real aerodynamic lift and resets on unequip', t => {
  const ctx = physics(t), world = ctx.client;
  ctx.position.y = 80;
  world.teleport(ctx.position, { dz: 1, dy: -0.3 });
  world.player.onGround = false;
  world.inventory.slots[6] = { name: 'elytra' };
  const flags = (entityId, value) => world.client.emit('entity_metadata', { entityId, metadata: [{ key: 0, value }] });
  flags(2, 128);
  assert.equal(world.serverGliding, false);
  flags(1, -128);
  world.tick(ctx.position);
  assert.equal(world.player.elytraFlying, true);
  assert.ok(world.player.vel.y > -0.32);
  world.inventory.slots[6] = null;
  world.tick(ctx.position);
  assert.equal(world.player.elytraFlying, false);
  flags(1, 0);
  assert.equal(world.serverGliding, false);
});

test('track samples sectors every three ticks and recalibrates on teleport', () => {
  const ctx = runner(p => p.y !== 63 ? air : p.x > 0 ? solid('red_glazed_terracotta') : solid());
  playAceRace(ctx, profile);
  const track = ctx.memory.track;
  assert.ok(track.angle < Math.PI / 2);
  ctx.tick = 2;
  playAceRace(ctx, profile);
  assert.equal(track.review, 3);
  ctx.tick++;
  playAceRace(ctx, profile);
  assert.equal(track.review, 6);
  ctx.teleportSerial = 2;
  ctx.origin.yaw = -90;
  playAceRace(ctx, profile);
  assert.equal(ctx.memory.track.angle, 0);
  assert.deepEqual(['red_glazed_terracotta','orange_wool','yellow_glazed_terracotta','bubble_column','stone']
    .map(name => surfaceScore(solid(name), true)), [25,18,12,15,4]);
  assert.equal(surfaceScore(air, false), -20);
});

test('arm red/orange pads for three ticks, jump on lime and ascend in bubbles', () => {
  for (const name of ['red_wool', 'orange_wool']) {
    let pad = name;
    const ctx = runner(p => p.y === 63 ? solid(pad) : air);
    for (; ctx.tick < 4; ctx.tick++) {
      playAceRace(ctx, profile);
      pad = 'lime_glazed_terracotta';
    }
    assert.deepEqual(ctx.writes.filter(w => w.name === 'position_look').map(w => w.data.pitch), [-22,-22,-22,0]);
    assert.deepEqual(ctx.writes.filter(w => w.data.inputs?.jump).map(w => w.tick), [3]);
    pad = 'bubble_column';
    playAceRace(ctx, profile);
    assert.equal(ctx.writes.at(-1).data.inputs.jump, true);
  }
});

test('riptide releases only after movement on charge tick eleven', () => {
  const ctx = runner();
  ctx.hotbar[2] = { name: 'trident' };
  ctx.client.player.isInWater = true;
  for (; ctx.tick <= 11; ctx.tick++) {
    playAceRace(ctx, profile);
    assert.equal(ctx.writes.some(w => w.name === 'block_dig'), false);
    ctx.flush();
  }
  assert.equal(ctx.heldSlot, 2);
  assert.equal(ctx.writes.filter(w => w.name === 'use_item').length, 1);
  assert.equal(ctx.writes.at(-1).data.status, 6);
  assert.equal(ctx.writes.at(-1).tick, 11);
});

test('both courses share stall protection, bounded PD steering and activation cooldown', () => {
  for (const play of [playAceRace, playTGTTOS]) {
    const ctx = runner();
    ctx.inventory[6] = { name: 'elytra' };
    ctx.client.player.onGround = false;
    ctx.client.player.vel.y = -0.2;
    play(ctx, profile);
    ctx.tick++;
    play(ctx, profile);
    assert.equal(ctx.writes.filter(w => w.data.actionId === 'start_elytra_flying').length, 1);
    assert.equal(ctx.writes.at(-1).data.pitch, 12);
  }
  const vel = { x: 1.2, y: 0.1, z: 0 };
  assert.equal(glidePitch(vel, 64, 67), -10);
  assert.equal(glidePitch(vel, 83, 67), 18);
  assert.equal(glidePitch({ ...vel, y: -4 }, 67, 67), -12);
});
