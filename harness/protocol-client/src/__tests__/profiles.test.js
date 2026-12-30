const test = require('node:test');
const assert = require('node:assert/strict');
const { GAME_PROFILES, actionProfile, runProfileTick, supportedGameProfiles } = require('../profiles');

test('every matrix game has a data driven profile and mechanism contract', () => {
  assert.equal(supportedGameProfiles().length, 23);
  for (const profile of Object.values(GAME_PROFILES)) {
    assert.ok(profile.cadenceMs > 0);
    assert.ok(profile.mechanism);
    assert.ok(profile.interaction);
    assert.ok(profile.contract);
    assert.deepEqual(profile.actions, profile.contract.actions);
  }
});

test('voting profile clicks an observed window once', () => {
  const writes = [];
  const client = { write: (name, params) => writes.push({ name, params }) };
  const ctx = {
    client, index: 0, step: 1, phase: 'VOTING', window: { windowId: 2, stateId: 3 },
    voteSlot: 12, voteSent: false, position: { x: 0, y: 0, z: 0, yaw: 0, pitch: 0 },
    origin: { x: 0, y: 0, z: 0 }, nextSequence: () => 1, nearestEntity: () => null,
    record: () => {},
  };
  runProfileTick(actionProfile({ action: 'game', game: 'tntrun' }), ctx);
  assert.equal(writes[0].name, 'window_click');
  assert.equal(writes[0].params.slot, 12);
});

test('block-interaction profiles use an observed preparation block', () => {
  const writes = [];
  const client = { write: (name, params) => writes.push({ name, params }) };
  const context = {
    client, index: 0, step: 20, phase: 'PREPARATION', window: { windowId: 4, stateId: 8 },
    menuSlot: 7, menuSent: false, position: { x: 0, y: 0, z: 0, yaw: 0, pitch: 0 },
    origin: { x: 0, y: 0, z: 0 }, targetBlock: { x: 2, y: 64, z: 2 },
    nextSequence: () => 1, nearestEntity: () => null,
    record: () => {},
  };
  const profile = actionProfile({ action: 'game', game: 'battlebox' });
  assert.equal(runProfileTick(profile, context), 1);
  assert.equal(writes[0].name, 'block_place');
  assert.deepEqual(writes[0].params.hitResult.location, { x: 2, y: 64, z: 2 });
  assert.equal(runProfileTick(profile, context), 1);
  assert.equal(writes.filter(packet => packet.name === 'block_place').length, 2);
});

test('all game profiles emit protocol-valid progress actions', () => {
  const protocol = require('@wp2508/minecraft-protocol');
  const serializer = protocol.createSerializer({ state: 'play', isServer: false, version: '26.3' });
  for (const game of supportedGameProfiles()) {
    const writes = [];
    const client = { write: (name, params) => {
      serializer.createPacketBuffer({ name, params });
      writes.push(name);
    } };
    const profile = actionProfile({ action: 'game', game });
    const context = {
      client, index: 0, step: 20, phase: 'PROGRESS', entityId: 1,
      hotbar: [null, null, { name: 'structure_void' }, null, { name: 'barrier' }], entities: new Map(),
      tick: 20, memory: {}, walkingHeading: angle => ({ angle }), fleeFrom: (_, angle) => ({ angle }), navigate(goal) { return { angle: Math.atan2(goal.z - this.position.z, goal.x - this.position.x) }; },
      position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, origin: { x: 0, y: 64, z: 0 },
      nextSequence: () => 2, nearestEntity: () => 3, record: () => {},
    };
    if (game === 'iamnotarobot') {
      assert.equal(runProfileTick(profile, context), 0, 'world mutation is disabled');
      continue; // The scenario test supplies the round board, terrain and issued tool.
    }
    if (game === 'frostbite-conquest') {
      context.entities.set(4, { entityId: 4, type: 'text_display', text: '北岸油井 C 空闲', x: 10, y: 67.8, z: 0 });
    }
    if (game === 'sulfursoccer') context.hotbar[8] = { name: 'ender_pearl' };
    if (game === 'parkourtag') context.hotbar[0] = { name: 'feather' };
    if (game === 'dodgebolt') Object.assign(context, { hotbar: [{ name: 'bow' }],
      heldSlot: 0, inventory: { 36: { name: 'arrow' } }, entityLocation: () => context.position });
    context.heldSlot = 0;
    assert.ok(runProfileTick(profile, context) > 0, game);
    assert.ok(writes.length > 0, game);
  }
});

