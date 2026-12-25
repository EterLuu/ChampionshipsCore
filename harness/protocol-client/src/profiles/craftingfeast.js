const { Vec3 } = require('vec3');
const packets = require('../packets');
const { cursorItem, matchesStack } = require('./container');
const { BlockMining, visibleFace } = require('../mining');
const { packetText } = require('../phase');
const { plain } = require('../feast-menu');
const { methods, plan, DROPS, WALL_BLOCK } = require('./feast-recipes');
const { ZH_DISH_DICTIONARY } = require('./feast-zh-dictionary');

const TOOLS = ['netherite_pickaxe', 'netherite_axe', 'netherite_shovel'];
const STATIONS = new Set(['crafting_table', 'furnace', 'blast_furnace', 'smoker', 'stonecutter', 'chest']);
// Preserve the ticket separator: "#1 7根木棍合成" must not become ticket 17.
const WAITING = /#\s*(\d+)\s*([★✦]?)\s*(.+?)\s*×\s*(\d+)\s*▮/;
const SHELF = /外卖W(\d+)·(.+)×(\d+)$/;
const PATIENCE_TICKS = 75 * 20;
const VIP_PATIENCE_TICKS = Math.floor(PATIENCE_TICKS * 0.7);
const DEFAULT_FEAST = Object.freeze({ dishes: ZH_DISH_DICTIONARY, practice: [] });
// Each connection counts its own ticks, so the crew shares a wall clock instead.
const clock = () => Math.floor(performance.now() / 50);
const titleOf = window => plain(packetText(window.windowTitle));
const BLOCK_REACH = 4, GUEST_REACH = 2.7;
const ADVENTURE = 2;
const EYE = 1.62;

class Setback extends Error {}

// Cooks of one kitchen talk to each other: who reads which barrel, who owns an order.
class Crew {
  constructor(kitchen, practice) {
    Object.assign(this, kitchen);
    this.sources = new Map();
    this.version = 0;
    this.practice = [...practice];
    this.tickets = new Map();
    this.served = new Set();
    this.shelves = new Map();
    this.busy = new Map();
    this.unread = new Set(this.barrels);
    this.readAttempts = new Map();
    this.unknown = new Set();
    for (const { item, pos, each } of this.wall) this.sources.set(item, { block: pos, each, cost: 1 / each });
    // About one gravel block in ten drops flint instead of itself.
    const gravel = this.sources.get('gravel');
    if (gravel) this.sources.set('flint', { ...gravel, cost: 8 });
  }

  // Owned by seat, so a cook that reconnects does not block its own earlier claims.
  claim(key, cook) {
    if (this.busy.has(key) && this.busy.get(key) !== cook.seat) return false;
    this.busy.set(key, cook.seat);
    return true;
  }

  release(cook) {
    for (const [key, owner] of this.busy) if (owner === cook.seat) this.busy.delete(key);
  }
}

// Squad callouts are cleared by resetMatchState, including same-map restarts.
// Standalone harness clients share the menu object for the duration of a run.
const standalone = new WeakMap();
const CHANNEL = 'feast:kitchens';

function kitchensFor(ctx) {
  const { squad } = ctx;
  const epoch = ctx.matchEpoch ?? squad?.matchEpoch ?? squad?.preparation;
  const owner = squad ?? ctx.feast?.dishes ?? ctx.client;
  let match = squad?.getCallout ? squad.getCallout(CHANNEL, 'match', ctx.tick) : standalone.get(owner);
  if (!match || match.epoch !== epoch) {
    match = { epoch, kitchens: new Map() };
    if (squad?.publishCallout) squad.publishCallout(CHANNEL, 'match', match, ctx.botId, ctx.tick, Infinity);
    else standalone.set(owner, match);
  }
  return match.kitchens;
}

function endKitchen(ctx) {
  if (ctx.squad?.clearCallouts) ctx.squad.clearCallouts(CHANNEL);
  else standalone.delete(ctx.squad ?? ctx.feast?.dishes ?? ctx.client);
  if (ctx.memory) delete ctx.memory.cook;
}

