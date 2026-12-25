const test = require('node:test');
const assert = require('node:assert/strict');
const { parseMenu } = require('../feast-menu');
const { methods, plan } = require('../profiles/feast-recipes');
const { kitchen } = require('./support/kitchen');

test('the menu maps displayed names to every accepted item', () => {
  const dishes = parseMenu(`requests:
  door:
    name: 杨木门
    material: POPLAR_DOOR
    amount: 3
  clue_1:
    name: "能睡觉 的家具"
    answers:
    - RED_BED
    - BLUE_BED
    points: 100
vip-guests:
  chef:
    name: 御宴主厨
    requests:
      chef_door:
        name: 杨木门
        material: OAK_DOOR
`);
  assert.deepEqual(dishes, { 杨木门: ['poplar_door', 'oak_door'], 能睡觉的家具: ['red_bed', 'blue_bed'] });
});

test('plans use stock, share batches and refuse unreachable dishes', () => {
  const recipes = [
    { kind: 'craft', seconds: 2, needs: [['log']], makes: 'planks', count: 4 },
    { kind: 'craft', seconds: 2, needs: [['planks'], ['planks']], makes: 'stick', count: 4 },
    { kind: 'craft', seconds: 2, needs: [['planks'], ['planks'], ['stick']], makes: 'sword', count: 1 },
    // Reversible pair: must not become a source of itself.
    { kind: 'craft', seconds: 2, needs: [['block']], makes: 'ingot', count: 9 },
    { kind: 'craft', seconds: 2, needs: new Array(9).fill(['ingot']), makes: 'block', count: 1 },
  ];
  const best = methods(recipes, new Map([['log', { block: {}, cost: 1 }]]));
  const sword = plan(best, new Map(), 'sword', 1);
  assert.deepEqual([...sword.takes], [['log', 1]]);
  assert.deepEqual(sword.steps.map(s => [s.recipe.makes, s.batches]), [['planks', 1], ['stick', 1], ['sword', 1]]);
  assert.deepEqual(plan(best, new Map([['sword', 2]]), 'sword', 2).steps, []);
  assert.equal(plan(best, new Map(), 'ingot', 1), null);
});

test('sticks are made before the planks that must stay in stock', () => {
  const recipes = [
    { kind: 'craft', seconds: 2, needs: [['oak_log']], makes: 'oak_planks', count: 4 },
    { kind: 'craft', seconds: 2, needs: [['poplar_log']], makes: 'poplar_planks', count: 4 },
    { kind: 'craft', seconds: 2, needs: [['oak_planks', 'poplar_planks'], ['oak_planks', 'poplar_planks']], makes: 'stick', count: 4 },
    { kind: 'craft', seconds: 2, needs: [...new Array(4).fill(['poplar_planks']), ['stick'], ['stick']], makes: 'poplar_fence', count: 3 },
  ];
  const best = methods(recipes, new Map([['oak_log', { block: {}, cost: 1 }], ['poplar_log', { block: {}, cost: 1 }]]));
  assert.deepEqual(plan(best, new Map(), 'poplar_fence', 1).steps.map(s => s.recipe.makes),
    ['oak_planks', 'stick', 'poplar_planks', 'poplar_fence']);
});

test('ores use the pickaxe and adventure mode is reported instead of digging', () => {
  const f = kitchen({ practice: ['raw_copper'], dishes: {} }, []);
  f.run(1500, () => f.state.feastLog.some(e => e.event === 'made'));
  assert.equal(f.state.feastLog.find(e => e.event === 'harvest')?.block, 'copper_ore', JSON.stringify(f.state.feastLog));
  assert.deepEqual(f.world.errors, []);

  const locked = kitchen({ practice: ['raw_copper'], dishes: {} }, []);
  locked.client.emit('game_state_change', { reason: 'change_game_mode', gameMode: 2 });
  locked.run(1500, () => locked.state.feastLog.some(e => e.event === 'setback'));
  assert.match(locked.state.feastLog.find(e => e.event === 'setback').reason, /adventure mode/);
  assert.equal(locked.state.mechanismPackets.harvest ?? 0, 0);
});

test('a cook gathers, crafts, smelts, cuts, serves guests and fills a shelf', () => {
  const guests = [
    { entityId: 50, x: 0.5, ticket: 1, dish: '蓝冰', wants: 'blue_ice', amount: 1 },
    { entityId: 51, x: 4.5, ticket: 2, dish: '★ 裂纹磨制黑石砖', wants: 'cracked_polished_blackstone_bricks', amount: 2 },
    { entityId: 52, x: -4.5, ticket: 3, dish: '黑石墙', wants: 'blackstone_wall', amount: 1 },
  ];
  const f = kitchen({ practice: ['poplar_door', 'nether_star'], dishes: {
    蓝冰: ['blue_ice'], 裂纹磨制黑石砖: ['cracked_polished_blackstone_bricks'], 黑石墙: ['blackstone_wall'],
    可以吃的烤物: ['cake', 'bread'],
  } }, guests);
  f.run(12000, () => f.world.served.length === 3);
  assert.deepEqual(f.world.served.toSorted(), ['blackstone_wall', 'blue_ice', 'cracked_polished_blackstone_bricks'],
    JSON.stringify(f.state.feastLog.slice(-6), null, 1));
  f.world.deliver('可以吃的烤物');
  f.run(2000, () => f.world.shelf.length === 1);
  assert.equal(f.world.shelf[0]?.name, 'bread');
  f.run(10);
  assert.deepEqual(f.world.errors, []);

  const log = f.state.feastLog;
  assert.deepEqual(log.filter(e => e.event === 'setback').map(e => e.job), ['practice nether_star']);
  assert.equal(log.find(e => e.event === 'made').item, 'poplar_door');
  assert.equal(log.find(e => e.event === 'kitchen').barrels, 2, 'the empty shelf is not a supply barrel');
  for (const key of ['harvest', 'take-supply', 'craft', 'smelt', 'stonecut', 'take-order', 'serve-order', 'fill-delivery'])
    assert.ok(f.state.mechanismPackets[key] > 0, key);
});

