const test = require('node:test');
const assert = require('node:assert/strict');
const { playLaser, hasLineOfSight } = require('../profiles/combat');
const { GAME_PROFILES } = require('../profiles');
const { runner, physics, air, solid } = require('./support/course');

function armed(item, ctx = runner()) {
  ctx.hotbar[0] = { name: item };
  ctx.enemy = { entityId: 7, x: ctx.position.x, z: ctx.position.z + 8, y: 64, type: 'player' };
  ctx.enemies = () => ctx.enemy ? [ctx.enemy] : [];
  return ctx;
}
const play = ctx => playLaser(ctx, GAME_PROFILES.lasershowdown);

test('voxel DDA covers negative coordinates, partial blocks, range and two-tick expiry', () => {
  let reads = 0, wall = false;
  const world = { getBlock(p) {
    reads++;
    if (p.x === -2 && p.y === 2 && p.z === -2)
      return wall ? solid() : { shapes: [[0, 0, 0, 1, 0.1, 1]] };
    return air;
  } };
  const start = { x: 0.5, y: 1.8, z: 0.5 }, end = { x: -3.5, y: 3.8, z: -3.5 };
  assert.equal(hasLineOfSight(world, start, end, 5, 0), false);
  assert.equal(reads, 0);
  assert.ok(hasLineOfSight(world, start, end, 7, 0));
  const first = reads;
  assert.ok(first <= 7);
  wall = true;
  assert.ok(hasLineOfSight(world, start, end, 7, 1));
  assert.equal(reads, first);
  assert.equal(hasLineOfSight(world, start, end, 7, 2), false);
  assert.equal(hasLineOfSight({ getBlock: () => null }, start, end, 7), false);
});

test('both laser profiles run every tick, strafe without yaw overwrite and fire after rotation', t => {
  for (const name of ['lasershowdown', 'laserbox']) assert.equal(GAME_PROFILES[name].cadenceMs, 50);
  const ctx = armed('copper_hoe', physics(t, { maxTurnDeg: 24, mouseGcd: 0.15 }));
  ctx.competitionMode = true;
  ctx.enemy.z = 14;
  for (let i = 0; i < 8; i++) ctx.advance(() => play(ctx));
  const shot = ctx.writes.findIndex(w => w.name === 'use_item');
  assert.ok(shot > 0);
  assert.ok(Math.abs(ctx.writes[shot].data.rotation.x) < 15);
  assert.ok(ctx.writes.slice(0, shot).some(w => w.name === 'position_look'));
  assert.ok(ctx.client.keys.left || ctx.client.keys.right);
  assert.equal(ctx.memory.laserState, 'ENGAGING');
});

test('sniper scope, punch, rifle and shotgun obey separate trigger schedules', () => {
  for (const [item, ticks] of [['golden_shovel',[0,5,10,15]], ['copper_hoe',[0,4,8,12,16]], ['diamond_axe',[0,6,12]]]) {
    const ctx = armed(item);
    for (; ctx.tick <= 16; ctx.tick++) {
      play(ctx);
      assert.equal(ctx.writes.at(-1).name, 'position');
      assert.equal(Math.abs(ctx.position.yaw), 0);
      ctx.flush();
    }
    const events = name => ctx.writes.filter(w => w.name === name).map(w => w.tick);
    assert.deepEqual(events('use_item'), ticks);
    assert.deepEqual(events('punch'), item === 'golden_shovel' ? [0,8,16] : []);
    if (item === 'golden_shovel') assert.ok(ctx.client.sneaking);
  }
});

test('continuous fire checks main-hand metadata and releases behind cover before sprinting', () => {
  for (const item of ['iron_spear', 'stone_spear']) {
    const ctx = armed(item);
    for (; ctx.tick < 8; ctx.tick++) {
      ctx.client.useHand = ctx.tick === 0 ? null : ctx.tick < 6 ? 'main' : 'off';
      play(ctx);
      ctx.flush();
    }
    assert.equal(!!ctx.client.sneaking, item === 'stone_spear');
    assert.deepEqual(ctx.writes.filter(w => w.name === 'use_item').map(w => w.tick), [0,6]);
    ctx.client.getBlock = p => p.z === 4 ? solid() : air;
    play(ctx);
    assert.equal(ctx.memory.laserState, 'CLOSING');
    assert.ok(ctx.writes.some(w => w.name === 'block_dig' && w.data.status === 6));
    assert.ok(ctx.writes.some(w => w.data.actionId === 'start_sprinting'));
  }
});

test('long range closing goes straight toward the target or a stable hotspot without shooting', () => {
  const ctx = armed('diamond_axe');
  ctx.enemy.z = 55;
  for (; ctx.tick < 40; ctx.tick++) {
    if (ctx.tick === 20) ctx.enemy = null;
    play(ctx);
    ctx.flush();
  }
  assert.equal(ctx.memory.laserState, 'CLOSING');
  assert.ok(ctx.writes.filter(w => w.name === 'position_look').every(w =>
    Math.abs(w.data.x - ctx.position.x) < 1e-8 && w.data.z > ctx.position.z));
  assert.ok(!ctx.writes.some(w => ['punch','use_item'].includes(w.name)));
});

test('a wither rose in slot 1 means empty: hold the gun, reload once and resume on the first poppy', () => {
  const ctx = armed('copper_hoe');
  ctx.hotbar[1] = { name: 'wither_rose', itemCount: 1 };
  for (; ctx.tick < 20; ctx.tick++) {
    play(ctx);
    ctx.flush();
  }
  assert.ok(!ctx.writes.some(w => ['punch', 'use_item'].includes(w.name)));
  assert.equal(ctx.writes.filter(w => w.name === 'block_dig').length, 1);
  ctx.hotbar[1] = { name: 'poppy', itemCount: 12 };
  play(ctx);
  ctx.flush();
  assert.ok(ctx.writes.some(w => w.name === 'use_item'));
});