// The resource wall is the vertical layer holding the widest choice of minable
// blocks. Supply barrels stand in the same row; shelves carry a W-number or 空.
function surveyKitchen(world, origin, entities) {
  const layers = new Map(), stations = [], barrels = [];
  const x0 = Math.floor(origin.x), y0 = Math.floor(origin.y), z0 = Math.floor(origin.z);
  for (let x = x0 - 24; x <= x0 + 24; x++) for (let z = z0 - 12; z <= z0 + 12; z++) for (let y = y0; y <= y0 + 2; y++) {
    const pos = new Vec3(x, y, z), block = world.getBlock(pos);
    if (!block) return null;
    if (STATIONS.has(block.name)) stations.push({ name: block.name, pos });
    else if (block.name === 'barrel' && y === y0) barrels.push(pos);
    else if (WALL_BLOCK.test(block.name)) {
      const layer = layers.get(z) ?? layers.set(z, new Map()).get(z);
      layer.set(block.name, [...layer.get(block.name) ?? [], pos]);
    }
  }
  const [z, wall] = [...layers].sort((a, b) => b[1].size - a[1].size)[0] ?? [];
  if (!wall || wall.size < 4) return null;
  // Posts and trim can repeat a wall block. Unique blocks tell where the wall is.
  const unique = [...wall.values()].filter(list => list.length === 1).map(([pos]) => pos.x).sort((a, b) => a - b);
  const middle = unique[Math.floor(unique.length / 2)] ?? x0;
  const texts = [...entities.values()].filter(e => e.type === 'text_display' && e.text);
  const near = pos => texts.some(e => Math.hypot(e.x - pos.x - 0.5, e.z - pos.z - 0.5) < 0.9
    && e.y >= pos.y && e.y <= pos.y + 2.5 && /^(空|W\d+)/.test(plain(e.text)));
  return {
    stations, z,
    wall: [...wall].map(([name, list]) => {
      const pos = list.reduce((a, b) => Math.abs(b.x - middle) < Math.abs(a.x - middle) ? b : a);
      const [item, each = 1] = DROPS[name] ?? [name];
      return { block: name, item, pos, each };
    }),
    barrels: barrels.filter(pos => pos.z === z && !near(pos)),
  };
}

// Any container lists the main inventory (9-35) and then the hotbar (36-44).
const wide = slot => slot - 9;

// One cook. `work` is a script in which every `yield` lasts one client tick.
class Cook {
  constructor(mining, seat) {
    this.mining = mining;
    this.seat = seat;
    this.failed = new Map();
    this.emitted = 0;
  }

  tick(ctx) {
    this.ctx = ctx;
    this.emitted = 0;
    if (this.awaitInventory) {
      if (ctx.inventoryStateId === this.awaitInventory.stateId && !ctx.window) return 0;
      this.awaitInventory = null;
    }
    this.script ??= this.work();
    try {
      if (this.script.next().done) this.script = null;
    } catch (error) {
      this.drop(error);
    }
    return this.emitted;
  }

  drop(error) {
    if (this.mining?.active) this.emitted++;
    this.mining?.cancel();
    if (this.ctx.window) this.shut();
    else if (this.awaitInventory) {
      packets.write(this.ctx.client, 'close_window', { windowId: 0 });
      this.emitted++;
    }
    this.crew?.release(this);
    this.log('setback', { job: this.job?.label, step: this.step, reason: error.message,
      ...(error instanceof Setback ? {} : { bug: error.stack.split('\n').slice(0, 4) }) });
    if (this.job) this.failed.set(this.job.key, (this.failed.get(this.job.key) ?? 0) + 1);
    this.predictedCursor = this.job = this.step = this.script = null;
  }

  log(event, detail) {
    const log = this.ctx.feast?.log;
    if (Array.isArray(log) && log.length < 600) log.push({ tick: clock(), event, ...detail });
  }

  act(action, mechanism) {
    this.emitted++;
    this.ctx.record('actionTypes', action);
    if (mechanism) this.ctx.record('mechanismPackets', mechanism);
  }

  // ---------------------------------------------------------------- waiting

  * pause(ticks) { for (let i = 0; i < ticks; i++) yield; }

  * until(test, ticks) {
    for (let i = 0; i < ticks; i++) {
      if (test()) return true;
      yield;
    }
    return !!test();
  }

  * expect(test, ticks, reason) {
    if (!(yield* this.until(test, ticks))) throw new Setback(reason);
  }

  // -------------------------------------------------------------- inventory

  stock() {
    const stock = new Map();
    for (let slot = 9; slot <= 44; slot++) {
      const stack = this.ctx.inventory[slot];
      if (stack && !TOOLS.includes(stack.name)) stock.set(stack.name, (stock.get(stack.name) ?? 0) + stack.itemCount);
    }
    return stock;
  }

  count(item) { return this.stock().get(item) ?? 0; }

  find(item, amount = 1) {
    let best = -1;
    for (let slot = 44; slot >= 9; slot--) {
      const stack = this.ctx.inventory[slot];
      if (stack?.name !== item || stack.itemCount < amount) continue;
      if (best < 0 || stack.itemCount < this.ctx.inventory[best].itemCount) best = slot;
    }
    return best;
  }

  free() {
    let free = 0;
    for (let slot = 9; slot <= 44; slot++) if (!this.ctx.inventory[slot]) free++;
    return free;
  }

