const test = require('node:test');
const assert = require('node:assert/strict');
const { playRiptide, parseMathAnswerSide } = require('../profiles/movement');
const { TIER_TURN_LIMITS } = require('../movement');
const { runner, solid, air } = require('./support/course');

function color(skillTier, id = 0) {
  const ctx = runner(p => p.y !== 63 ? air : solid(p.x >= 2 ? 'copper_block' : 'stone'));
  ctx.skillTier = skillTier;
  ctx.botId = 'player' + id;
  ctx.hotbar = Array(9).fill({ name: 'copper_block', itemCount: 64 });
  return ctx;
}
const play = ctx => playRiptide(ctx, { mechanism: 'raft-stage' });

test('one 17x17 scan per color cue, fixed probes detect a changed floor without movement retriggers', () => {
  const ctx = color('PRO');
  let reads = 0, changed = false;
  const get = ctx.client.getBlock;
  ctx.client.getBlock = p => { reads++; return changed && p.x === 0 ? solid('dirt') : get(p); };
  play(ctx);
  const first = ctx.memory.cue;
  assert.ok(reads >= 289);
  assert.equal(ctx.writes.length, 0);
  for (ctx.tick = 1; ctx.tick < 20; ctx.tick++) {
    ctx.client.player.pos.x += 0.05;
    play(ctx);
  }
  assert.ok(reads < 20 * 289 * 0.15);
  assert.equal(ctx.memory.cue, first);
  assert.ok(ctx.writes.some(w => w.name === 'position_look' && w.tick >= first.delay));
  changed = true;
  play(ctx);
  assert.notEqual(ctx.memory.cue, first);
  assert.equal(ctx.memory.cue.start, 20);
});

test('deterministic tier ranges, top-K and jitter spread 64 bots without tick-zero actions', () => {
  assert.equal(TIER_TURN_LIMITS.PRO, 32);
  for (const [name, min, max, k, radius] of [['CASUAL',11,16,6,0.28],['STANDARD',8,13,4,0.24],
    ['COMPETITIVE',5,9,3,0.20],['PRO',4,6,2,0.16]]) {
    const positions = new Set(), delays = new Set(), tiles = new Set();
    for (let i = 0; i < 64; i++) {
      const ctx = color(name, i);
      play(ctx);
      const { goal, delay, tiles: ranked } = ctx.memory.cue;
      assert.equal(ctx.writes.length, 0);
      assert.ok(delay >= min && delay <= max);
      const index = ranked.findIndex(({ tile }) => Math.max(Math.abs(tile.x - goal.x), Math.abs(tile.z - goal.z)) <= radius);
      assert.ok(index >= 0 && index < k);
      positions.add(goal.toString());
      delays.add(delay);
      tiles.add(index);
    }
    assert.equal(positions.size, 64);
    assert.ok(delays.size > 1 && tiles.size > 1);
    const a = color(name), b = color(name);
    play(a);
    play(b);
    assert.deepEqual(a.memory.cue, b.memory.cue);
  }
});

test('subtitle changes restart math thinking, short windows clamp delay and decoys', () => {
  const ctx = runner(p => solid(p.x > 0 ? 'red_concrete' : 'light_blue_concrete'));
  ctx.skillTier = 'CASUAL';
  ctx.lastTitle = '4 + 0 = ?';
  ctx.lastSubtitle = '4 | 3';
  assert.equal(parseMathAnswerSide(ctx.lastTitle, ctx.lastSubtitle), 'red_concrete');
  ctx.remainingWindow = 80;
  play(ctx);
  assert.ok(ctx.memory.cue.delay >= 16);
  assert.ok(ctx.memory.cue.goal.x > 1);
  ctx.tick = 25;
  ctx.remainingWindow = 10;
  ctx.lastSubtitle = '3 | 4';
  play(ctx);
  assert.equal(ctx.memory.cue.start, 25);
  assert.ok(ctx.memory.cue.delay + ctx.memory.cue.hesitate <= 4.2);
  assert.ok(ctx.memory.cue.goal.x < 1);
  assert.equal(ctx.writes.length, 0);
});

test('nearby teammates increase candidate cost and hesitation remains brief', () => {
  let decoys = 0;
  for (let i = 0; i < 64; i++) {
    const ctx = color('CASUAL', i);
    ctx.teammates = () => [{ x: 2.5, z: 0.5 }];
    play(ctx);
    const cue = ctx.memory.cue;
    assert.notEqual(cue.tiles[0].tile.z, 0.5);
    if (!cue.hesitate) continue;
    decoys++;
    ctx.tick = cue.ready;
    play(ctx);
    assert.equal(ctx.writes.at(-1).name, 'look');
    ctx.tick += 3;
    play(ctx);
    assert.ok(ctx.writes.some(w => w.name === 'position_look'));
  }
  assert.ok(decoys > 0 && decoys < 32);
});

test('numbered math titles choose the indicated half of a moving deck', () => {
  const ctx = runner(p => Math.abs(p.x) <= 3 && p.y === 63 ? solid() : air);
  ctx.lastTitle = 'Level 8   7 + 3 = ?';
  ctx.lastSubtitle = '10 | 9';
  ctx.client.player.pos.x = ctx.position.x = -1.5;
  play(ctx);
  assert.ok(ctx.memory.cue.goal.x > 1);
  ctx.tick = 20;
  ctx.position.z += 5;
  play(ctx);
  const movement = ctx.writes.find(w => w.name === 'position_look');
  assert.equal(movement.data.z, ctx.position.z);
  assert.ok(movement.data.x > ctx.position.x);
});