test('game profiles map their mechanism to the server event input', () => {
  assert.ok(actionProfile({ action: 'game', game: 'lasershowdown' }).actions.includes('swing'));
  assert.ok(actionProfile({ action: 'game', game: 'laserbox' }).actions.includes('swing'));
  assert.ok(actionProfile({ action: 'game', game: 'sulfursoccer' }).actions.includes('attack'));
  assert.ok(!actionProfile({ action: 'game', game: 'dodgebolt' }).actions.includes('attack'));
  assert.ok(!actionProfile({ action: 'game', game: 'riptide' }).actions.includes('use-item'));
});

function harness(game, options = {}) {
  const writes = [];
  const records = [];
  let sequence = 0;
  const ctx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    index: 0, memory: options.memory || {}, tick: options.tick ?? 20,
    entities: options.entities || new Map(), inventory: options.inventory || {}, walkingHeading: angle => ({ angle }), fleeFrom: (_, angle) => ({ angle }), navigate(goal) { return { angle: Math.atan2(goal.z - this.position.z, goal.x - this.position.x) }; },
    step: options.step ?? 20,
    phase: options.phase || 'PROGRESS',
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    origin: { x: 0, y: 64, z: 0 },
    entityId: 1,
    nextSequence: () => sequence++,
    nearestEntity: options.nearestEntity || (() => null),
    entityLocation: options.entityLocation,
    targetBlock: options.targetBlock,
    recentBlocks: options.recentBlocks,
    allowWorldMutation: options.allowWorldMutation === true,
    hotbar: options.hotbar,
    legColor: options.legColor,
    heldSlot: options.heldSlot ?? 0,
    selectHeldSlot: slot => { writes.push({ name: 'held_item_slot', params: { slotId: slot } }); return true; },
    record: (kind, value) => records.push([kind, value]),
  };
  const emitted = runProfileTick(actionProfile({ action: 'game', game }), ctx);
  return {
    emitted,
    writes,
    names: writes.map(write => write.name),
    mechanisms: records.filter(([kind]) => kind === 'mechanismPackets').map(([, value]) => value),
  };
}

test('minehunt only cycles an observed compass and selects its actual slot', () => {
  const tracked = harness('minehunt', { hotbar: [null, null, { name: 'compass' }] });
  assert.ok(tracked.names.includes('use_item'));
  assert.equal(tracked.writes.find(write => write.name === 'held_item_slot').params.slotId, 2);
  const missing = harness('minehunt', { hotbar: [{ name: 'stone' }] });
  assert.equal(missing.names.includes('use_item'), false);
});

const WEAPON_HOTBAR = [
  { name: 'stone' }, { name: 'diamond_sword' }, null, null, null, null, null, null, null,
];
const near = () => ({ x: 1, y: 64, z: 0 });
const far = () => ({ x: 20, y: 64, z: 0 });

test('battlebox equips, aims and attacks only when the target is in melee reach', () => {
  const close = harness('battlebox', {
    nearestEntity: () => 7, entityLocation: near, hotbar: WEAPON_HOTBAR,
  });
  assert.ok(close.names.includes('held_item_slot'), 'selects a real weapon slot');
  assert.equal(close.writes.find(write => write.name === 'held_item_slot').params.slotId, 1);
  assert.ok(close.names.includes('look'), 'aims at the target');
  assert.ok(close.names.includes('attack'), 'attacks in reach');
  assert.ok(close.mechanisms.includes('weapon-combat'));

  const distant = harness('battlebox', {
    nearestEntity: () => 7, entityLocation: far, hotbar: WEAPON_HOTBAR,
  });
  assert.ok(!distant.names.includes('attack'), 'does not swing at an out-of-reach target');
  assert.ok(distant.names.includes('look'), 'still tracks the far target');
  assert.ok(distant.names.includes('entity_action'), 'sprints toward the fight');
});