  * click(slot, button = 0, mode = 0, supplyItem = null) {
    const window = this.ctx.window;
    const id = window?.windowId ?? 0;
    const stateId = window?.stateId ?? this.ctx.inventoryStateId;
    const revision = window?.revision;
    const read = () => id ? this.ctx.window?.items?.[slot] : this.ctx.inventory[slot];
    const stack = read(), carried = cursorItem(this.ctx);
    let confirmed;
    if (mode === 2) {
      const other = this.ctx.inventory[36 + button];
      if (!stack) throw new Setback('empty swap source');
      confirmed = () => matchesStack(read(), other, other?.itemCount)
        && matchesStack(this.ctx.inventory[36 + button], stack, stack.itemCount);
    } else if (supplyItem || mode === 1) {
      const item = supplyItem ?? stack?.name;
      if (!item || stack?.name !== item) throw new Setback('unexpected transfer source');
      const before = this.count(item);
      const incoming = slot < this.top();
      const reduced = () => !read() || (read().name === item && read().itemCount < stack.itemCount);
      confirmed = () => incoming ? this.count(item) > before && (supplyItem || reduced())
        : this.count(item) < before && reduced();
    } else {
      // insert() only picks up whole stacks, then places all or one at a time.
      const held = carried === undefined ? this.predictedCursor : carried;
      const amount = held ? (button === 1 ? 1 : held.itemCount) : 0;
      const item = held ?? stack;
      if (!item) throw new Setback('empty transfer');
      const left = held ? held.itemCount - amount : stack.itemCount;
      const placed = held ? (stack?.itemCount ?? 0) + amount : 0;
      confirmed = () => {
        const cursor = cursorItem(this.ctx);
        const observed = cursor !== undefined || this.ctx.client.client?.on;
        return matchesStack(read(), item, placed) && (!observed || matchesStack(cursor, item, left));
      };
      this.predictedCursor = left ? { ...item, itemCount: left } : null;
    }
    if (!packets.clickWindow(this.ctx.client, window ?? { windowId: 0, stateId }, slot, button, mode))
      throw new Setback('invalid window click');
    this.act('submit');
    yield;
    const accepted = yield* this.until(() => {
      const current = this.ctx.window;
      if ((current?.windowId ?? 0) !== id || (id && current !== window)) throw new Setback('station closed');
      const updated = id ? current.revision !== revision || current.stateId !== stateId
        : this.ctx.inventoryStateId !== stateId;
      return (updated || stateId == null || supplyItem) && confirmed();
    }, 20);
    if (!accepted) {
      if (!id) this.awaitInventory = { stateId: this.ctx.inventoryStateId };
      throw new Setback('unconfirmed slot transfer');
    }
  }

  top() { return this.ctx.window.items.length - 36; }

  // Put exactly `amount` of an item into one slot of the open station.
  * insert(item, amount, target) {
    for (let left = amount; left > 0;) {
      const slot = this.find(item);
      if (slot < 0) throw new Setback('missing ' + item);
      const from = this.top() + wide(slot), size = this.ctx.inventory[slot].itemCount;
      yield* this.click(from);
      if (size <= left) {
        yield* this.click(target);
        left -= size;
        continue;
      }
      for (; left > 0; left--) yield* this.click(target, 1);
      yield* this.click(from);
    }
  }

  // Keep the dish in the hand. The issued tools stay on the first three slots.
  * hold(item, amount = 1) {
    let slot = this.find(item, amount);
    if (slot < 0) throw new Setback('nothing to hold: ' + item);
    if (slot < 36) {
      const free = [8, 7, 6, 5, 4, 3].find(i => !this.ctx.hotbar[i]) ?? 8;
      yield* this.click(slot, free, 2);
      slot = 36 + free;
      yield* this.expect(() => this.ctx.hotbar[slot - 36]?.name === item, 10, 'swap refused');
    }
    if (this.ctx.heldSlot !== slot - 36 && this.ctx.selectHeldSlot(slot - 36)) this.emitted++;
    yield;
  }

  // --------------------------------------------------------------- movement

  eye(feet = this.ctx.client.player.pos) { return new Vec3(feet.x, feet.y + EYE, feet.z); }