test('without a menu the profile only takes orders and never digs', () => {
  const guests = [{ entityId: 50, x: 4.75, ticket: 1, dish: '蓝冰', wants: 'blue_ice', amount: 1 }];
  const f = kitchen(null, guests);
  f.run(400, () => guests[0].phase === 'waiting');
  assert.equal(guests[0].phase, 'waiting');
  assert.equal(f.state.actionTypes['block-dig'], undefined);
});

test('standalone menu resolves edited clues, including multi-answer puzzles', () => {
  const { ZH_DISH_DICTIONARY: menu } = require('../profiles/feast-zh-dictionary');
  assert.deepEqual(menu['会掉燧石的方块'], ['gravel']);
  assert.deepEqual(menu['7根木棍合成'], ['ladder']);
  const best = methods([], new Map([['iron_block', { cost: 1 }]]));
  assert.ok(menu['能搭信标底座的方块'].some(item => plan(best, new Map(), item, 1)));
});

test('headed ticket numbers stay separate from digit-leading clues', () => {
  const { WAITING } = require('../profiles/craftingfeast');
  assert.deepEqual('#12 7根木棍合成 ×1 ▮▮'.match(WAITING).slice(1), ['12', '', '7根木棍合成', '1']);
});

test('an unreachable counter is handed off to a teammate in the same kitchen', () => {
  const { Cook, Crew } = require('../profiles/craftingfeast');
  const guest = { entityId: 42, x: 6, y: 64, z: 2, customName: '点餐 面包 ×1 8s' };
  const ctx = { origin: { x: 0 }, client: { player: { pos: { x: 0, y: 64, z: 0 } } },
    navigate: () => null, entities: new Map([[42, guest]]), feast: { log: [] } };
  const a = new Cook(null, 1), b = new Cook(null, 2);
  a.crew = b.crew = new Crew({ wall: [], barrels: [] }, []);
  a.ctx = b.ctx = ctx;
  const trip = a.greet(guest);
  trip.next();
  assert.equal(b.waitingGuest(), null);
  for (let i = 0; i < 20; i++) trip.next();
  assert.equal(a.waitingGuest(), null);
  assert.equal(b.waitingGuest(), guest);
  assert.equal(ctx.feast.log[0].event, 'counter-handoff');
});

test('a confirmed order cannot be reassigned by a teammate with stale guest metadata', () => {
  const { Cook, Crew } = require('../profiles/craftingfeast');
  const crew = new Crew({ wall: [], barrels: [] }, []);
  const guest = { type: 'villager', entityId: 42, x: 1, customName: '#12 面包 ×1 ▮' };
  const cook = new Cook(null, 1), other = new Cook(null, 2);
  const ctx = { origin: { x: 0 }, entities: new Map([[42, guest]]), record() {},
    client: { write() {} } };
  cook.crew = other.crew = crew;
  cook.ctx = ctx;
  other.ctx = { ...ctx, entities: new Map([[42, { ...guest }]]) };
  other.recipeFor = () => ({ dish: 'bread', seconds: 1 });
  const [order] = other.jobs();
  assert.equal(order.key, '#12');
  cook.prepare = cook.hold = cook.goTo = cook.aim = function* () {};
  cook.count = () => 1;
  const serving = cook.serve({ ...order, guest });
  serving.next();
  guest.customName = '满意';
  cook.count = () => 0;
  assert.ok(serving.next().done);
  assert.deepEqual(other.jobs(), []);
});

test('a cook stranded off the navigation grid steps toward supported floor and replans', () => {
  const { Cook } = require('../profiles/craftingfeast');
  const cook = new Cook(null, 1), writes = [];
  const pos = { x: 0, y: 64, z: 0 };
  cook.ctx = { position: pos, record() {}, navigate: () => null,
    walkingHeading: angle => ({ angle, jump: true }),
    client: { player: { pos, onGround: true }, write: (name, data) => writes.push({ name, data }) } };
  const path = cook.goTo({ x: 2, z: 0 }, p => p.x >= 1, 'wall');
  for (let i = 0; i < 8; i++) path.next();
  assert.ok(writes.some(w => w.name === 'position_look' && w.data.x === 1));
  assert.ok(writes.some(w => w.name === 'player_input' && w.data.inputs.jump));
  pos.x++;
  assert.equal(path.next().value, true);
});
