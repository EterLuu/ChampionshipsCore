// A tiny vanilla-like kitchen for client tests: inventories, stations and guests.
// It checks that the cook's inputs form a workable sequence, not Core's rules.
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const protocol = require('@wp2508/minecraft-protocol');
const data = require('minecraft-data')('26.3');
const Column = require('@wp2508/prismarine-chunk')('26.3');
const { attachClient } = require('../../client');
const { DROPS } = require('../../profiles/feast-recipes');

const id = name => data.itemsByName[name].id;
const item = name => ({ type: 'item', data: id(name) });
const stack = (name, itemCount = 1) => ({ type: 'item_stack',
  data: { itemId: id(name), itemCount, addedComponentCount: 0, removedComponentCount: 0, components: [], removeComponents: [] } });

const RECIPES = [
  { station: 'crafting_table', needs: { packed_ice: 9 }, makes: ['blue_ice', 1] },
  { station: 'crafting_table', needs: { blackstone: 4 }, makes: ['polished_blackstone', 4] },
  { station: 'crafting_table', needs: { polished_blackstone: 4 }, makes: ['polished_blackstone_bricks', 4] },
  { station: 'furnace', needs: { polished_blackstone_bricks: 1 }, makes: ['cracked_polished_blackstone_bricks', 1] },
  { station: 'crafting_table', needs: { poplar_log: 1 }, makes: ['poplar_planks', 4] },
  { station: 'crafting_table', needs: { poplar_planks: 6 }, makes: ['poplar_door', 3] },
];
const CUTS = [['blackstone', 'blackstone_slab', 2], ['blackstone', 'blackstone_wall', 1]];

const WALL = ['oak_log', 'poplar_log', 'clay', 'coal_ore', 'blackstone', 'sand', 'copper_ore'];
const BLOCKS = new Map();
const put = (name, x, y, z) => BLOCKS.set(new Vec3(x, y, z).toString(), name);
WALL.forEach((name, i) => { put(name, i - 3, 64, 5); put('spruce_planks', i - 3, 65, 5); });
// A trim post that repeats a wall block, well away from the wall.
put('blackstone', -14, 64, 5);
put('barrel', 5, 64, 5);
put('barrel', 7, 64, 5);
put('barrel', 9, 64, 5);
for (const [i, name] of ['crafting_table', 'crafting_table', 'furnace', 'stonecutter', 'chest'].entries()) put(name, i * 2 - 4, 64, 0);
const SUPPLIES = { '(5, 64, 5)': [['snowball', 1], ['packed_ice', 1]], '(7, 64, 5)': [['bread', 1]] };

