const test = require('node:test');
const assert = require('node:assert/strict');
const { runner, air, solid } = require('./support/course');
const { SquadBlackboard } = require('../squad/blackboard');
const { GAME_PROFILES, runProfileTick } = require('../profiles');

function fixture(game, getBlock) {
  const ctx = runner(getBlock);
  ctx.game = game;
  ctx.allowWorldMutation = true;
  ctx.actions = [];
  const profile = GAME_PROFILES[game];
  ctx.record = (kind, value) => {
    const allowed = kind === 'actionTypes' ? profile.contract.phaseActions : profile.contract.phaseMechanisms;
    assert.ok(allowed[ctx.phase].includes(value), `${game} ${ctx.phase} ${kind} ${value}`);
    if (kind === 'actionTypes') ctx.actions.push(value);
  };
  ctx.play = () => runProfileTick(profile, ctx);
  return ctx;
}

test('Build Mart checks the entire square once in rings, caps reads and reuses a verified portal', () => {
  const reads = new Set();
  let lastRing = 0, cached = false, calls = 0;
  const ctx = fixture('buildmart', pos => {
    calls++;
    if (!cached) {
      assert.ok(!reads.has(pos.toString()));
      reads.add(pos.toString());
      const ring = Math.max(Math.abs(pos.x), Math.abs(pos.z));
      assert.ok(ring >= lastRing);
      lastRing = ring;
    }
    return pos.x === -24 && pos.z === -23 && pos.y === 67 ? solid('nether_portal') : air;
  });
  ctx.competitionMode = true;
  ctx.hotbar[0] = { name: 'diamond_pickaxe' };
  ctx.client.flying = true;
  ctx.squad = { activeRoleIndex: () => ({ role: 3 }), getCallouts: () => new Map([['stone', 1]]) };
  ctx.navigate = (goal, mode) => {
    assert.equal(mode, 'bm-portal-hub');
    assert.deepEqual([goal.x, goal.y, goal.z], [-23.5, 67, -22.5]);
    cached = true;
    return { angle: 0 };
  };
  for (ctx.tick = 0; ctx.tick < 45 && !cached; ctx.tick++) {
    calls = 0;
    ctx.play();
    assert.ok(calls <= 384);
  }
  assert.ok(cached);
  assert.equal(reads.size, 49 * 49 * 6);
  calls = 0;
  ctx.play();
  assert.equal(calls, 1);
});

test('Build Mart ignores unrelated updates unless the client is a noncompetition fixture', () => {
  const ctx = fixture('buildmart');
  ctx.recentBlocks = [ctx.targetBlock = { x: 1, y: 64, z: 0 }];
  for (const [competition, fixture, expected] of [[true, true, false], [false, false, false], [false, true, true]]) {
    ctx.competitionMode = competition;
    ctx.syntheticFixture = fixture;
    ctx.writes.length = 0;
    for (ctx.step = 0; ctx.step < 2; ctx.step++) ctx.play();
    const edits = ctx.writes.filter(p => p.name === 'block_dig' || p.name === 'block_place');
    assert.equal(edits.length, expected ? 2 : 0);
  }
});

test('TNT Run retries equipment until confirmed and throttles flight until the gliding flag arrives', () => {
  const ctx = fixture('tntrun');
  ctx.hotbar[0] = { name: 'elytra' };
  ctx.client.player.onGround = false;
  ctx.client.player.vel.y = -0.5;
  const flights = () => ctx.writes.filter(p => p.data.actionId === 'start_elytra_flying').length;
  for (; ctx.tick < 14; ctx.tick += 2) ctx.play();
  assert.equal(ctx.writes.filter(p => p.name === 'use_item').length, 2);
  assert.equal(ctx.memory.elytraEquipped, false);
  assert.equal(flights(), 0);
  ctx.inventory[6] = ctx.hotbar.shift();
  for (; ctx.tick < 28; ctx.tick += 2) ctx.play();
  assert.equal(ctx.memory.elytraEquipped, true);
  assert.equal(flights(), 2);
  ctx.client.serverGliding = true;
  for (; ctx.tick < 60; ctx.tick += 2) ctx.play();
  assert.equal(flights(), 2);
});