test('battlebox still works when the server has not sent an inventory', () => {
  const result = harness('battlebox', { nearestEntity: () => 7, entityLocation: near });
  assert.ok(result.names.includes('attack'));
  assert.ok(!result.names.includes('held_item_slot'));
});

test('dodgebolt draws the bow and never sends a melee attack', () => {
  const memory = {};
  const options = { nearestEntity: () => 7, entityLocation: near, memory,
    hotbar: [{ name: 'bow' }], inventory: { 37: { name: 'arrow' } } };
  const result = harness('dodgebolt', options);
  assert.ok(result.names.includes('use_item'), 'begins drawing');
  assert.ok(!harness('dodgebolt', { ...options, tick: 30 }).names.includes('block_dig'));
  const shot = harness('dodgebolt', { ...options, tick: 40 }).writes.find(p => p.name === 'block_dig');
  assert.equal(shot.params.status, 6, 'releases the charged bow');
  assert.ok(result.names.includes('look'), 'aims before shooting');
  assert.ok(!result.names.includes('attack'), 'dodgebolt has no melee attack');
});

test('conquest draws an ice bow and separately fires a fully drawn rescue crossbow', () => {
  for (const [weapon, chargeTicks] of [['bow', 14], ['crossbow', 30]]) {
    const ally = weapon === 'crossbow';
    const target = { type: 'player', entityId: 4, x: 3, y: 64, z: 0,
      helmet: ally ? 'ice' : 'leather_helmet', legColor: ally ? 1 : 2 };
    const options = { memory: {}, hotbar: [{ name: weapon }], legColor: 1,
      entities: new Map([[4, target]]) };
    const input = tick => harness('frostbite-conquest', { ...options, tick })
      .names.filter(name => name === 'use_item' || name === 'block_dig');
    assert.deepEqual(input(0), ['use_item']);
    assert.deepEqual(input(chargeTicks - 1), []);
    assert.deepEqual(input(chargeTicks), ally ? ['block_dig', 'use_item'] : ['block_dig']);
  }
});

test('conquest spawnfire placement respects harbor spans and capture radii', () => {
  const { canPlaceSpawnfire } = require('../profiles/frostbite-conquest');
  const origin = { x: 0, y: 20, z: -40 };
  const works = {
    'water-y': 19.5,
    bridges: [{ min: { x: -20, z: 0 }, max: { x: -15, z: 5 } }],
    gangways: [{ min: { x: 15, z: 0 }, max: { x: 18, z: 5 } }],
  };
  const at = (x, z, sites = [], y = 20) => canPlaceSpawnfire({ position: { x, y, z }, origin }, sites, works);
  assert.equal(at(-17, 3), false, 'inner bridge');
  assert.equal(at(-20.5, 7.5), false, 'negative bridge landing');
  assert.equal(at(17, 3), false, 'gangway');
  assert.equal(at(0, 0), true, 'open ground');
  assert.equal(at(0, 0, [], 19), false, 'below water');
  const onshore = { text: '北岸油井 C 空闲', x: 0, z: 0 };
  assert.equal(at(0, 15, [onshore]), false);
  assert.equal(at(0, 16, [onshore]), true);
  const core = { text: '破冰船左舷核心 空闲', x: 0, z: 0 };
  assert.equal(at(0, 18, [core]), false);
  assert.equal(at(0, 19, [core]), true);
});

test('conquest patrol follows the configured objectives nearest to spawn', () => {
  const { nextPatrolGoal } = require('../profiles/frostbite-conquest');
  const ctx = { position: { x: 200, z: -300 }, memory: {} };
  const points = [{ x: 240, z: -300 }, { x: 220, z: -300 }];
  assert.equal(nextPatrolGoal(ctx, points).x, 220);
  ctx.origin = ctx.position;
  ctx.position = points[1];
  assert.equal(nextPatrolGoal(ctx, points).x, 240);
});