  * goTo(target, near, label, canHandOff = false) {
    const { client } = this.ctx;
    const approach = { canStand: () => true, canMine: (terrain, node) => near(node) };
    let lost = 0, sprinting = null;
    for (let ticks = 0; ticks < 500; ticks++) {
      if (near(client.player.pos)) return true;
      let way = this.ctx.navigate(target, 'feast-' + label, approach);
      if (way) lost = 0;
      else if (++lost > (canHandOff ? 16 : 60)) break;
      else if (lost >= 8 && client.player.onGround && this.ctx.walkingHeading) {
        // A partial block or the edge of a chair can leave no supported
        // starting cell for A*. Step back onto visible floor and replan.
        const { x, z } = client.player.pos;
        const side = this.seat % 2 ? 1 : -1;
        const angle = Math.atan2(target.z - z, target.x - x) + side * Math.floor(lost / 16) * Math.PI / 2;
        way = this.ctx.walkingHeading(angle, side);
      }
      if (way) {
        const { x, z } = this.ctx.position;
        packets.positionLook(client, { x: x + Math.cos(way.angle), y: this.ctx.position.y, z: z + Math.sin(way.angle),
          yaw: way.angle * 180 / Math.PI - 90, pitch: 0 }, true);
        if (sprinting !== !!way.sprint) {
          packets.sprint(client, this.ctx.entityId, sprinting = !!way.sprint);
          if (sprinting) this.act('sprint');
        }
        if (way.jump) {
          packets.input(client, { jump: true });
          this.act('jump');
        }
        this.act('move');
      }
      yield;
    }
    if (canHandOff) return false;
    throw new Setback('cannot reach ' + label);
  }

  * aim(point) {
    const line = point.minus(this.eye());
    const yaw = -Math.atan2(line.x, line.z) * 180 / Math.PI;
    const pitch = -Math.atan2(line.y, Math.hypot(line.x, line.z)) * 180 / Math.PI;
    packets.look(this.ctx.client, yaw, pitch, true);
    this.act('look');
    yield;
  }

  // ---------------------------------------------------------------- windows

  face(pos) {
    const { client } = this.ctx;
    return visibleFace(client, this.eye(), pos, BLOCK_REACH + 0.5);
  }

  * openBlock(pos, label) {
    if (this.ctx.window) { this.shut(); yield; }
    const near = p => this.eye(p).distanceTo(pos.offset(0.5, 0.5, 0.5)) < BLOCK_REACH
      && !!visibleFace(this.ctx.client, this.eye(p), pos, BLOCK_REACH);
    yield* this.goTo(pos, near, label);
    const hit = this.face(pos);
    if (!hit) throw new Setback('no view of ' + label);
    yield* this.aim(hit.point);
    packets.swing(this.ctx.client);
    this.act('swing');
    packets.interactBlock(this.ctx.client, pos, this.ctx.nextSequence(), hit.face);
    this.act('block-interact');
    yield* this.expect(() => this.ctx.window?.items, 30, 'did not open: ' + label);
    yield;
  }

  shut() {
    packets.write(this.ctx.client, 'close_window', { windowId: this.ctx.window.windowId });
    this.emitted++;
    this.ctx.closeWindow?.();
  }

  * station(name) {
    const exclusive = name !== 'crafting_table' && name !== 'stonecutter' && name !== 'chest';
    const { pos } = this.ctx.client.player;
    const options = this.crew.stations.filter(s => s.name === name).sort((a, b) => a.pos.distanceTo(pos) - b.pos.distanceTo(pos));
    if (!options.length) throw new Setback('kitchen has no ' + name);
    let chosen = options[0];
    if (exclusive)
      yield* this.expect(() => (chosen = options.find(s => this.crew.claim(s.pos.toString(), this))), 600, 'all busy: ' + name);
    yield* this.openBlock(chosen.pos, name);
    return () => {
      if (this.ctx.window) this.shut();
      if (exclusive) this.crew.busy.delete(chosen.pos.toString());
    };
  }

  // -------------------------------------------------------------- gathering

  * readBarrel(pos) {
    yield* this.openBlock(pos, 'barrel');
    const { items } = this.ctx.window;
    const contents = items.slice(0, this.top());
    for (const [slot, stack] of contents.entries())
      if (stack && !this.crew.sources.has(stack.name)) this.crew.sources.set(stack.name, { barrel: pos, slot, cost: 0.4 });
    this.crew.version++;
    this.log('barrel', { title: titleOf(this.ctx.window), items: contents.filter(Boolean).map(i => i.name) });
    this.shut();
    yield;
  }

  * supply(source, wants) {
    yield* this.openBlock(source.barrel, 'supply');
    // Recycle any plain empty buckets back into the supply barrel via shift-click.
    const emptyBucket = this.find('bucket');
    if (emptyBucket >= 0) yield* this.click(this.top() + wide(emptyBucket), 0, 1);
    for (const [item, amount] of wants) {
      const slot = this.crew.sources.get(item).slot;
      const before = this.count(item), size = this.ctx.window.items[slot]?.itemCount ?? 1;
      for (let i = 0; i < 24 && this.count(item) < before + amount; i++) {
        const batches = (before + amount - this.count(item)) / size;
        yield* this.click(slot, batches >= 4 && batches < 16 ? 1 : 0, batches >= 16 ? 1 : 0, item);
      }
      if (this.count(item) < before + amount) throw new Setback('barrel gave no ' + item);
      this.ctx.record('mechanismPackets', 'take-supply');
      this.log('supply', { item, amount: this.count(item) - before });
    }
    this.shut();
    yield;
  }

