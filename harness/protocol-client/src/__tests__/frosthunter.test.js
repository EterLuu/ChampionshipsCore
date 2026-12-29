const test = require('node:test');
const assert = require('node:assert/strict');
const data = require('minecraft-data')('26.3');
const { attachClient } = require('../client');
const { announcedGame } = require('../profiles');
const { trackFrostHunter } = require('../profiles/frosthunter-view');
const { fakeClient, fakeTimers } = require('./support/game-scenario');
const { loadGround } = require('./support/terrain');

function fixture(t, index = 0, settings = {}) {
  const client = fakeClient(), timers = fakeTimers(), state = { name: 'self' };
  const emit = client.emit.bind(client);
  const result = { actionPackets: 0, teleportConfirmations: 0, loggedIn: 0 };
  attachClient(client, { action: 'game', game: 'frosthunter', ...settings }, index, result, state, timers);
  t.after(() => client.end());
  emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  emit('position', { teleportId: 1, x: 8, y: 64, z: 8, yaw: 0, pitch: 0 });
  timers.start();
  const telemetry = (role, round = 1, movementFrozen = false) => emit('custom_payload', {
    channel: 'cc:bot_state', data: Buffer.from(JSON.stringify({ v: 1, game: 'frosthunter', map: 'test',
      phase: 'PROGRESS', stage: 'PROGRESS', role, round, movementFrozen, source: 'core', ts: 1 })),
  });
  if (settings.competitionMode) telemetry('PLAYER');
  else {
    emit('set_title_text', { text: '冰霜猎手' });
    emit('set_title_text', { text: '和平期' });
  }
  emit('scoreboard_display_objective', { position: 1, name: 'side' });
  emit('teams', { mode: 'add', team: 'red', players: ['self'] });
  const prey = (name, objective = 'side') => emit('scoreboard_score', {
    itemName: '§a', scoreName: objective, value: 1, display_name: '追猎目标：' + name,
  });
  const slot = (slotId, name) => emit('set_player_inventory', { slotId,
    contents: name ? { itemCount: 1, itemId: data.itemsByName[name].id } : { itemCount: 0 } });
  const kit = () => {
    slot(0, 'bow');
    slot(2, 'diamond_pickaxe');
    slot(7, 'filled_map');
    slot(8, 'compass');
    slot(9, 'arrow');
  };
  const player = (entityId, team, x, z, mode = 2) => {
    const name = 'player' + entityId;
    emit('player_info', { action: { add_player: true, update_game_mode: true },
      data: [{ uuid: name, player: { name }, gamemode: mode }] });
    if (team) emit('teams', { mode: 'join', team, players: [name] });
    emit('spawn_entity', { entityId, type: data.entitiesByName.player.id, objectUUID: name, x, y: 64, z });
  };
  const shell = (entityId, x, z, block = 'ice') => {
    emit('spawn_entity', { entityId, type: data.entitiesByName.block_display.id, x, y: 64, z });
    emit('entity_metadata', { entityId, metadata: [
      { key: 24, type: 'block_state', value: data.blocksByName[block].defaultState },
    ] });
  };
  const packets = name => client.writes.filter(p => p.name === name).map(p => p.params);
  const shots = () => packets('block_dig').filter(p => p.status === 6).length;
  const compass = (x, z) => emit('spawn_position', { globalPos: { dimensionName: 'test', location: { x, y: 64, z } } });
  const clear = () => { client.writes.length = 0; };
  clear();
  return { state, emit, prey, kit, slot, player, shell, packets, shots, compass, clear, telemetry,
    writes: client.writes, tick: count => timers.tick(count) };
}