test('conquest handles harbor markers, 2-slot kit, ice pick shatter and crawl warp', () => {
  // 1. Prefers open sample hardpoint over ▶ preview marker.
  const markers = new Map([
    [10, { entityId: 10, type: 'text_display', text: '▶ 北岸油井 A', x: 4, y: 73.6, z: 0 }],
    [11, { entityId: 11, type: 'text_display', text: '北岸油井 C 空闲', x: 0, y: 73.6, z: 12 }],
  ]);
  const moveRes = harness('frostbite-conquest', { entities: markers, hotbar: [null, null] });
  const posLook = moveRes.writes.find(w => w.name === 'position_look');
  assert.ok(posLook && posLook.params.z > 0.1, 'navigates toward open site instead of preview');
  assert.ok(moveRes.mechanisms.includes('capture-point'));

  // 2. Fires pre-charged Slot 1 HOT_SHOT crossbow immediately without a 30-tick draw.
  const frozenAlly = { type: 'player', entityId: 5, x: 8, y: 64, z: 0, helmet: 'ice', legColor: 1 };
  const chargedCrossbow = {
    name: 'crossbow',
    components: [{ type: 'charged_projectiles', data: [{ itemId: 1, itemCount: 1 }] }],
  };
  const hotShot = harness('frostbite-conquest', {
    hotbar: [null, chargedCrossbow],
    legColor: 1,
    entities: new Map([[5, frozenAlly]]),
  });
  assert.equal(hotShot.writes.find(w => w.name === 'held_item_slot')?.params.slotId, 1);
  assert.ok(hotShot.names.includes('use_item'));
  assert.ok(hotShot.mechanisms.includes('team-item'));

  // 3. Deploys SNOWMAN (Slot 0 snow_block) when standing inside an open hardpoint ring.
  const insideSite = new Map([
    [12, { entityId: 12, type: 'text_display', text: '破冰船左舷核心 空闲', x: 1, y: 67.6, z: 1 }],
  ]);
  const snowman = harness('frostbite-conquest', {
    hotbar: [{ name: 'snow_block' }, null],
    entities: insideSite,
  });
  assert.ok(snowman.names.includes('use_item'));
  assert.ok(snowman.mechanisms.includes('team-item'));

  // 4. Holds ICE_PICK (iron_axe) for 24 ticks to shatter a frozen enemy in melee reach.
  const memory = {};
  const downedEnemy = { type: 'player', entityId: 6, x: 2, y: 64, z: 0, helmet: 'ice', legColor: 2 };
  const chargeStart = harness('frostbite-conquest', {
    memory, tick: 0, heldSlot: 0, hotbar: [{ name: 'iron_axe' }, null],
    legColor: 1, entities: new Map([[6, downedEnemy]]),
  });
  assert.ok(!chargeStart.names.includes('attack'), 'waits for 24-tick ice pick charge before shattering');
  const shatter = harness('frostbite-conquest', {
    memory, tick: 24, heldSlot: 0, hotbar: [{ name: 'iron_axe' }, null],
    legColor: 1, entities: new Map([[6, downedEnemy]]),
  });
  assert.ok(shatter.names.includes('attack'), 'shatters frozen enemy once charged');
  assert.ok(shatter.mechanisms.includes('freeze-cycle'));

  // 5. Uses Slot 1 SPAWNFIRE_RETURN (magma_cream) to self-warp while wearing an ice helmet.
  const selfWarp = harness('frostbite-conquest', {
    inventory: { 5: { name: 'ice' } },
    hotbar: [null, { name: 'magma_cream' }],
    heldSlot: 0,
  });
  assert.equal(selfWarp.writes.find(w => w.name === 'held_item_slot')?.params.slotId, 1);
  assert.ok(selfWarp.names.includes('use_item'));
  assert.ok(selfWarp.mechanisms.includes('team-rescue'));
});