  * mine(item, amount, { block: pos }) {
    const { client } = this.ctx, before = this.count(item);
    if (this.ctx.gameMode === ADVENTURE) throw new Setback('adventure mode: the server refuses to break blocks');
    const near = p => !!visibleFace(client, this.eye(p), pos, BLOCK_REACH);
    yield* this.goTo(pos, near, 'wall');
    const block = client.getBlock(pos);
    // Ores report their tier instead of their tool. All of them need the pickaxe.
    const tool = 'netherite_' + (block.material?.match(/mineable\/(axe|shovel)$/)?.[1] ?? 'pickaxe');
    const slot = this.ctx.hotbar.findIndex(stack => stack?.name === tool);
    if (slot < 0) throw new Setback('no ' + tool);
    this.ctx.selectHeldSlot(slot);
    const hit = this.face(pos);
    if (!hit) throw new Setback('no view of ' + block.name);
    yield* this.aim(hit.point);
    // Every netherite tool digs its own blocks at speed 9.
    const duration = Math.ceil(block.hardness * 30 / 9) * 50;
    let broken = 0;
    for (let idle = 0; this.count(item) < before + amount;) {
      const had = this.count(item);
      while (!this.mining.tick(pos, hit.face, duration, tool, block.stateId)) {
        if (this.mining.active) this.act('swing');
        yield;
      }
      this.act('block-dig', 'harvest');
      broken++;
      yield* this.pause(6);
      idle = this.count(item) > had ? 0 : idle + 1;
      // Gravel only sometimes turns into flint.
      if (idle > (item === 'flint' ? 60 : 4)) throw new Setback(block.name + ' drops no ' + item);
    }
    this.log('harvest', { block: block.name, item, amount: this.count(item) - before, broken });
  }

  // ------------------------------------------------------------- production

  * craft({ recipe, batches }) {
    const target = this.count(recipe.makes) + batches * recipe.count;
    const leave = yield* this.station('crafting_table');
    while (this.count(recipe.makes) < target) {
      const had = this.count(recipe.makes);
      const rounds = Math.min(16, Math.ceil((target - had) / recipe.count));
      for (let i = 0; i < rounds; i++) {
        const station = this.ctx.window;
        const ingredients = () => station.items.slice(1, 10).reduce((sum, s) => sum + (s?.itemCount ?? 0), 0);
        const before = ingredients();
        packets.write(this.ctx.client, 'craft_recipe_request',
          { windowId: station.windowId, recipeId: recipe.id, makeAll: false });
        this.act('submit');
        yield;
        yield* this.expect(() => this.ctx.window === station && station.items[0]?.name === recipe.makes
          && ingredients() > before, 30, 'recipe did not fill');
      }
      yield* this.click(0, 0, 1);
      yield* this.expect(() => this.count(recipe.makes) > had, 20, 'result not taken');
    }
    this.ctx.record('mechanismPackets', 'craft');
    leave();
    yield;
  }

  * smelt({ recipe, batches, picks }) {
    const target = this.count(recipe.makes) + batches * recipe.count;
    const leave = yield* this.station(recipe.station);
    for (const slot of [2, 0]) if (this.ctx.window.items[slot]) yield* this.click(slot, 0, 1);
    yield* this.insert([...picks.keys()][0], batches, 0);
    yield* this.expect(() => (this.ctx.window?.items[2]?.itemCount ?? 0) >= batches * recipe.count,
      batches * recipe.ticks + 160, 'not cooked in time');
    yield* this.click(2, 0, 1);
    yield* this.expect(() => this.count(recipe.makes) >= target, 20, 'result not taken');
    this.ctx.record('mechanismPackets', 'smelt');
    leave();
    yield;
  }

  * cut({ recipe, batches, picks }) {
    const target = this.count(recipe.makes) + batches * recipe.count, input = [...picks.keys()][0];
    const leave = yield* this.station('stonecutter');
    yield* this.insert(input, batches, 0);
    const button = this.ctx.recipeBook.cutButton(input, recipe.makes);
    if (button < 0) throw new Setback('stonecutter does not list ' + recipe.makes);
    packets.write(this.ctx.client, 'enchant_item', { windowId: this.ctx.window.windowId, enchantment: button });
    this.act('submit');
    yield* this.expect(() => this.ctx.window?.items[1]?.name === recipe.makes, 20, 'no stonecutter result');
    yield* this.click(1, 0, 1);
    yield* this.expect(() => this.count(recipe.makes) >= target, 20, 'result not taken');
    this.ctx.record('mechanismPackets', 'stonecut');
    leave();
    yield;
  }