test('title discovery and PEACE keep the player near spawn until both kit slots arrive', t => {
  for (const title of ['冰霜猎手', 'Frost Hunter', '冰霜猎手 · Frost Hunter'])
    assert.equal(announcedGame('set_title_text', title), 'frosthunter');
  assert.equal(announcedGame('action_bar', '冰霜猎手 • 开赛'), 'frosthunter');
  const f = fixture(t, 0, { game: null });
  assert.equal(f.state.detectedGame, 'frosthunter');
  f.player(2, 'blue', 8, 14);
  f.prey('blue');
  f.compass(8, 30);
  f.tick(55);
  f.slot(0, 'bow');
  f.tick(55);
  assert.ok(f.state.actionTypes.move > 0);
  assert.equal(f.packets('use_item').length, 0);
  for (const p of [...f.packets('position_look'), ...f.packets('position')])
    assert.ok(Math.hypot(p.x - 8, p.z - 8) < 5);
  f.slot(2, 'diamond_pickaxe');
  f.tick(2);
  assert.equal(f.packets('use_item').length, 1);
});

test('pick rescues before a closer finish or a shot and obeys the shared server cooldown', t => {
  const f = fixture(t);
  f.kit();
  f.prey('blue');
  f.player(2, 'red', 10.5, 8);
  f.player(3, 'blue', 6, 8);
  f.player(4, 'blue', 8, 14);
  f.shell(20, 10.5, 8);
  f.shell(30, 6, 8);
  f.tick(2);
  assert.equal(f.packets('held_item_slot')[0].slotId, 2);
  assert.deepEqual(f.writes.slice(0, 5).map(w => w.name), ['held_item_slot', 'look', 'tick_end', 'attack', 'punch']);
  assert.deepEqual(f.packets('attack'), [{ entityId: 2 }]);
  assert.equal(f.packets('punch').length, 1);
  assert.equal(f.state.mechanismPackets['ice-rescue'], 1);
  f.emit('entity_destroy', { entityIds: [20] });
  f.emit('set_cooldown', { cooldownGroup: 'minecraft:diamond_pickaxe', cooldownTicks: 300 });
  f.tick(22);
  assert.equal(f.shots(), 1);
  assert.equal(f.packets('attack').length, 1);
  f.emit('set_cooldown', { cooldownGroup: 'minecraft:diamond_pickaxe', cooldownTicks: 0 });
  f.tick(2);
  assert.deepEqual(f.packets('attack').at(-1), { entityId: 3 });
  assert.equal(f.state.mechanismPackets['ice-finish'], 1);
  assert.equal(f.state.serverEvidence.thaw, undefined, 'destroying a shell alone cannot prove a thaw');
});

test('pick requires real ice in reach and rechecks the target at the delayed click', t => {
  const f = fixture(t);
  f.kit();
  f.prey('blue');
  f.player(2, 'blue', 10, 8);
  f.shell(20, 10, 8);
  f.tick();
  f.prey('green');
  f.player(3, 'red', 8, 12);
  f.shell(30, 8, 12);
  f.player(4, 'red', 6, 8);
  f.shell(40, 6, 8, 'blue_ice');
  f.tick(30);
  assert.equal(f.state.serverEvidence.elimination, 1);
  assert.equal(f.packets('attack').length, 0);
  assert.equal(f.shots(), 0);
});

test('visible prey is led for a full draw, with look before release and no compass distraction', t => {
  const f = fixture(t);
  f.kit();
  f.emit('teams', { mode: 'add', team: 'id07', name: { text: '蓝队' }, players: [] });
  f.prey('蓝队');
  f.player(2, 'id07', 8, 14);
  f.compass(1, 8);
  f.tick(20);
  assert.equal(f.packets('use_item').length, 1);
  assert.equal(f.shots(), 0);
  f.emit('entity_teleport', { entityId: 2, x: 8.2, y: 64, z: 14 });
  f.clear();
  f.tick();
  assert.deepEqual(f.writes.map(w => w.name), ['look', 'block_dig', 'tick_end']);
  assert.ok(f.packets('look')[0].yaw < -Math.atan2(0.2, 6) * 180 / Math.PI);
  assert.equal(f.shots(), 1);
  assert.equal(f.state.mechanismPackets['hunt-shot'], 1);
  assert.equal(f.state.actionTypes.move, undefined);
});