test('Dragon Egg finds an odd gateway and retries after a miss until a server teleport moves the player', () => {
  const ctx = fixture('dragoneggcarnival', p => p.x === 3 && p.z === -1 && p.y === 65 ? solid('end_gateway') : air);
  ctx.teleportSerial = 7;
  ctx.hotbar[0] = { name: 'ender_pearl' };
  ctx.play();
  assert.ok(!ctx.memory.gatewayDone);
  ctx.teleportSerial++;
  for (ctx.tick = 1; ctx.tick < 100; ctx.tick++) {
    ctx.play();
    ctx.position.x = 0.5 + Math.min(5, ctx.tick / 10);
  }
  assert.equal(ctx.writes.filter(p => p.name === 'use_item').length, 1);
  assert.ok(!ctx.memory.gatewayDone);
  ctx.play();
  assert.equal(ctx.writes.filter(p => p.name === 'use_item').length, 2);
  ctx.teleportSerial++;
  ctx.position.x += 40;
  ctx.hotbar = [];
  ctx.play();
  assert.equal(ctx.memory.gatewayDone, true);
});

test('Frostbite claims one reachable crate with space and releases it for a rescue', () => {
  const ctx = fixture('frostbite-conquest');
  ctx.origin.x = ctx.position.x = 90;
  ctx.squad = new SquadBlackboard('team');
  ctx.botId = 'helper';
  ctx.legColor = 3;
  ctx.navigate = () => ({ angle: 0 });
  const crate = (entityId, displayItem, x) => ctx.entities.set(entityId, { entityId, displayItem, type: 'item_display', x: ctx.origin.x + x, y: 65, z: 0 });
  crate(2, 'beacon', 50);
  crate(3, 'gold_block', 10);
  ctx.hotbar = [{ name: 'stone' }, { name: 'stone' }];
  ctx.play();
  assert.equal(ctx.squad.claims.size, 0);
  ctx.hotbar[0] = null;
  ctx.play();
  assert.deepEqual([...ctx.squad.claims.keys()], ['fc:crate:3']);
  crate(2, 'beacon', 7);
  ctx.play();
  assert.deepEqual([...ctx.squad.claims.keys()], ['fc:crate:2']);
  ctx.entities.set(4, { entityId: 4, type: 'player', x: 92, y: 64, z: 0, legColor: 3, helmet: 'ice' });
  ctx.play();
  assert.deepEqual([...ctx.squad.claims.keys()], ['fc:rescue:4']);
});

test('Battle Box wool actions and both laser weapon menus stay within their phase contracts', () => {
  const box = fixture('battlebox');
  box.hotbar[0] = { name: 'red_wool' };
  const wool = { pos: box.client.player.pos.floored(), block: solid('blue_wool') };
  box.memory.woolCenter = { nonOwn: [wool] };
  box.memory.woolScanTick = 0;
  box.play();
  wool.block = air;
  box.play();
  assert.deepEqual(box.actions, ['look', 'block-dig', 'look', 'block-place']);
  for (const game of ['laserbox', 'lasershowdown']) {
    for (const phase of ['PREPARATION', 'PROGRESS']) {
      const ctx = fixture(game);
      ctx.phase = phase;
      ctx.step = 20;
      ctx.window = { windowId: 5, stateId: 1 };
      ctx.play();
      ctx.play();
      assert.deepEqual(ctx.writes.filter(p => p.name === 'window_click').map(p => p.data.slot), [11]);
      assert.deepEqual(ctx.actions, ['menu-select']);
    }
  }
});

test('waiting on reload, cues, keeper selection, order cooldown or a station emits zero actions', () => {
  const laser = fixture('laserbox');
  laser.memory.reloadUntil = 20;
  const raft = fixture('riptide');
  raft.hotbar = Array(2).fill({ name: 'stone', itemCount: 64 });
  const keeper = fixture('sulfursoccer');
  keeper.hotbar = Array(3).fill({ name: 'lime_stained_glass_pane' });
  const guest = fixture('craftingfeast');
  guest.entities.set(2, { entityId: 2, type: 'villager', x: 1, y: 64, z: 1, customName: '点餐 面包 5s' });
  guest.memory.orderReady = 10;
  const kitchen = fixture('craftingfeast');
  kitchen.feast = { dishes: {} };
  const boat = fixture('tgttos');
  boat.memory.boatTick = 8;
  const stalled = fixture('tntrun', () => air);
  stalled.memory.sprinting = true;
  stalled.walkingHeading = () => null;
  const fish = fixture('hotycodydusky');
  fish.hotbar[2] = { name: 'structure_void' };
  fish.hotbar[4] = { name: 'barrier' };
  fish.navigate = () => null;
  for (const ctx of [laser, raft, keeper, guest, kitchen, boat, stalled, fish]) {
    assert.equal(ctx.play(), 0, ctx.game);
    assert.equal(ctx.writes.length, 0);
  }
});