test('buildmart digs and places only with world mutation enabled', () => {
  const targetBlock = { x: 1, y: 64, z: 1 };
  const dig = harness('buildmart', { targetBlock, allowWorldMutation: true, step: 20 });
  assert.ok(dig.names.includes('block_dig'), 'harvests the observed material block');
  const place = harness('buildmart', { targetBlock, allowWorldMutation: true, step: 21 });
  assert.ok(place.names.includes('block_place'), 'places a matching block');
  assert.ok(dig.mechanisms.includes('collect-place-submit'));

  const readOnly = harness('buildmart', { targetBlock, allowWorldMutation: false });
  assert.ok(!readOnly.names.includes('block_dig'));
  assert.ok(!readOnly.names.includes('block_place'), 'never mutates the world when not allowed');
  assert.ok(readOnly.names.includes('position'), 'falls back to moving');
});

test('buildmart harvests the nearest reachable observed block', () => {
  const result = harness('buildmart', {
    targetBlock: { x: 20, y: 64, z: 20 },
    recentBlocks: [{ x: 12, y: 64, z: 0 }, { x: 1, y: 64, z: 1 }],
    allowWorldMutation: true,
    step: 20,
  });
  const dig = result.writes.find(write => write.name === 'block_dig');
  assert.ok(dig, 'digs an observed block');
  assert.deepEqual(dig.params.location, { x: 1, y: 64, z: 1 }, 'picks the nearest block inside reach');
});

test('sulfursoccer only targets the sulfur cube and kicks it in reach', () => {
  let allowedTypes;
  const close = harness('sulfursoccer', {
    nearestEntity: (_distance, allowed) => { allowedTypes = allowed; return 9; },
    entityLocation: near,
  });
  assert.deepEqual(allowedTypes, ['sulfur_cube']);
  assert.ok(close.names.includes('attack'), 'kicks the ball');
  assert.ok(close.mechanisms.includes('kick-pearl-score'));

  const distant = harness('sulfursoccer', {
    hotbar: [{ name: 'ender_pearl' }],
    nearestEntity: () => 9, entityLocation: far,
  });
  assert.ok(!distant.names.includes('attack'), 'does not kick from out of reach');
  assert.ok(distant.names.includes('position_look'), 'runs toward the ball');
});

test('laser games aim, fire with a swing and use the ability item', () => {
  for (const game of ['lasershowdown', 'laserbox']) {
    const result = harness(game, { nearestEntity: () => 7, entityLocation: near, step: 20 });
    assert.ok(result.names.includes('look'), game);
    assert.ok(result.names.includes('punch'), `${game} fires with a swing`);
    assert.ok(result.names.includes('use_item'), `${game} uses its ability item`);
    assert.ok(result.mechanisms.length > 0, game);
  }
});

test('bingo chooses entity interaction, block digging or roaming from server state', () => {
  const entity = harness('bingo', { nearestEntity: () => 9, entityLocation: near });
  assert.ok(entity.names.includes('use_entity'));

  const block = harness('bingo', {
    targetBlock: { x: 1, y: 64, z: 1 }, allowWorldMutation: true,
  });
  assert.ok(block.names.includes('block_dig'));

  const roam = harness('bingo', {});
  assert.ok(roam.names.includes('position'), 'roams when nothing is nearby');
  assert.ok(roam.mechanisms.includes('task-progress'));
});

test('nearby teammates and persistent blocks cannot starve Bingo movement', () => {
  for (const options of [
    { nearestEntity: () => 9, entityLocation: near },
    { targetBlock: { x: 1, y: 64, z: 1 }, allowWorldMutation: true },
  ]) {
    const actions = Array.from({ length: 8 }, (_, i) => harness('bingo', { ...options, step: i + 1 }));
    assert.ok(actions.some(action => action.names.includes('position') && action.writes[0].params.x > 0));
    assert.ok(actions.some(action => action.names.includes('use_item')));
    assert.ok(actions.some(action => action.names.includes(options.targetBlock ? 'block_dig' : 'use_entity')));
    assert.ok(actions.every(action => action.writes.length === action.emitted));
  }
  const far = harness('bingo', { allowWorldMutation: true, targetBlock: { x: 20, y: 64, z: 1 } });
  assert.deepEqual(far.names, ['position']);
});

