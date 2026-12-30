process.env.CC_ROBOT_MAP = require.resolve('./support/robot-fixture.yml');
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const { runner, air, solid } = require('./support/course');
const { SquadBlackboard } = require('../squad/blackboard');
const { VerificationPickaxe } = require('../profiles/verification-pickaxe');
const { Cook } = require('../profiles/craftingfeast');
const { GAME_PROFILES, runProfileTick } = require('../profiles');

const stack = (name, itemCount = 1) => ({ name, itemCount });
const windowOf = size => ({ windowId: 3, stateId: 1, revision: 1, items: Array(36 + size).fill(null) });
const play = ctx => runProfileTick(GAME_PROFILES[ctx.game], ctx);

function warehouse() {
  const ctx = runner(() => air);
  ctx.game = 'iamnotarobot';
  ctx.allowWorldMutation = true;
  ctx.botId = 'miner';
  ctx.squad = new SquadBlackboard('miners');
  ctx.squad.publishCallout('robot:warehouse', 'mat:0', 'stone', 'reader', 0);
  ctx.squad.publishCallout('robot:warehouse', 'count:0', 5, 'reader', 0);
  ctx.client.player.pos = new Vec3(4.5, 1, 4.5);
  Object.assign(ctx.position, ctx.client.player.pos);
  return ctx;
}

test('warehouse dispatch keeps one pickaxe job through start, three dig ticks and finish', () => {
  const ctx = warehouse();
  const shelf = new Vec3(5, 1, 7);
  const block = { ...solid(), stateId: 1, diggable: true, digTime: () => 150 };
  const movement = ctx.client;
  movement.getBlock = pos => pos.equals(shelf) ? block : air;
  movement.client = new EventEmitter();
  movement.client.write = movement.write;
  movement.keys = {};
  movement.worldName = 'lane';
  ctx.hotbar[0] = { ...stack('iron_pickaxe'), components: [{ type: 'custom_data', data: {
    value: { PublicBukkitValues: { value: { 'championshipscore:robot_prop': { value: 'WAREHOUSE_PICK/test' } } } },
  } }] };
  ctx.pickaxe = new VerificationPickaxe(movement, ctx, ctx.selectHeldSlot, ctx.nextSequence);
  ctx.pickaxe.workJoint = () => assert.fail('warehouse must not run the Joint solver');
  for (ctx.tick = 0; ctx.tick < 5; ctx.tick++) {
    play(ctx);
    const look = ctx.writes.findLast(p => p.name === 'look').data;
    Object.assign(ctx.position, { yaw: look.yaw, pitch: look.pitch });
  }
  assert.deepEqual(ctx.writes.filter(p => p.name === 'block_dig').map(p => [p.data.status, p.tick]), [[0, 1], [3, 4]]);
  assert.equal(ctx.pickaxe.target, null);
  assert.equal(ctx.pickaxe.mining.active, null);
});

test('warehouse waits for both halves of each [2,3] transfer before publishing done', () => {
  const ctx = warehouse();
  ctx.window = windowOf(27);
  ctx.inventory[9] = stack('stone', 2);
  ctx.inventory[10] = stack('stone', 3);
  const done = () => ctx.squad.getCallout('robot:warehouse', 'done:0', ctx.tick);
  for (const [slot, total] of [[9, 2], [10, 5]]) {
    assert.equal(play(ctx), 1);
    const click = ctx.writes.at(-1);
    assert.equal(click.name, 'window_click');
    assert.equal(click.data.mode, 1);
    assert.equal(click.data.slot, slot + 18);
    ctx.window.revision++;
    ctx.inventory[slot] = null;
    ctx.tick++;
    assert.equal(play(ctx), 0);
    assert.equal(done(), null);
    ctx.window.items[0] = stack('stone', total);
    ctx.window.stateId++;
    ctx.tick++;
  }
  play(ctx);
  assert.equal(done(), true);
  assert.deepEqual(ctx.writes.map(p => p.name), ['window_click', 'window_click', 'close_window']);
});