  * prepare({ dish, amount, takes, steps }, valid) {
    const check = () => { if (!valid()) throw new Setback('order is gone'); };
    const barrels = new Map();
    for (const [item, wanted] of takes) {
      const source = this.crew.sources.get(item);
      if (source.barrel) {
        const key = source.barrel.toString();
        if (!barrels.has(key)) barrels.set(key, { source, wants: [] });
        barrels.get(key).wants.push([item, wanted]);
        continue;
      }
      check();
      this.step = 'mine ' + item;
      yield* this.mine(item, wanted, source);
    }
    for (const { source, wants } of barrels.values()) {
      check();
      this.step = 'supply ' + wants.map(([item]) => item);
      yield* this.supply(source, wants);
    }
    for (const step of steps) {
      check();
      this.step = step.recipe.kind + ' ' + step.recipe.makes;
      yield* this[step.recipe.kind](step);
    }
    this.step = null;
    yield* this.expect(() => this.count(dish) >= amount, 10, 'made too few ' + dish);
  }

  * tidy(keep) {
    const leave = yield* this.station('chest');
    for (let slot = 9; slot <= 44; slot++) {
      const stack = this.ctx.inventory[slot];
      if (stack && !TOOLS.includes(stack.name) && !keep.has(stack.name)) yield* this.click(this.top() + wide(slot), 0, 1);
    }
    leave();
    yield;
    this.full = this.free() < 8;
  }

  // ----------------------------------------------------------------- orders

  recipeFor(answers, amount) {
    const version = this.crew.version + ':' + this.ctx.recipeBook.version;
    if (this.known?.version !== version)
      this.known = { version, best: methods(this.ctx.recipeBook.recipes(), this.crew.sources) };
    let choice = null;
    for (const item of answers ?? []) {
      const next = plan(this.known.best, this.stock(), item, amount);
      if (next && (!choice || next.seconds < choice.seconds)) choice = next;
    }
    return choice;
  }

  // Seated guests and shelf orders, soonest finished first (VIP orders weighted higher).
  jobs() {
    const { entities } = this.ctx, feast = this.ctx.feast || DEFAULT_FEAST, jobs = [], now = clock();
    const resolveAnswers = (name, directItem) => {
      if (directItem && directItem !== 'knowledge_book') return [directItem];
      return feast.dishes?.[name] || ZH_DISH_DICTIONARY[name] || null;
    };
    const add = job => {
      if (this.crew.busy.has(job.key) || (this.failed.get(job.key) ?? 0) > 1) return;
      const answers = resolveAnswers(job.name, job.directItem);
      if (!answers) {
        if (!this.crew.unknown.has(job.name)) {
          this.crew.unknown.add(job.name);
          this.log('unknown-dish', { name: job.name });
        }
        return;
      }
      job.recipe = this.recipeFor(answers, job.amount);
      if (job.recipe && now + (job.recipe.seconds + 5) * 20 <= job.deadline) jobs.push(job);
    };
    for (const guest of entities.values()) {
      const match = guest.type !== 'player' && guest.customName?.match(WAITING);
      if (!match || Math.abs(guest.x - this.ctx.origin.x) > 24) continue;
      const key = '#' + match[1];
      if (this.crew.served.has(key)) continue;
      const vip = Boolean(match[2]);
      if (!this.crew.tickets.has(key)) this.crew.tickets.set(key, now);
      add({ key, label: key + match[3], guest, vip, name: plain(match[3]), amount: Number(match[4]),
        deadline: this.crew.tickets.get(key) + (vip ? VIP_PATIENCE_TICKS : PATIENCE_TICKS) });
    }
    for (const [key, order] of this.crew.shelves) if (!order.done) add({ key, label: key + order.name, ...order });
    return jobs.sort((a, b) => (a.recipe.seconds - (a.vip ? 2 : 0)) - (b.recipe.seconds - (b.vip ? 2 : 0)));
  }

  waitingGuest() {
    for (const guest of this.ctx.entities.values()) {
      if (this.deferredGuest === guest && clock() < this.retryCounterAt) continue;
      if (guest.type !== 'player' && /点餐/.test(guest.customName ?? '')
        && Math.abs(guest.x - this.ctx.origin.x) < 24 && !this.crew.busy.has('counter' + guest.entityId)) return guest;
    }
    return null;
  }