test('a changed or removed prey line, wall or crossing teammate cancels the drawn shot', t => {
  for (const breakSight of [
    f => f.prey('green'),
    f => f.emit('reset_score', { entity_name: '§a', objective_name: 'side' }),
    f => f.player(3, 'red', 8, 11),
    f => f.player(3, 'green', 8, 11),
    f => f.emit('block_change', { location: { x: 8, y: 65, z: 11 }, type: data.blocksByName.stone.defaultState }),
    f => f.shell(20, 8, 14),
  ]) {
    const f = fixture(t);
    f.kit();
    f.prey('blue');
    f.player(2, 'blue', 8, 14);
    f.tick(20);
    assert.equal(f.packets('use_item').length, 1);
    breakSight(f);
    f.tick(5);
    assert.equal(f.shots(), 0);
    assert.equal(f.packets('held_item_slot').at(-1).slotId, 8);
  }
});

test('compass guides movement but cannot authorize a shot at a teammate, another team or an unknown player', t => {
  const f = fixture(t);
  f.kit();
  f.player(2, 'red', 9, 10);
  f.player(3, 'green', 13, 8);
  f.player(4, null, 8, 5);
  f.player(5, 'blue', 7, 10, 3);
  f.prey('green', 'hidden');
  f.prey('blue');
  f.compass(13, 8);
  f.tick(6);
  assert.ok(f.packets('position_look')[0].x > 8);
  f.compass(2, 8);
  f.tick(24);
  assert.ok(f.writes.findLast(p => p.name.startsWith('position')).params.x < 8);
  assert.equal(f.packets('use_item').length, 0);
  assert.equal(f.packets('attack').length, 0);
});

test('colour fallback reads NBT team text even without diagnostics and excludes matching own armour', t => {
  const f = fixture(t, 0, { competitionMode: true });
  f.kit();
  const leggings = rgb => ({ itemCount: 1, itemId: data.itemsByName.leather_leggings.id,
    components: [{ type: 'dyed_color', data: rgb }] });
  f.emit('set_player_inventory', { slotId: 37, contents: leggings(0xff1122) });
  f.emit('scoreboard_score', { itemName: '§a', scoreName: 'side', value: 1 });
  f.emit('teams', { team: 'row', mode: 'add', players: ['§a'], prefix: '追猎目标：',
    suffix: { type: 'compound', value: { text: { type: 'string', value: '雪山' },
      color: { type: 'string', value: '#4090ff' } } } });
  f.player(2, null, 8, 14);
  const dye = rgb => f.emit('entity_equipment', { entityId: 2, equipments: [{ slot: 3, item: leggings(rgb) }] });
  dye(0xff1122);
  f.tick(23);
  assert.equal(f.packets('use_item').length, 0);
  dye(0x4090ff);
  f.tick(21);
  assert.equal(f.shots(), 1);
  assert.equal(f.state.hud, undefined);
});

test('self ice interrupts a queued pick and a draw, with no play until the bow is restored', t => {
  const f = fixture(t);
  f.kit();
  f.prey('blue');
  f.player(2, 'red', 10, 8);
  f.shell(20, 10, 8);
  f.player(3, 'blue', 8, 14);
  f.tick();
  for (let i = 0; i < 2; i++) {
    f.slot(0, 'ice');
    f.slot(2, 'ice');
    f.clear();
    f.tick(25);
    assert.ok(f.writes.every(p => ['tick_end', 'position', 'flying'].includes(p.name)));
    assert.equal(f.state.serverEvidence.freeze, i + 2);
    f.emit('entity_destroy', { entityIds: [20] });
    f.kit();
    f.tick(19);
    assert.equal(f.shots(), 0);
    assert.equal(f.packets('use_item').length, 1);
    assert.equal(f.state.serverEvidence.thaw, i + 1);
  }
  f.tick(2);
  assert.equal(f.shots(), 1);
});