function kitchen(feast, guests) {
  const client = new EventEmitter();
  const serializer = protocol.createSerializer({ state: 'play', isServer: false, version: '26.3' });
  const inventory = new Array(45).fill(null);
  ['netherite_pickaxe', 'netherite_axe', 'netherite_shovel'].forEach((name, i) => { inventory[36 + i] = { name, n: 1 }; });
  const world = { served: [], shelf: [], opened: [], cooking: 0, errors: [] };
  let window = null, cursor = null, ids = 1, stateId = 1, digging = null, clientTick = null;

  const wire = s => s ? { itemCount: s.n, itemId: id(s.name), addedComponentCount: 0, removedComponentCount: 0,
    components: [], removeComponents: [] } : { itemCount: 0 };
  const view = () => window ? [...window.top, ...inventory.slice(9)] : inventory;
  const store = (slot, value) => {
    if (value?.n === 0) value = null;
    if (!window) inventory[slot] = value;
    else if (slot < window.top.length) window.top[slot] = value;
    else inventory[slot - window.top.length + 9] = value;
  };
  const sync = () => client.emit('window_items', { windowId: window?.id ?? 0, stateId: ++stateId,
    items: view().map(wire), carriedItem: wire(cursor) });
  const give = (name, n) => {
    for (let slot = 9; slot < 45; slot++) {
      const s = inventory[slot];
      if (s?.name === name && s.n + n <= 64) { s.n += n; return true; }
    }
    const free = [...Array(9).keys()].map(i => i + 36).concat([...Array(27).keys()].map(i => i + 9)).find(i => !inventory[i]);
    if (free === undefined) return false;
    inventory[free] = { name, n };
    return true;
  };
  const open = (pos, name) => {
    const sizes = { barrel: 27, chest: 27, crafting_table: 10, furnace: 3, stonecutter: 2 };
    const top = new Array(sizes[name]).fill(null);
    let title = name;
    if (name === 'barrel') {
      const supply = SUPPLIES[pos];
      if (supply) { supply.forEach(([n, c], i) => { top[i] = { name: n, n: c }; }); title = '补给 · 左键×1'; }
      else if (world.delivery) title = `外卖 W1 · ${world.delivery} ×1`;
      else return;
    }
    window = { id: ++ids, name, top, supply: name === 'barrel' && !!SUPPLIES[pos], shelf: name === 'barrel' && !SUPPLIES[pos] };
    world.opened.push(name);
    client.emit('open_window', { windowId: window.id, inventoryType: 0, windowTitle: { type: 'string', value: title } });
    sync();
  };
  const cook = () => {
    if (window?.name !== 'furnace' || !window.top[0]) return;
    if (++world.cooking % 20) return;
    const recipe = RECIPES.find(r => r.station === 'furnace' && r.needs[window.top[0].name]);
    window.top[0] = window.top[0].n > 1 ? { ...window.top[0], n: window.top[0].n - 1 } : null;
    window.top[2] = { name: recipe.makes[0], n: (window.top[2]?.n ?? 0) + 1 };
    sync();
  };
  const click = ({ slot, mouseButton, mode }) => {
    const target = view()[slot];
    if (window?.supply && slot < 27) {
      if (target) give(target.name, target.n * (mode === 1 ? 16 : mouseButton === 1 ? 4 : 1));
    } else if (mode === 2) {
      const other = inventory[36 + mouseButton];
      inventory[36 + mouseButton] = target;
      inventory[slot] = other;
    } else if (mode === 1 && target) {
      if (window && slot < window.top.length) {
        if (window.name === 'crafting_table' && slot === 0) {
          const sets = Math.min(...window.top.slice(1).filter(Boolean).map(s => s.n));
          give(target.name, target.n * sets);
          window.top.fill(null);
        } else if (window.name === 'stonecutter' && slot === 1) {
          give(target.name, target.n * window.top[0].n);
          window.top.fill(null);
        } else { give(target.name, target.n); window.top[slot] = null; }
      } else {
        const free = window.top.findIndex(s => !s);
        if (free < 0) throw new Error('container is full');
        window.top[free] = target;
        store(slot, null);
        if (window.shelf) { world.shelf.push(target); world.delivery = null; world.shelfTaken(); }
      }
    } else if (mode === 0) {
      if (mouseButton === 0) {
        if (cursor && target?.name === cursor.name) { store(slot, { ...cursor, n: cursor.n + target.n }); cursor = null; }
        else { store(slot, cursor); cursor = target; }
      } else if (cursor && (!target || target.name === cursor.name)) {
        store(slot, { name: cursor.name, n: (target?.n ?? 0) + 1 });
        cursor = cursor.n > 1 ? { ...cursor, n: cursor.n - 1 } : null;
      }
    }
    sync();
  };
  const fill = recipeId => {
    const { needs, makes } = RECIPES[recipeId];
    const cells = Object.entries(needs).flatMap(([name, n]) => new Array(n).fill(name));
    for (const [name, n] of Object.entries(needs))
      if (inventory.reduce((sum, s) => sum + (s?.name === name ? s.n : 0), 0) < n) return sync();
    cells.forEach((name, i) => {
      const s = inventory.find(s => s?.name === name);
      if (--s.n === 0) inventory[inventory.indexOf(s)] = null;
      window.top[i + 1] = { name, n: (window.top[i + 1]?.n ?? 0) + 1 };
    });
    window.top[0] = { name: makes[0], n: makes[1] };
    sync();
  };

  client.state = 'play';
  client.end = () => {};
  client.write = (name, params) => {
    serializer.createPacketBuffer({ name, params });
    if (name === 'block_place') {
      const pos = params.hitResult.location;
      open(new Vec3(pos.x, pos.y, pos.z).toString(), BLOCKS.get(new Vec3(pos.x, pos.y, pos.z).toString()));
    } else if (name === 'window_click') click(params);
    else if (name === 'craft_recipe_request') fill(params.recipeId);
    else if (name === 'enchant_item') {
      const [, makes, n] = CUTS.filter(([input]) => input === window.top[0].name)[params.enchantment];
      window.top[1] = { name: makes, n };
      sync();
    } else if (name === 'close_window') {
      if (cursor || window?.top.some((s, i) => s && window.name === 'crafting_table' && i)) world.errors.push('items left in ' + window.name);
      window = null;
      sync();
    } else if (name === 'block_dig') {
      const block = BLOCKS.get(new Vec3(params.location.x, params.location.y, params.location.z).toString());
      if (params.status === 0) digging = block;
      if (params.status === 2 || params.status === 3) {
        const held = inventory[36 + world.held]?.name;
        const wanted = 'netherite_' + (/_(log|stem)$/.test(block) ? 'axe' : /^(clay|sand|gravel)$/.test(block) ? 'shovel' : 'pickaxe');
        if (digging !== block || held !== wanted) world.errors.push(`dug ${block} with ${held}`);
        const [drop, n = 1] = DROPS[block] ?? [block];
        give(drop, n);
        digging = null;
        sync();
      }
    } else if (name === 'held_item_slot') world.held = params.slotId;
    else if (name === 'use_entity') {
      const guest = guests.find(g => g.entityId === params.target);
      const held = inventory[36 + world.held];
      if (guest.phase === 'ordering') { guest.phase = 'waiting'; rename(guest); }
      else if (guest.phase === 'waiting' && held?.name === guest.wants && held.n >= guest.amount) {
        held.n -= guest.amount;
        if (!held.n) inventory[36 + world.held] = null;
        guest.phase = 'happy';
        world.served.push(guest.wants);
        rename(guest);
        sync();
      } else world.errors.push('wrong dish ' + held?.name);
    }
  };
  world.held = 0;
  const rename = guest => client.emit('entity_metadata', { entityId: guest.entityId, metadata: [{ key: 2, type: 'optional_component',
    value: { type: 'string', value: { ordering: `点餐 ${guest.dish} ×${guest.amount} 8s`,
      waiting: `#${guest.ticket} ${guest.dish} ×${guest.amount} ▮▮▮▮▮`, happy: '满意' }[guest.phase] } }] });
  const label = (entityId, x, text) => {
    client.emit('spawn_entity', { entityId, type: data.entitiesByName.text_display.id, x, y: 65.1, z: 4.9, yaw: 0, pitch: 0 });
    client.emit('entity_metadata', { entityId, metadata: [{ key: 23, type: 'component', value: { type: 'string', value: text } }] });
  };
  world.shelfTaken = () => client.emit('entity_destroy', { entityIds: [900] });

  const timers = { setInterval: f => (clientTick = f), clearInterval() {}, setTimeout: f => (clientTick = f), clearTimeout() {} };
  const state = { active: false, loggedIn: false };
  attachClient(client, { action: 'game', game: 'craftingfeast', allowWorldMutation: true, feast }, 0,
    { count: 1, loggedIn: 0, actionPackets: 0, teleportConfirmations: 0, fatalErrors: [] }, state, timers);
  client.emit('tags', { tags: [{ tagType: 'minecraft:item', tags: [{ tagName: 'minecraft:logs', entries: [id('oak_log')] }] }] });
  client.emit('login', { entityId: 1 });
  client.emit('declare_recipes', { recipes: [], stoneCutterRecipes: CUTS.map(([input, makes, n]) =>
    ({ input: { ids: [id(input)] }, slotDisplay: stack(makes, n) })) });
  client.emit('recipe_book_add', { replace: true, entries: RECIPES.map(({ station, needs, makes }, displayId) => ({ recipe: {
    displayId, display: station === 'furnace'
      ? { type: 'furnace', data: { ingredient: item(Object.keys(needs)[0]), fuel: { type: 'any_fuel' }, result: stack(...makes),
        craftingStation: item('furnace'), duration: 200, experience: 0 } }
      : { type: 'crafting_shapeless', data: { ingredients: Object.entries(needs).flatMap(([name, n]) => new Array(n).fill(item(name))),
        result: stack(...makes), craftingStation: item('crafting_table') } } } })) });
  for (let cx = -2; cx < 2; cx++) for (let cz = -2; cz < 2; cz++) {
    const column = new Column();
    for (let x = 0; x < 16; x++) for (let z = 0; z < 16; z++) column.setBlockStateId(new Vec3(x, 63, z), data.blocksByName.stone.defaultState);
    for (const [key, name] of BLOCKS) {
      const [x, y, z] = key.slice(1, -1).split(',').map(Number);
      if (x >> 4 === cx && z >> 4 === cz) column.setBlockStateId(new Vec3(x & 15, y, z & 15), data.blocksByName[name].defaultState);
    }
    client.emit('map_chunk', { x: cx, z: cz, chunkData: column.dump() });
  }
  client.emit('position', { teleportId: 1, x: 0.5, y: 64, z: 2.5, yaw: 0, pitch: 0, flags: {} });
  label(901, 9.5, '空');
  for (const guest of guests) {
    client.emit('spawn_entity', { entityId: guest.entityId, type: data.entitiesByName.villager.id, x: guest.x, y: 64, z: -6, yaw: 0, pitch: 0 });
    guest.phase = 'ordering';
    rename(guest);
  }
  client.emit('set_title_text', { text: '游戏开始' });
  sync();
  world.deliver = dish => { world.delivery = dish; label(900, 9.5, 'W1'); };
  return { client, world, state, inventory, run(ticks, done = () => false) {
    for (let i = 0; i < ticks && !done(); i++) { cook(); clientTick(); }
  } };
}

module.exports = { kitchen };