  // A shelf order becomes known by opening the numbered barrel, like a player would.
  unreadShelf() {
    for (const label of this.ctx.entities.values()) {
      const number = label.type === 'text_display' && plain(label.text).match(/^W(\d+)/)?.[1];
      if (!number || Math.abs(label.x - this.ctx.origin.x) > 24) continue;
      const key = 'W' + number;
      if (this.crew.shelves.has(key) || this.crew.busy.has(key)) continue;
      const pos = this.shelfBelow(label);
      if (pos) return { key, pos };
    }
    return null;
  }

  shelfBelow(label) {
    for (let dy = 0; dy < 3; dy++) for (const dz of [0, 1, -1]) for (const dx of [0, 1, -1]) {
      const pos = new Vec3(Math.floor(label.x) + dx, Math.floor(label.y) - dy, Math.floor(label.z) + dz);
      if (this.ctx.client.getBlock(pos)?.name === 'barrel') return pos;
    }
    return null;
  }

  beside(guest) {
    return p => Math.hypot(guest.x - p.x, guest.z - p.z) < GUEST_REACH && Math.abs(guest.y - p.y) < 2;
  }

  * greet(guest) {
    const key = 'counter' + guest.entityId;
    this.crew.claim(key, this);
    const near = this.beside(guest);
    const ordering = () => this.ctx.entities.get(guest.entityId) === guest && /点餐/.test(guest.customName ?? '');
    // The cook leaving a table may have no path back to the counter. Let
    // another crew member take the order before the guest leaves the queue.
    const reached = yield* this.goTo(guest, p => near(p) || !ordering(), 'counter', true);
    if (!reached || !ordering()) {
      this.crew.busy.delete(key);
      if (!reached) {
        this.deferredGuest = guest;
        this.retryCounterAt = clock() + 60;
        this.log('counter-handoff', { guest: guest.entityId });
      }
      return;
    }
    yield* this.aim(new Vec3(guest.x, guest.y + 1, guest.z));
    if (ordering()) {
      packets.useEntity(this.ctx.client, guest.entityId, { x: 0, y: 1, z: 0 });
      this.act('entity-interact', 'take-order');
      const taken = yield* this.until(() => !/点餐/.test(guest.customName ?? ''), 15);
      this.log('greet', { taken });
    }
    this.crew.busy.delete(key);
  }

  * serve({ key, guest, name, amount, recipe }) {
    const { entities } = this.ctx;
    const waiting = () => entities.get(guest.entityId) === guest && guest.customName?.match(WAITING)?.[1] === key.slice(1);
    yield* this.prepare(recipe, waiting);
    yield* this.hold(recipe.dish, amount);
    yield* this.goTo(guest, this.beside(guest), 'guest');
    if (!waiting()) throw new Setback('order is gone');
    yield* this.aim(new Vec3(guest.x, guest.y + 1, guest.z));
    const before = this.count(recipe.dish);
    packets.useEntity(this.ctx.client, guest.entityId, { x: 0, y: 1, z: 0 });
    this.act('entity-interact', 'serve-order');
    yield* this.expect(() => this.count(recipe.dish) < before && !waiting(), 30, 'guest refused ' + recipe.dish);
    // Other connections can still see the waiting label when this cook
    // receives the inventory and guest confirmations. Do not reassign it.
    this.crew.served.add(key);
    this.log('served', { ticket: key, name, item: recipe.dish, amount });
  }

  * readShelf({ key, pos }) {
    this.crew.claim(key, this);
    yield* this.openBlock(pos, 'shelf');
    const match = titleOf(this.ctx.window).match(SHELF);
    this.shut();
    this.crew.busy.delete(key);
    if (!match) throw new Setback('unreadable shelf title');
    // Read the floating ItemDisplay icon above the delivery barrel (x+0.5, y+1.52, z+0.5)
    // so non-clue delivery shelves resolve exact vanilla item names with zero external YAML!
    let directItem = null;
    for (const e of this.ctx.entities.values()) {
      if (e.type === 'item_display' && e.displayItem
        && Math.hypot(e.x - (pos.x + 0.5), e.z - (pos.z + 0.5)) < 0.75
        && Math.abs(e.y - (pos.y + 1.52)) < 0.6) {
        directItem = e.displayItem;
        break;
      }
    }
    this.crew.shelves.set('W' + match[1], {
      pos, name: match[2], amount: Number(match[3]), directItem, deadline: clock() + 1500,
    });
    this.log('delivery-order', { ticket: 'W' + match[1], name: match[2], amount: Number(match[3]), directItem });
    yield;
  }