test('movement games run, sprint and jump on their configured cadence', () => {
  const result = harness('tntrun', { step: 12 });
  assert.ok(result.names.includes('position_look'), 'moves');
  assert.ok(result.names.includes('entity_action'), 'sprints');
  assert.ok(result.names.includes('player_input'), 'jumps on cadence');
  assert.ok(result.mechanisms.includes('floor-break'));
});

test('parkourtag chases a distant runner and tags at close range', () => {
  const options = pos => ({ entities: new Map([[7, { entityId: 7, type: 'player', hand: 'ender_eye', ...pos() }]]),
    hotbar: [{ name: 'feather' }], nearestEntity: () => 7, entityLocation: pos });
  const chase = harness('parkourtag', options(far));
  assert.ok(chase.names.includes('position_look'), 'moves toward the target');
  const tag = harness('parkourtag', options(near));
  assert.ok(tag.names.includes('attack'), 'tags the runner at close range');
});

test('dodgebolt looks across the court past nearby players and yields a contested token', () => {
  const players = new Map([
    [2, { type: 'player', x: 1, y: 64, z: 0 }],
    [3, { type: 'player', x: 0, y: 64, z: 12 }],
  ]);
  const options = { entities: players, nearestEntity: () => 2, entityLocation: () => players.get(2),
    hotbar: [{ name: 'bow' }], inventory: { 37: { name: 'arrow' } } };
  const shot = harness('dodgebolt', options);
  assert.ok(Math.abs(shot.writes.find(p => p.name === 'look').params.yaw) < 1);
  players.set(4, { type: 'item', displayItem: 'arrow', x: 1.2, y: 64, z: 0 });
  assert.ok(!harness('dodgebolt', { ...options, inventory: {} }).names.includes('position_look'));
});

test('dragon egg profile targets visible objectives instead of a teammate at spawn', () => {
  const memory = {};
  const options = { memory, hotbar: [{ name: 'bow' }],
    nearestEntity: (_, types) => types?.includes('end_crystal') ? 8 : 5,
    entityLocation: id => id === 8 ? { x: 0, y: 72, z: 36 } : near() };
  const first = harness('dragoneggcarnival', options);
  assert.ok(first.names.includes('use_item'));
  assert.ok(!first.names.includes('use_entity'));
  assert.equal(harness('dragoneggcarnival', { ...options, tick: 42 }).writes
    .find(p => p.name === 'block_dig').params.status, 6);
});

test('soccer keeper picks one barrier for the attempt and does not chase or kick', () => {
  const memory = {};
  const hotbar = ['gray', 'lime', 'gray'].map(c => ({ name: c + '_stained_glass_pane' }));
  const attempt = tick => harness('sulfursoccer', { memory, hotbar, heldSlot: 1, tick });
  assert.deepEqual(attempt(40).names, ['held_item_slot']);
  assert.equal(attempt(65).writes[0].params.slotId, 2);
  harness('sulfursoccer', { memory, hotbar: [] });
  assert.equal(attempt(65).writes[0].params.slotId, 0);
});

test('soccer players waiting off the pitch for a penalty do not fight the server anchor', () => {
  assert.deepEqual(harness('sulfursoccer', { hotbar: [] }).names, []);
  assert.ok(harness('sulfursoccer', { hotbar: [{ name: 'ender_pearl' }] }).names.includes('position'));
});

test('a penalty shooter does not follow the struck ball past the isolation line', () => {
  const options = { hotbar: [], nearestEntity: () => 2, entityLocation: () => ({ x: 0, y: 64, z: 5 }) };
  assert.deepEqual(harness('sulfursoccer', options).names, []);
});

test('penalty shooters aim below eye height to lift the cube without crossing the line', () => {
  const shot = harness('sulfursoccer', { hotbar:[], nearestEntity:()=>2, entityLocation:()=>({x:0,y:64,z:2}) });
  const pitch = shot.writes.find(p => p.name === 'look').params.pitch;
  assert.ok(pitch > 20 && pitch < 40);
  assert.ok(shot.names.includes('attack'));
  assert.ok(!shot.names.includes('position_look'));
});