test('elimination silences the profile even with Adventure projection and spectator probes enabled', t => {
  const f = fixture(t, 0, { spectatorProbe: true });
  f.telemetry('PLAYER');
  f.kit();
  f.prey('blue');
  f.player(2, 'blue', 8, 14);
  f.tick(19);
  f.emit('game_state_change', { reason: 'change_game_mode', gameMode: 2 });
  f.telemetry('SPECTATOR');
  f.clear();
  f.tick(30);
  assert.ok(f.writes.every(p => ['tick_end', 'position', 'flying'].includes(p.name)));
  assert.equal(f.state.serverEvidence.elimination, 1);
  f.telemetry('PLAYER', 2);
  f.tick(21);
  assert.equal(f.shots(), 1);
});

test('overtime never swings a pick and still shoots unfrozen prey, respecting bow cooldown', t => {
  const f = fixture(t);
  f.kit();
  f.tick();
  f.slot(2, null);
  f.player(2, 'red', 10, 8);
  f.shell(20, 10, 8);
  f.player(3, 'blue', 6, 8);
  f.shell(30, 6, 8);
  f.player(4, 'blue', 8, 14);
  f.prey('blue');
  f.emit('set_cooldown', { cooldownGroup: 'minecraft:bow', cooldownTicks: 100 });
  f.tick(99);
  assert.equal(f.packets('use_item').length, 0);
  f.tick(21);
  assert.equal(f.shots(), 1);
  assert.equal(f.packets('attack').length, 0);
});

test('the nearest edge of a translated square overrides hunting, including overtime', t => {
  const f = fixture(t);
  f.kit();
  f.player(2, 'blue', 14, 8);
  f.prey('blue');
  f.tick(12);
  f.slot(2, null);
  f.emit('world_border_center', { x: -9, z: 8 });
  f.emit('world_border_size', { diameter: 40 });
  f.emit('world_border_warning_reach', { warningBlocks: 30 });
  f.tick(11);
  assert.equal(f.shots(), 0);
  assert.ok(f.state.mechanismPackets['border-retreat'] > 0);
  assert.ok(f.writes.findLast(p => p.name.startsWith('position')).params.x < 7);
  assert.equal(f.state.serverEvidencePhases.border.PROGRESS, 3);
});

test('a shrink heads for the coming circle before contact, with tick interpolation and packet resets', t => {
  const f = fixture(t);
  f.kit();
  f.emit('initialize_world_border', { x: 8, z: 3, oldDiameter: 60, newDiameter: 60, speed: 0 });
  f.compass(8, 14);
  f.tick(4);
  assert.equal(f.state.mechanismPackets['border-retreat'], undefined);
  f.emit('world_border_lerp_size', { oldDiameter: 60, newDiameter: 40, speed: 100 });
  f.tick(14);
  assert.ok(f.state.mechanismPackets['border-retreat'] > 0);
  assert.ok(f.writes.findLast(p => p.name.startsWith('position')).params.z < 8);

  const client = fakeClient(), state = { clientTick: 50 };
  const view = trackFrostHunter(client, state, () => true, () => {});
  client.emit('initialize_world_border', { x: -50, z: 32, oldDiameter: 80, newDiameter: 40, speed: 100 });
  state.clientTick = 100;
  assert.deepEqual(view.border(), { x: -50, z: 32, radius: 30, target: 20, shrinking: true });
  client.emit('world_border_warning_delay', { warningTime: 0 });
  state.clientTick = 150;
  assert.deepEqual(view.border(), { x: -50, z: 32, radius: 20, target: 20, shrinking: false });
  client.emit('world_border_lerp_size', { oldDiameter: 40, newDiameter: 20, speed: 50 });
  state.clientTick += 10;
  assert.equal(view.border().radius, 18);
  client.emit('world_border_size', { diameter: 24 });
  assert.equal(view.border().radius, 12);
  client.emit('respawn');
  assert.equal(view.border(), null);
});