  * stockShelf({ key, pos, name, amount, recipe }) {
    const label = () => [...this.ctx.entities.values()].some(e => e.type === 'text_display'
      && plain(e.text).match(/^W(\d+)/)?.[1] === key.slice(1));
    yield* this.prepare(recipe, label);
    yield* this.openBlock(pos, 'shelf');
    if (titleOf(this.ctx.window).match(SHELF)?.[1] !== key.slice(1))
      throw new Setback('shelf changed hands');
    const before = this.count(recipe.dish);
    yield* this.click(this.top() + wide(this.find(recipe.dish)), 0, 1);
    yield* this.expect(() => before - this.count(recipe.dish) >= amount, 10, 'shelf refused ' + recipe.dish);
    this.ctx.record('mechanismPackets', 'fill-delivery');
    this.crew.shelves.get(key).done = true;
    this.log('shelved', { ticket: key, name, item: recipe.dish, amount });
    this.shut();
    yield;
  }

  // ----------------------------------------------------------------- script

  * open() {
    yield* this.expect(() => TOOLS.every(tool => this.ctx.hotbar?.some(i => i?.name === tool)), 1200, 'no kitchen tools');
    let kitchen = null;
    for (let i = 0; i < 20 && !kitchen; i++) {
      kitchen = surveyKitchen(this.ctx.client, this.ctx.origin, this.ctx.entities);
      if (!kitchen) yield* this.pause(20);
    }
    if (!kitchen) throw new Setback('no resource wall in sight');
    const { ctx } = this;
    const feast = ctx.feast || DEFAULT_FEAST;
    const kitchens = kitchensFor(ctx);
    const arena = ctx.arena ?? kitchen.wall[0].pos.toString();
    const key = JSON.stringify([ctx.client.worldName, arena, ctx.squad?.scopeKey ?? ctx.teamName]);
    if (!kitchens.has(key)) {
      kitchens.set(key, new Crew(kitchen, feast.practice || []));
      this.log('kitchen', { wall: kitchen.wall.map(w => w.block), barrels: kitchen.barrels.length, stations: kitchen.stations.length });
    }
    this.crew = kitchens.get(key);
    this.crew.release(this);
  }

  * work() {
    if (!this.crew) yield* this.open();
    for (;;) {
      const barrel = [...this.crew.unread].find(pos => this.crew.claim('read' + pos, this));
      if (barrel) {
        const attempts = (this.crew.readAttempts.get(barrel) || 0) + 1;
        this.crew.readAttempts.set(barrel,attempts);
        try {
          yield* this.readBarrel(barrel);
          this.crew.unread.delete(barrel);
        } finally {
          this.crew.busy.delete('read' + barrel);
          if (attempts >= 3) this.crew.unread.delete(barrel);
        }
        continue;
      }
      yield;
      if (this.crew.unread.size) continue;
      if (this.free() < 8 && !this.full) { yield* this.tidy(new Set()); continue; }

      const drill = this.crew.practice.shift();
      if (drill) {
        this.job = { key: 'drill-' + drill, label: 'practice ' + drill };
        // Stock on hand does not count: the point is to go through the steps once.
        const recipe = this.recipeFor([drill], this.count(drill) + 1);
        if (!recipe) throw new Setback('no way to make it here');
        const started = clock();
        yield* this.prepare(recipe, () => true);
        this.log('made', { item: drill, steps: recipe.steps.map(s => s.recipe.kind), ticks: clock() - started });
        this.job = null;
        continue;
      }
      // A solo cook must be able to finish a ticket even with a continuous queue.
      const [job] = this.jobs();
      if (!job) {
        const shelf = this.unreadShelf();
        if (shelf) { yield* this.readShelf(shelf); continue; }
        const guest = this.waitingGuest();
        if (guest) { yield* this.greet(guest); continue; }
        yield* this.pause(5);
        continue;
      }
      this.job = job;
      this.crew.claim(job.key, this);
      yield* (job.guest ? this.serve(job) : this.stockShelf(job));
      this.crew.busy.delete(job.key);
      this.job = null;
    }
  }
}

function cookOrders(ctx) {
  const kitchens = kitchensFor(ctx);
  const cook = ctx.memory.cook;
  if (cook?.kitchens !== kitchens || cook.world !== ctx.client.worldName || cook.arena !== ctx.arena) {
    cook?.crew?.release(cook);
    ctx.memory.cook = new Cook(new BlockMining(ctx.client.client, ctx.nextSequence), ctx.index);
    Object.assign(ctx.memory.cook, { kitchens, world: ctx.client.worldName, arena: ctx.arena });
  }
  return ctx.memory.cook.tick(ctx);
}

module.exports = { cookOrders, endKitchen, surveyKitchen, Cook, Crew, WAITING, SHELF };