test('warehouse splits an oversized stack and returns surplus after inspecting a partially filled barrel', () => {
  const ctx = warehouse();
  ctx.window = windowOf(27);
  ctx.window.items[0] = stack('stone', 3);
  ctx.inventory[9] = stack('stone', 6);
  ctx.cursorItem = null;
  for (const [slot, button, carried, total] of [[27, 0, 6, 3], [0, 1, 5, 4], [0, 1, 4, 5], [27, 0, 0, 5]]) {
    assert.equal(play(ctx), 1);
    const click = ctx.writes.at(-1).data;
    assert.deepEqual([click.slot, click.mouseButton, click.mode], [slot, button, 0]);
    ctx.window.items[0] = stack('stone', total);
    ctx.inventory[9] = carried ? null : stack('stone', 4);
    ctx.cursorItem = carried ? stack('stone', carried) : null;
    ctx.window.stateId++;
    ctx.tick++;
    assert.equal(ctx.squad.getCallout('robot:warehouse', 'done:0', ctx.tick), null);
  }
  play(ctx);
  assert.equal(ctx.squad.getCallout('robot:warehouse', 'done:0', ctx.tick), true);
});

for (const game of ['skywars', 'skyblockle']) {
  test(game + ' bounds unacknowledged loot retries and skips items without capacity', () => {
    const ctx = runner();
    ctx.game = game;
    ctx.window = windowOf(27);
    ctx.window.items[1] = stack('iron_sword');
    ctx.window.items[2] = stack('ender_pearl', 8);
    for (let slot = 9; slot <= 44; slot++) ctx.inventory[slot] = stack('stone', 64);
    ctx.inventory[10] = stack('ender_pearl', 12);
    ctx.closeWindow = () => { ctx.window = null; };
    for (ctx.tick = 0; ctx.tick < 40 && ctx.window; ctx.tick += 2) {
      if (ctx.tick === 4) ctx.window.revision++;
      const before = ctx.writes.length;
      assert.equal(play(ctx), ctx.writes.length - before);
    }
    assert.deepEqual(ctx.writes.map(p => [p.name, p.data.slot]), [
      ['window_click', 2], ['window_click', 2], ['close_window', undefined],
    ]);
    ctx.window = windowOf(27);
    ctx.window.items[1] = stack('ender_pearl');
    ctx.inventory[10].itemCount = 16;
    play(ctx);
    assert.equal(ctx.writes.at(-1).name, 'close_window');
    ctx.inventory[10] = null;
    ctx.window = windowOf(27);
    ctx.window.items[0] = stack('iron_sword');
    play(ctx);
    ctx.window.items[0] = stack('bread');
    ctx.window.stateId++;
    play(ctx);
    assert.deepEqual(ctx.writes.slice(-2).map(p => p.data.stateId), [1, 2]);
  });
}

test('cook waits for both slot and cursor despite unrelated updates, then closes a stalled station', () => {
  const ctx = runner();
  ctx.client.client = new EventEmitter();
  ctx.window = windowOf(3);
  ctx.closeWindow = () => { ctx.window = null; };
  ctx.inventory[9] = ctx.window.items[3] = stack('stone', 4);
  ctx.feast = { log: [] };
  const cook = new Cook(null, 1);
  cook.script = cook.insert('stone', 2, 0);
  assert.equal(cook.tick(ctx), 1);
  ctx.window.revision++;
  for (let i = 0; i < 8; i++) assert.equal(cook.tick(ctx), 0);
  ctx.client.client.emit('set_cursor_item', { contents: stack('sand', 4) });
  ctx.inventory[9] = ctx.window.items[3] = null;
  ctx.window.revision++;
  assert.equal(cook.tick(ctx), 0);
  ctx.client.client.emit('set_cursor_item', { contents: stack('stone', 4) });
  assert.equal(cook.tick(ctx), 1);
  ctx.window.items[0] = stack('stone');
  ctx.window.revision++;
  for (let i = 0; i < 21; i++) cook.tick(ctx);
  assert.deepEqual(ctx.writes.map(p => p.name), ['window_click', 'window_click', 'close_window']);
  assert.match(ctx.feast.log.at(-1).reason, /unconfirmed/);
  assert.equal(cook.script, null);
});