test('one seat in sixteen takes one wrong shot, another lets the border shrink past it', t => {
  const wrong = [], lingering = [];
  for (let i = 16; i < 32; i++) {
    const f = fixture(t, i);
    f.kit();
    f.prey('blue');
    f.player(2, 'red', 9, 8);
    f.player(3, 'green', 8, 14);
    f.tick(48);
    if (f.shots()) {
      assert.equal(f.shots(), 1);
      assert.equal(f.state.mechanismPackets['wrong-shot'], 1);
      assert.equal(f.state.mechanismPackets['hunt-shot'], undefined);
      assert.equal(f.packets('use_item')[0].rotation.x, 0);
      wrong.push(i);
    }
    f.emit('initialize_world_border', { x: -1.7, z: 8, oldDiameter: 20, newDiameter: 20, speed: 0 });
    f.clear();
    f.tick(105);
    // Leaning on a still border is inside and does not count.
    assert.equal(f.state.mechanismPackets['border-linger'], undefined);
    if (!f.state.mechanismPackets['border-retreat']) {
      f.emit('world_border_lerp_size', { oldDiameter: 20, newDiameter: 10, speed: 40 });
      f.tick(105);
      assert.equal(f.state.mechanismPackets['border-linger'], 1);
      assert.equal(f.state.mechanismPackets['border-retreat'], undefined);
      assert.equal(f.packets('player_input').length, 0);
      lingering.push(i);
    }
  }
  assert.deepEqual(wrong, [30]);
  assert.deepEqual(lingering, [31]);
});

test('overtime holds its own refuge and a same-round movement lock cannot rearm the wrong shot', t => {
  const f = fixture(t, 14);
  f.telemetry('PLAYER');
  f.kit();
  f.player(2, 'green', 8, 14);
  f.prey('blue');
  f.tick(21);
  assert.equal(f.shots(), 1);
  f.slot(2, null);
  f.telemetry('PLAYER', 1, true);
  f.tick();
  f.telemetry('PLAYER');
  f.compass(1, 8);
  // Centre the circle so that this bot already stands on its own refuge.
  f.emit('initialize_world_border', { x: 8 - 5.5 * Math.cos(14 * 2.4), z: 8 - 5.5 * Math.sin(14 * 2.4),
    oldDiameter: 30, newDiameter: 20, speed: 100 });
  f.clear();
  f.tick(25);
  assert.equal(f.shots(), 0);
  assert.equal(f.packets('player_input').length, 0);
  f.prey('green');
  f.tick(21);
  assert.equal(f.shots(), 1);
  assert.equal(f.state.mechanismPackets['hunt-shot'], 1);
  assert.equal(f.state.mechanismPackets['wrong-shot'], 1);
});

test('a shrink sends squad mates to separate refuges and alternate squads pause to ambush', t => {
  const headings = [0, 1, 2, 3].map(index => {
    const f = fixture(t, index);
    f.kit();
    f.emit('initialize_world_border', { x: 8, z: 8, oldDiameter: 60, newDiameter: 40, speed: 400 });
    f.tick(12);
    const { x, z } = f.writes.findLast(p => p.name.startsWith('position')).params;
    return Math.atan2(z - 8, x - 8);
  });
  for (let i = 0; i < 4; i++) for (let j = 0; j < i; j++)
    assert.ok(Math.cos(headings[i] - headings[j]) < 0.9);

  // Walking is measured over the second half of a 400-tick cycle.
  const walked = index => {
    const f = fixture(t, index);
    f.kit();
    f.tick(205);
    f.compass(8, 40);
    f.clear();
    f.tick(20);
    return f.packets('player_input').length;
  };
  assert.ok(walked(0) > 0);
  assert.equal(walked(4), 0);
});
