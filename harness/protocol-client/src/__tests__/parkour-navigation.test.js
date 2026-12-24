const test = require('node:test');
const assert = require('node:assert/strict');
const { Terrain, GroundNavigator, PARKOUR_JUMP_OFFSETS, PathBudgetScheduler } = require('../navigation');
const { playParkourWarrior } = require('../profiles/movement');
const { moveToward } = require('../squad/tactics');
const { runner, physics, solid, air } = require('./support/course');

const from = { x: 0.5, y: 64, z: 0.5 };
function jump(dx, dz, dy, runup = false, obstacle = () => false) {
  const world = { getBlock: p => obstacle(p) || (p.x === dx && p.z === dz && p.y === 63 + dy)
    || (p.y === 63 && !p.z && (!p.x || (runup && p.x === -1))) ? solid() : air };
  const offset = PARKOUR_JUMP_OFFSETS.find(o => o.dx === dx && o.dz === dz);
  return new Terrain(world).jumpEdge(from, offset);
}

test('parkour spans check elevation, runup and all three points on the flight arc', () => {
  for (const span of [2, 3, 4, 5]) {
    for (const dy of [-4, -3, -2, -1, 0, 1, 2])
      assert.equal(!!jump(span, 0, dy), dy >= -3 && dy <= (span <= 3 ? 1 : 4 - span), [span, dy].join('/'));
  }
  assert.equal(jump(5, 0, 0, true).parkourJump, true);
  assert.equal(jump(2, 0, 0).parkourJump, false);
  assert.equal(jump(2, 0, 1).parkourJump, true);
  for (const x of [1, 2, 3]) assert.equal(jump(4, 0, 0, false, p => p.x === x && p.y === 66), null);
  for (const [dx, dz] of [[2, -1], [-2, 2], [1, 3], [-3, -2]]) assert.ok(jump(dx, dz, 0));
});

test('flat terrain keeps eight normal neighbors and consumes no parkour probes', t => {
  const ctx = runner();
  const count = t.mock.method(Terrain.prototype, 'jumpEdge');
  const edges = t.mock.method(Terrain.prototype, 'edge');
  const nav = new GroundNavigator(ctx.client, new PathBudgetScheduler(1));
  nav.heading(ctx.client.player, { ...from, x: 8 }, 'course', 0, { parkour: true });
  assert.equal(count.mock.callCount(), 0);
  assert.equal(edges.mock.callCount(), 8);
});

test('a budgeted cliff expansion tries at most twelve jumps and respects opt-in', t => {
  const ctx = runner(p => p.y === 63 && !p.z && [0, 3].includes(p.x) ? solid() : air);
  const count = t.mock.method(Terrain.prototype, 'jumpEdge');
  const nav = new GroundNavigator(ctx.client, new PathBudgetScheduler(4));
  const goal = { ...from, x: 3.5 };
  assert.equal(nav.heading(ctx.client.player, goal, 'course', 0), null);
  assert.ok(nav.heading(ctx.client.player, goal, 'course', 1, { parkour: true }));
  assert.equal(count.mock.callCount(), 12);
  assert.equal(nav.path[0].span, 3);
});

for (const span of [3, 4, 5]) test('physics lands and stabilizes on an isolated pillar spanning ' + span, t => {
  const ctx = physics(t), w = ctx.client;
  for (let x = 8; x < 16; x++) for (let z = 0; z < 16; z++) {
    if (x !== 7 + span || z !== 8) w.updateBlock({ x, y: 63, z }, 0);
  }
  const target = { ...ctx.position, x: 7.5 + span };
  const phases = new Set();
  for (let i = 0; i < 48; i++) {
    ctx.advance(() => moveToward(ctx, target, 'course', 'checkpoint', { parkour: true, strictNav: true }));
    if (w.navigator.takeoff) phases.add(w.navigator.takeoff.phase);
  }
  for (const phase of ['APPROACH_EDGE', 'SPRINT_TAKEOFF', 'AIR_STEER']) assert.ok(phases.has(phase));
  assert.ok(w.player.onGround);
  assert.equal(Math.floor(ctx.position.x), Math.floor(target.x));
  assert.equal(w.navigator.path.length, 0);
});

test('course follows spawn yaw, advances anchors, widens after a stall and clicks twice eight ticks apart', () => {
  const ctx = runner();
  const run = () => playParkourWarrior(ctx, { mechanism: 'checkpoint' });
  ctx.navigate = (goal, mode, opts) => {
    assert.equal(opts.parkour, true);
    assert.ok(goal.z > ctx.position.z);
    return { angle: Math.PI / 2 };
  };
  run();
  ctx.position.z = 5;
  ctx.recentChat = ['Checkpoint 1'];
  run();
  assert.equal(ctx.memory.course.anchor.z, 5);
  ctx.lastToast = '检查点 2';
  ctx.position.z = 9;
  run();
  assert.equal(ctx.memory.course.anchor.z, 9);
  ctx.position.z = 7;
  ctx.teleportSerial = 2;
  run();
  assert.equal(ctx.memory.course.anchor.z, 7);
  ctx.tick = 120;
  run();
  assert.ok(ctx.memory.course.wide);
  ctx.timerRemaining = 20;
  ctx.hotbar[8] = { name: 'barrier' };
  for (; ctx.tick <= 135; ctx.tick++) run();
  assert.equal(ctx.heldSlot, 8);
  assert.deepEqual(ctx.writes.filter(w => w.name === 'use_item').map(w => w.tick), [120, 128]);
});

test('air steering brakes on short diagonals, raised platforms and three-block drops', t => {
  for (const [dx, dz, dy] of [[2, 1, 0], [3, 2, 0], [2, 0, 1], [3, 0, 1], [2, 0, -3], [3, 0, -3], [5, 0, -1]]) {
    const ctx = physics(t);
    const target = { x: 7.5 + dx, z: 8.5 + dz, y: 64 + dy };
    for (let x = 8; x < 16; x++) for (let z = 0; z < 16; z++)
      ctx.client.updateBlock({ x, y: 63, z }, 0);
    ctx.client.updateBlock({ x: 7 + dx, y: 63 + dy, z: 8 + dz }, 1);
    for (let i = 0; i < 45; i++)
      ctx.advance(() => moveToward(ctx, target, 'course', 'checkpoint', { parkour: true, strictNav: true }));
    assert.ok(ctx.client.player.onGround && ctx.position.y === target.y);
    assert.equal(Math.floor(ctx.position.x), 7 + dx);
    assert.equal(Math.floor(ctx.position.z), 8 + dz);
  }
});

test('the course profile lands sequentially on separated single-block checkpoints', t => {
  const ctx = physics(t);
  const occupied = new Set();
  for (let x = 0; x < 16; x++) for (let z = 0; z < 16; z++) {
    if (![7, 10, 14].includes(x) || z !== 8) ctx.client.updateBlock({ x, y: 63, z }, 0);
  }
  for (let i = 0; i < 65; i++) {
    ctx.advance(() => playParkourWarrior(ctx, { mechanism: 'checkpoint' }));
    if (ctx.client.player.onGround) {
      const x = Math.floor(ctx.position.x);
      if ([7, 10, 14].includes(x)) occupied.add(x);
    }
  }
  assert.deepEqual([...occupied], [7, 10, 14]);
  assert.ok(ctx.client.player.onGround);
});
