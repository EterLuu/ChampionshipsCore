const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const data = require('minecraft-data')('26.3');
const { trackViewerPackets } = require('../probes');
const { frameKind, unmatchedMaps, legacyMapFiles } = require('../virtual-map-probe');
const { validateReport } = require('../validation');

function fixture() {
  const client = new EventEmitter(), state = { name: 'probe' };
  trackViewerPackets(client, state, data);
  return { client, state, maps: state.virtualMaps };
}
const stack = id => ({ itemId: data.itemsByName.filled_map.id,
  components: id == null ? [] : [{ type: 'map_id', data: id }] });
const full = itemDamage => ({ itemDamage, columns: 128, rows: 128, x: 0, y: 0, data: Buffer.alloc(16384) });

test('slider and leased frames, dirty bottom corner and cursor-only update', () => {
  const { client, state, maps } = fixture();
  for (const id of [1100000, 1101023, 1200000, 1999999]) client.emit('map', full(id));
  client.emit('map', { itemDamage: 1200000, columns: 2, rows: 3, x: 126, y: 125, data: Buffer.alloc(6) });
  client.emit('map', { itemDamage: 1200000, columns: 0, icons: [{}] });
  assert.deepEqual([maps.slider, maps.leased, maps.full, maps.patch, maps.cursor, maps.icons], [2,2,4,1,1,1]);
  assert.equal(maps.pixels, 65542);
  assert.deepEqual(maps.ids[1200000], { full: 1, patch: 1, cursor: 1 });
  assert.deepEqual(unmatchedMaps([state]), []);
  assert.deepEqual(maps.errors, []);
});

test('invalid lengths, offsets, absent pixels and non-integral dimensions fail', () => {
  for (const invalid of [{ x: -1 }, { y: 1 }, { columns: 129 }, { rows: 0 },
    { columns: 0 }, { rows: 1.5 }, { data: null }, { data: Buffer.alloc(16383) }])
    assert.equal(frameKind({ ...full(1200000), ...invalid }), null);
  const { client, maps } = fixture();
  client.emit('map', { ...full(1200000), x: 1 });
  assert.match(maps.errors[0], /rectangle/);
  assert.equal(maps.full, 0);
});

test('inventory components correlate after roster merge, ignoring componentless menu icons', () => {
  const { client, state, maps } = fixture();
  client.emit('window_items', { items: [null, stack(), stack(1200001)] });
  client.emit('set_slot', { item: stack(1200001) });
  client.emit('set_player_inventory', { contents: stack(1200001) });
  assert.equal(maps.items, 3);
  assert.equal(maps.iconsWithoutId, 1);
  const other = fixture();
  assert.deepEqual(unmatchedMaps([state]), ['1200001']);
  other.client.emit('map', full(1200001));
  assert.deepEqual(unmatchedMaps([state, other.state]), []);
  assert.equal(validateReport({ players: [state] }).passed, false);
  assert.equal(validateReport({ players: [state, other.state] }).passed, true);
});

test('legacy, out of range and missing frame IDs fail live validation', () => {
  const { client, state, maps } = fixture();
  for (const id of [3, 1099999, 1101024, 2000000]) client.emit('map', full(id));
  client.emit('set_slot', { item: stack(15) });
  client.emit('spawn_entity', { entityId: 8, type: data.entitiesByName.glow_item_frame.id });
  for (const id of [undefined, 0, 1200000])
    client.emit('entity_metadata', { entityId: 8, metadata: [{ value: stack(id) }] });
  assert.equal(maps.errors.length, 8);
  assert.equal(validateReport({ players: [state] }).passed, false);
});

test('glow metadata respects destroy, entity ID reuse, respawn and reconnect', () => {
  const { client, state, maps } = fixture();
  const spawn = () => client.emit('spawn_entity', { entityId: 4, type: data.entitiesByName.glow_item_frame.id });
  const update = c => c.emit('entity_metadata', { entityId: 4, metadata: [{value: 0}, { value: stack(1100007) }] });
  spawn();
  update(client);
  assert.deepEqual(unmatchedMaps([state]), ['1100007']);
  client.emit('entity_destroy', { entityIds: [4] });
  update(client);
  spawn();
  client.emit('spawn_entity', { entityId: 4, type: 0 });
  update(client);
  spawn();
  client.emit('respawn', {});
  update(client);
  spawn();
  const next = new EventEmitter();
  trackViewerPackets(next, state, data);
  update(next);
  next.emit('map', full(1100007));
  assert.equal(maps.frames, 1);
  assert.deepEqual(unmatchedMaps([state]), []);
});

test('world audit recursively detects map files without following directory links', t => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'cc-maps-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const dir = path.join(root, 'world/data/minecraft/maps');
  fs.mkdirSync(dir, { recursive: true });
  fs.symlinkSync(root, path.join(dir, 'loop'));
  fs.writeFileSync(path.join(dir, 'other.dat'), '');
  assert.deepEqual(legacyMapFiles(root), []);
  const file = path.join(dir, 'map_17.dat');
  fs.writeFileSync(file, '');
  assert.deepEqual(legacyMapFiles(root), [file]);
  assert.equal(validateReport({ players: [] }, { worldRoot: root }).passed, false);
});

test('live PROGRESS expectations require the correct full channel, even with no map packets', () => {
  const { state, client } = fixture();
  state.phase = 'PROGRESS';
  const validate = game => validateReport({ players: [state] }, { expectedPhases: 'PROGRESS', game });
  assert.equal(validate('tntrun').passed, true);
  for (const game of ['bingo', 'buildmart', 'frostbite-conquest', 'frosthunter', 'iamnotarobot'])
    assert.equal(validate(game).passed, false);
  client.emit('map', full(1200000));
  assert.equal(validate('bingo').passed, true);
  assert.equal(validate('frosthunter').passed, true);
  assert.equal(validate('iamnotarobot').passed, false);
  client.emit('map', full(1100000));
  assert.equal(validate('iamnotarobot').passed, true);
});
