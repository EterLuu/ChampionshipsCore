process.env.CC_ROBOT_MAP = require.resolve('./support/robot-fixture.yml');
const test = require('node:test');
const assert = require('node:assert/strict');
const { Vec3 } = require('vec3');
const { playIAmNotARobot } = require('../profiles/coop');
const { SquadBlackboard } = require('../squad/blackboard');
const { robot: { course: { park } } } = require('../profiles/venue-maps');

const origin = new Vec3(256, 0, 0);
const air = { name: 'air', shapes: [] };
const stone = { name: 'stone', shapes: [[0, 0, 0, 1, 1, 1]] };
const button = (powered = false, face = 'wall') => ({
  name: 'warped_button', getProperties: () => ({ powered, face, facing: 'north' }), shapes: [],
});

function bot(cells, squad = new SquadBlackboard(), botId = 'a') {
  const pos = origin.offset(9.5, 1, 90.5);
  const writes = [], goals = [];
  const ctx = {
    botId, squad, position: pos, tick: 0, memory: {}, phase: 'PROGRESS', allowWorldMutation: true,
    record() {}, nextSequence: () => 1, navigate: (goal, mode) => { goals.push({ goal, mode }); },
    client: { player: { pos }, getBlock: p => cells.get(p.toString()) ?? air,
      write: (name, packet) => writes.push({ name, ...packet }) },
  };
  const step = () => { ctx.tick++; playIAmNotARobot(ctx, { mechanism: 'joint-excavation' }); };
  return { step, writes, goals, ctx };
}

test('two teammates claim separate unpowered buttons and click the visible outer faces', () => {
  const near = origin.offset(9, 2, 92), other = origin.offset(7, 1, 91);
  const cells = new Map([[near.toString(), button()], [other.toString(), button(false, 'floor')],
    [origin.offset(10, 1, 90).toString(), button(true)]]);
  const squad = new SquadBlackboard();
  const a = bot(cells, squad), b = bot(cells, squad, 'b');
  a.step();
  b.step();
  assert.deepEqual(a.writes.map(p => p.name), ['look', 'block_place']);
  assert.deepEqual(a.writes[1].hitResult.location, near);
  assert.equal(a.writes[1].hitResult.cursorZ, .875);
  assert.deepEqual(b.writes[1].hitResult.location, other);
  assert.equal(b.writes[1].hitResult.cursorY, .125);
  cells.set(near.toString(), button(true));
  cells.set(other.toString(), button(true));
  a.step();
  assert.equal(a.goals.at(-1).mode, 'robot-park-exit');
  assert.ok(a.goals.at(-1).goal.z > park.exit.max.z);
});

test('patrols until a known chunk reveals a button, navigates around obstructions and waits for sight', () => {
  const pos = origin.offset(9, 2, 93);
  const cells = new Map([[pos.minus(origin).toString(), button()], [origin.offset(9, 2, 85).toString(), button()]]);
  const { step, writes, goals } = bot(cells);
  step();
  assert.equal(goals[0].mode, 'robot-park-patrol');
  cells.set(pos.toString(), button());
  const wall = origin.offset(9, 2, 92).toString();
  cells.set(wall, stone);
  for (let i = 0; i < 240 && goals.at(-1).mode === 'robot-park-patrol'; i++) step();
  assert.deepEqual(goals.at(-1).goal, pos);
  assert.equal(writes.some(p => p.name === 'block_place'), false);
  cells.delete(wall);
  step();
  assert.equal(writes.at(-1).name, 'block_place');
});

test('walks through the open plaza gate and approaches a button beyond click reach', () => {
  const pos = origin.offset(9, 2, 95);
  const { ctx, step, goals, writes } = bot(new Map([[pos.toString(), button()]]));
  ctx.position.z = 84.5;
  step();
  assert.equal(goals.at(-1).mode, 'robot-park-entry');
  assert.deepEqual(goals.at(-1).goal, origin.plus(park.spawns[0]));
  ctx.position.z = 90.5;
  for (let i = 0; i < 3; i++) step();
  assert.deepEqual(goals.at(-1).goal, pos);
  assert.equal(writes.some(p => p.name === 'block_place'), false);
  ctx.position.z = 92;
  step();
  assert.equal(writes.at(-1).name, 'block_place');
});
