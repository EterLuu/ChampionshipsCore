const fs = require('node:fs');
const path = require('node:path');

// SliderMapIds reserves two 16 × 8 editions on each of four screens.
// VirtualMapIds leases the other channels independently on Core and Worker.
function channel(id) {
  if (!Number.isInteger(id)) return null;
  if (id >= 1_100_000 && id < 1_101_024) return 'slider';
  if (id >= 1_200_000 && id < 2_000_000) return 'leased';
  return null;
}

function expectedChannel(game) {
  if (game === 'iamnotarobot') return 'slider';
  if (['bingo', 'buildmart', 'frostbite-conquest', 'frosthunter'].includes(game)) return 'leased';
}

function frameKind({ columns, rows, x, y, data }) {
  if (columns === 0) return !data?.length && !rows ? 'cursor' : null;
  if (![columns, rows, x, y].every(Number.isInteger) || columns < 1 || rows < 1
      || x < 0 || y < 0 || x + columns > 128 || y + rows > 128
      || data?.length !== columns * rows) return null;
  return columns === 128 && rows === 128 ? 'full' : 'patch';
}

function trackVirtualMaps(client, state, data) {
  const frames = new Set();
  const maps = state.virtualMaps ??= {
    full: 0, patch: 0, cursor: 0, pixels: 0, icons: 0, slider: 0, leased: 0,
    items: 0, iconsWithoutId: 0, frames: 0, ids: {}, errors: [],
  };
  function fail(reason) {
    if (maps.errors.length < 10) maps.errors.push(reason);
  }
  function observe(id, source) {
    const group = channel(id);
    if (!group || (source === 'frames' && group !== 'slider')) {
      fail(`invalid ${source} map ID ${id}`);
      return;
    }
    const counts = maps.ids[id] ??= {};
    counts[source] = (counts[source] || 0) + 1;
    maps[source]++;
    if (source === 'full') maps[group]++;
  }
  function item(stack, source = 'items') {
    if (stack?.itemId !== data.itemsByName.filled_map.id) return;
    const id = stack.components?.find(c => c.type === 'map_id')?.data;
    // Bingo menus also use filled_map as a decorative icon with no map component.
    if (source === 'items' && id == null) { maps.iconsWithoutId++; return; }
    observe(id, source);
  }
  client.on('spawn_entity', p => {
    if (p.type === data.entitiesByName.glow_item_frame.id) frames.add(p.entityId);
    else frames.delete(p.entityId);
  });
  client.on('entity_destroy', p => {
    for (const id of p.entityIds || p.entities || []) frames.delete(id);
  });
  client.on('respawn', () => frames.clear());
  client.on('entity_metadata', p => {
    if (frames.has(p.entityId)) for (const entry of p.metadata) item(entry.value, 'frames');
  });
  client.on('window_items', p => {
    for (const stack of p.items || p.slots || []) item(stack);
  });
  client.on('set_slot', p => item(p.item));
  client.on('set_player_inventory', p => item(p.contents));
  client.on('map', p => {
    const kind = frameKind(p);
    if (!kind) return fail(`invalid map rectangle ${p.itemDamage} at ${p.x},${p.y} ${p.columns}x${p.rows}`);
    observe(p.itemDamage, kind);
    maps.icons += p.icons?.length || 0;
    maps.pixels += p.data?.length || 0;
    if (kind === 'patch') {
      const { x, y, columns, rows } = p;
      maps.lastPatch = { id: p.itemDamage, x, y, columns, rows };
    }
  });
}

// Items and metadata can precede the pixels. Check the merged roster, since
// frame tracking range can exceed the range of the map sender.
function unmatchedMaps(players) {
  const references = new Set(), full = new Set();
  for (const player of players) {
    for (const [id, counts] of Object.entries(player.virtualMaps?.ids || {})) {
      if (counts.items || counts.frames || counts.patch || counts.cursor) references.add(id);
      if (counts.full) full.add(id);
    }
  }
  return [...references].filter(id => !full.has(id));
}

function legacyMapFiles(root) {
  const files = [];
  function walk(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const file = path.join(dir, entry.name);
      if (entry.isDirectory()) walk(file);
      else if (/^map_.*\.dat$/.test(entry.name)) files.push(file);
    }
  }
  walk(root);
  return files;
}

module.exports = { expectedChannel, trackVirtualMaps, frameKind, channel, unmatchedMaps, legacyMapFiles };
