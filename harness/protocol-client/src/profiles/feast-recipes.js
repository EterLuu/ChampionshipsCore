const bare = name => String(name).replace(/^#/, '').replace(/^minecraft:/, '');

// Unenchanted netherite tools against the vanilla loot tables. Everything else
// on the wall drops itself. `each` is the smallest number of items per block.
const DROPS = {
  stone: ['cobblestone'], deepslate: ['cobbled_deepslate'], clay: ['clay_ball', 4], coal_ore: ['coal'],
  iron_ore: ['raw_iron'], copper_ore: ['raw_copper', 2], gold_ore: ['raw_gold'], redstone_ore: ['redstone', 4],
  lapis_ore: ['lapis_lazuli', 4], diamond_ore: ['diamond'], nether_quartz_ore: ['quartz'],
};
const WALL_BLOCK = /_(log|stem|ore)$|^(clay|sand|gravel|stone|deepslate|blackstone)$/;
const STATIONS = new Set(['furnace', 'blast_furnace', 'smoker']);

// What the server has told this client it can make: the recipe book, the
// stonecutter list and item tags. No recipe is written down in the harness.
class RecipeBook {
  constructor(client, data) {
    this.items = data.items;
    this.tags = new Map();
    this.entries = new Map();
    this.cuts = [];
    this.version = 0;
    client.on('tags', packet => {
      const group = packet.tags?.find(({ tagType }) => bare(tagType) === 'item');
      if (!group) return;
      this.tags = new Map(group.tags.map(tag => [bare(tag.tagName), tag.entries.map(id => this.item(id))]));
      this.version++;
    });
    client.on('recipe_book_add', packet => {
      if (packet.replace) this.entries.clear();
      for (const { recipe } of packet.entries) this.entries.set(recipe.displayId, recipe.display);
      this.version++;
    });
    client.on('recipe_book_remove', packet => {
      for (const id of packet.recipeIds ?? []) this.entries.delete(id);
      this.version++;
    });
    client.on('declare_recipes', packet => { this.cuts = packet.stoneCutterRecipes ?? []; this.version++; });
  }

  clear() {
    this.tags.clear();
    this.entries.clear();
    this.cuts = [];
    this.listed = null;
    this.version++;
  }

  item(id) { return this.items[id]?.name; }

  holders(set) {
    if (Array.isArray(set)) return set.map(id => this.item(id));
    if (typeof set === 'string') return this.tags.get(bare(set)) ?? [];
    if (set?.name) return this.tags.get(bare(set.name)) ?? [];
    return (set?.ids ?? []).map(id => this.item(id));
  }

  // Every item a slot display stands for, or null when it depends on item data.
  options(display) {
    const { type, data } = display ?? {};
    switch (type) {
      case 'empty': return [];
      case 'item': return [this.item(data)];
      case 'item_stack': return data.addedComponentCount ? null : [this.item(data.itemId)];
      case 'tag': return this.holders(data);
      case 'with_remainder': return this.options(data.input);
      case 'composite': {
        const parts = data.map(part => this.options(part));
        return parts.some(part => !part) ? null : [...new Set(parts.flat())];
      }
      default: return null;
    }
  }

  recipe(id, { type, data }) {
    const makes = this.options(data.result);
    if (makes?.length !== 1 || !makes[0]) return null;
    const result = { id, makes: makes[0], count: data.result.type === 'item_stack' ? data.result.data.itemCount : 1 };
    let slots;
    if (type === 'crafting_shapeless' || type === 'crafting_shaped') {
      slots = data.ingredients;
      Object.assign(result, { kind: 'craft', station: 'crafting_table', seconds: 2 });
    } else if (type === 'furnace') {
      const station = this.options(data.craftingStation)?.[0];
      if (!STATIONS.has(station)) return null;
      slots = [data.ingredient];
      Object.assign(result, { kind: 'smelt', station, seconds: data.duration / 20, ticks: data.duration });
    } else return null;
    const needs = slots.filter(slot => slot.type !== 'empty').map(slot => this.options(slot));
    return needs.length && needs.every(options => options?.length) ? { ...result, needs } : null;
  }

  recipes() {
    if (this.listed?.version === this.version) return this.listed.recipes;
    const recipes = [];
    for (const [id, display] of this.entries) {
      const recipe = this.recipe(id, display);
      if (recipe) recipes.push(recipe);
    }
    for (const { input, slotDisplay } of this.cuts) {
      const makes = this.options(slotDisplay);
      if (makes?.length !== 1) continue;
      for (const item of this.holders(input)) {
        recipes.push({ kind: 'cut', station: 'stonecutter', seconds: 2, needs: [[item]], makes: makes[0],
          count: slotDisplay.type === 'item_stack' ? slotDisplay.data.itemCount : 1 });
      }
    }
    this.listed = { version: this.version, recipes };
    return recipes;
  }

  // The menu lists recipes for the current input in the order they were declared.
  cutButton(input, makes) {
    return this.cuts.filter(cut => this.holders(cut.input).includes(input))
      .findIndex(cut => this.options(cut.slotDisplay)?.[0] === makes);
  }
}

// Cheapest way to obtain every item, in rough seconds of one cook's time.
function methods(recipes, sources) {
  const best = new Map();
  for (const [item, source] of sources) best.set(item, { cost: source.cost, source });
  for (let changed = true; changed;) {
    changed = false;
    for (const recipe of recipes) {
      let cost = recipe.seconds;
      for (const options of recipe.needs) cost += Math.min(...options.map(item => best.get(item)?.cost ?? Infinity));
      cost /= recipe.count;
      // A strictly positive step cost keeps reversible recipes from feeding each other.
      if (cost < (best.get(recipe.makes)?.cost ?? Infinity) - 1e-6) {
        best.set(recipe.makes, { cost, recipe });
        changed = true;
      }
    }
  }
  return best;
}

// Crafting steps between raw materials and an item.
function height(best, item) {
  const recipe = best.get(item)?.recipe;
  if (!recipe) return 0;
  return 1 + Math.max(...recipe.needs.map(options => height(best, cheapest(best, options))));
}

const cheapest = (best, options) => options.reduce((a, b) =>
  (best.get(b)?.cost ?? Infinity) < (best.get(a)?.cost ?? Infinity) ? b : a);

// Expand one dish into gathering and workstation steps, using up `stock` first.
function plan(best, stock, dish, amount) {
  const left = new Map(stock), takes = new Map(), steps = [];
  let seconds = 0;
  const need = (item, wanted, depth) => {
    const spare = Math.min(left.get(item) ?? 0, wanted);
    if (spare) left.set(item, left.get(item) - spare);
    const missing = wanted - spare;
    if (!missing) return true;
    const method = best.get(item);
    if (!method || depth > 16) return false;
    if (method.source) {
      if (!takes.has(item)) seconds += 3;
      takes.set(item, (takes.get(item) ?? 0) + missing);
      seconds += method.source.block ? missing * method.source.cost : 0;
      return true;
    }
    const { recipe } = method;
    const batches = Math.ceil(missing / recipe.count), picks = new Map();
    for (const options of recipe.needs) {
      const have = item => (left.get(item) ?? 0) >= ((picks.get(item) ?? 0) + 1) * batches;
      const pick = options.find(have) ?? cheapest(best, options);
      picks.set(pick, (picks.get(pick) ?? 0) + 1);
    }
    // The server fills a recipe with any fitting item. Make sticks before the planks they
    // could take, so the longest chain goes first.
    const order = [...picks].sort(([a], [b]) => height(best, b) - height(best, a));
    for (const [pick, each] of order) if (!need(pick, each * batches, depth + 1)) return false;
    steps.push({ recipe, batches, picks });
    seconds += recipe.kind === 'smelt' ? 2 + recipe.seconds * batches : 3;
    left.set(item, (left.get(item) ?? 0) + batches * recipe.count - missing);
    return true;
  };
  if (!need(dish, amount, 0)) return null;
  return { dish, amount, takes, steps, seconds };
}

module.exports = { RecipeBook, methods, plan, DROPS, WALL_BLOCK };