test('window 0 swaps require live inventory state and both expected slots', () => {
  const ctx = runner();
  ctx.inventoryStateId = 17;
  ctx.inventory[9] = stack('bread', 2);
  ctx.inventory[44] = stack('sand');
  const cook = new Cook(null, 0);
  cook.script = cook.click(9, 8, 2);
  cook.tick(ctx);
  assert.equal(ctx.writes[0].data.stateId, 17);
  ctx.inventoryStateId++;
  for (let i = 0; i < 10; i++) assert.equal(cook.tick(ctx), 0);
  ctx.inventory[44] = stack('bread', 2);
  cook.tick(ctx);
  assert.ok(cook.script);
  ctx.inventory[9] = stack('sand');
  assert.equal(cook.tick(ctx), 0);
  assert.equal(cook.script, null);
});

test('kitchens survive late reconnects, isolate squads and arenas, and expire on reset, epoch change or END', t => {
  let now = 10;
  t.mock.method(performance, 'now', () => now);
  const squad = new SquadBlackboard('team');
  const feast = { dishes: {} };
  const open = (board, arena = 'one', matchEpoch = 1) => {
    const wall = ['oak_log', 'stone', 'sand', 'clay'];
    const ctx = runner(p => p.y === 64 && p.z === 2 && wall[p.x] ? solid(wall[p.x]) : air);
    Object.assign(ctx, { game: 'craftingfeast', feast, squad: board, arena, matchEpoch, allowWorldMutation: true,
      hotbar: ['netherite_pickaxe', 'netherite_axe', 'netherite_shovel'].map(name => stack(name)) });
    assert.equal(play(ctx), 0);
    assert.ok(ctx.memory.cook.crew);
    return ctx;
  };
  const crew = open(squad).memory.cook.crew;
  now += 90000;
  assert.equal(open(squad).memory.cook.crew, crew);
  assert.notEqual(open(new SquadBlackboard('other')).memory.cook.crew, crew);
  assert.notEqual(open(squad, 'two').memory.cook.crew, crew);
  const next = open(squad, 'one', 2);
  assert.notEqual(next.memory.cook.crew, crew);
  assert.equal(next.memory.cook.kitchens.size, 1);
  squad.resetMatchState();
  const reset = open(squad, 'one', 2);
  assert.notEqual(reset.memory.cook.crew, next.memory.cook.crew);
  reset.phase = 'END';
  play(reset);
  assert.equal(squad.callouts.size, 0);
});

test('an unacknowledged inventory swap closes window 0 and waits for resynchronization', () => {
  const ctx = runner();
  ctx.inventoryStateId = 7;
  ctx.inventory[9] = stack('bread');
  const cook = new Cook(null, 1);
  cook.script = cook.click(9, 8, 2);
  for (let tick = 0; tick < 30; tick++) cook.tick(ctx);
  assert.deepEqual(ctx.writes.map(p => [p.name, p.data.windowId]), [['window_click', 0], ['close_window', 0]]);
  assert.equal(cook.script, null);
  ctx.inventoryStateId++;
  assert.equal(cook.tick(ctx), 0);
  assert.ok(cook.script);
});

test('recipe requests wait for the expected result and ingredients before repeating', () => {
  const ctx = runner();
  ctx.window = windowOf(10);
  const cook = new Cook(null, 1);
  cook.station = function* () { return () => {}; };
  cook.script = cook.craft({ recipe: { id: 7, makes: 'stick', count: 4 }, batches: 2 });
  assert.equal(cook.tick(ctx), 1);
  ctx.window.revision++;
  ctx.window.items[0] = stack('stick', 4);
  for (let tick = 0; tick < 10; tick++) assert.equal(cook.tick(ctx), 0);
  ctx.window.items[1] = stack('oak_planks');
  ctx.window.items[4] = stack('oak_planks');
  assert.equal(cook.tick(ctx), 1);
  assert.deepEqual(ctx.writes.map(p => p.name), ['craft_recipe_request', 'craft_recipe_request']);
});
