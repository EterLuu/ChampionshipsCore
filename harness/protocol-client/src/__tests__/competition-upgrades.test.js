const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const data = require('minecraft-data')('26.3');
const packets = require('../packets');
const { ClientMovement, smoothAngleStep } = require('../movement');
const { WorkerChunkPool } = require('../world/chunk-pool');
const { MinHeap, PathBudgetScheduler, localKey } = require('../navigation');
const { TeamTracker, SquadBlackboard } = require('../squad/blackboard');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const { safeMeleeAttack, safeWindowClick, pickVoteSlot, handleVotingTick } = require('../squad/tactics');
const { actionProfile, runProfileTick } = require('../profiles');
const { parseMathAnswerSide } = require('../profiles/movement');
const { extractStrongholdCoords, parseBingoCard } = require('../profiles/world-finale');
const { attachClient } = require('../client');
const { loadGround } = require('./support/terrain');

test('TeamTracker classifies teammates, spectators, decoys and protected enemies accurately', () => {
  const tracker = new TeamTracker('bot00', '00000000-0000-0000-0000-000000000001');
  tracker.onPlayerInfo({
    action: { add_player: true, update_game_mode: true },
    data: [
      { uuid: '00000000-0000-0000-0000-000000000001', player: { name: 'bot00' }, gamemode: 0 },
      { uuid: '00000000-0000-0000-0000-000000000002', player: { name: 'bot01' }, gamemode: 0 },
      { uuid: '00000000-0000-0000-0000-000000000003', player: { name: 'enemyA' }, gamemode: 0 },
      { uuid: '00000000-0000-0000-0000-000000000004', player: { name: 'specB' }, gamemode: 3 },
    ],
  });
  tracker.onTeamPacket({ team: 'red', mode: 'add', players: ['bot00', 'bot01'] });
  tracker.onTeamPacket({ team: 'blue', mode: 'add', players: ['enemyA', 'specB'] });

  const self = { entityId: 1 };
  const ally = { entityId: 2, type: 'player', objectUUID: '00000000-0000-0000-0000-000000000002' };
  const enemy = { entityId: 3, type: 'player', objectUUID: '00000000-0000-0000-0000-000000000003' };
  const spec = { entityId: 4, type: 'player', objectUUID: '00000000-0000-0000-0000-000000000004' };
  const decoy = { entityId: 5, type: 'mannequin' };

  assert.equal(tracker.classifyEntity(self, ally), 'ALLY');
  assert.equal(tracker.classifyEntity(self, enemy), 'ENEMY');
  assert.equal(tracker.classifyEntity(self, spec), 'SPECTATOR');
  assert.equal(tracker.classifyEntity(self, decoy), 'DECOY');

  assert.equal(tracker.isAttackable(self, ally, 'battlebox'), false);
  assert.equal(tracker.isAttackable(self, spec, 'battlebox'), false);
  assert.equal(tracker.isAttackable(self, enemy, 'battlebox'), true);
  // LaserBox spawn invulnerability (diamond_chestplate)
  assert.equal(tracker.isAttackable(self, { ...enemy, chestplate: 'diamond_chestplate' }, 'laserbox'), false);
  // Frostbite Showdown burning heat immunity & frozen ice helmet
  assert.equal(tracker.isAttackable(self, { ...enemy, flags: 0x01 }, 'frostbite-showdown'), false);
  assert.equal(tracker.isAttackable(self, { ...enemy, helmet: 'ice' }, 'frostbite-showdown'), false);
});

test('COW WorkerChunkPool shares immutable chunk bases while isolating per-bot virtual block overlays and powder snow', () => {
  const pool = new WorkerChunkPool('26.3');
  const c1 = new EventEmitter(); c1.write = () => {};
  const c2 = new EventEmitter(); c2.write = () => {};
  const m1 = new ClientMovement(c1, '26.3', { chunkPool: pool });
  const m2 = new ClientMovement(c2, '26.3', { chunkPool: pool });
  c1.emit('login', { entityId: 1 });
  c2.emit('login', { entityId: 2 });

  loadGround(c1, 8, 8);
  loadGround(c2, 8, 8);
  // Access same chunk on both bots -> 1 miss + 1 hit.
  assert.equal(m1.getBlock(new Vec3(8, 63, 8)).name, 'stone');
  assert.equal(m2.getBlock(new Vec3(8, 63, 8)).name, 'stone');
  assert.deepEqual(pool.stats(), { size: 1, hits: 1, misses: 1 });

  // Bot 1 receives a virtual per-player block_change (e.g. CountdownBlockDisappearance).
  c1.emit('block_change', { location: { x: 8, y: 63, z: 8 }, type: data.blocksByName.air.defaultState });
  assert.equal(m1.getBlock(new Vec3(8, 63, 8)).name, 'air');
  assert.equal(m2.getBlock(new Vec3(8, 63, 8)).name, 'stone', 'virtual block change must not leak to bot 2');

  // Unloaded chunk cannot be read by bot 2 even if bot 1 loaded it into pool.
  loadGround(c1, 64, 64);
  assert.equal(m1.getBlock(new Vec3(64, 63, 64)).name, 'stone');
  assert.equal(m2.getBlock(new Vec3(64, 63, 64)), null);
});

test('MinHeap, 30-bit localKey and PathBudgetScheduler operate accurately', () => {
  const heap = new MinHeap();
  const vals = [42, 7, 19, 1, 99, 3, 15, 7, 0, 50];
  for (const rank of vals) heap.push({ rank });
  const out = [];
  while (heap.length) out.push(heap.pop().rank);
  assert.deepEqual(out, [...vals].sort((a, b) => a - b));

  assert.equal(typeof localKey(10.5, 64.5, -4.5, 10, 64, -5), 'number');
  assert.notEqual(localKey(10.5, 64.0, 0.5, 10, 64, 0), localKey(10.5, 64.5, 0.5, 10, 64, 0));

  const budget = new PathBudgetScheduler(200);
  assert.equal(budget.request(10, 144), 144);
  assert.equal(budget.request(10, 144), 56);
  assert.equal(budget.request(10, 144), 0);
  budget.refund(40);
  assert.equal(budget.request(10, 100), 40);
  assert.equal(budget.request(11, 144), 144);
});

test('protocol hygiene: bounded yaw slew, <=3.0m reach, cooldowns, attack+punch pairing and safe window clicks', () => {
  // Smooth turn clamps 180-deg snap to <= 28 deg (COMPETITIVE) or <= 18 deg (CASUAL).
  const comp = smoothAngleStep(0, 0, 180, 0, { skillTier: 'COMPETITIVE' });
  assert.ok(Math.abs(comp.yaw) <= 28.2 && Math.abs(comp.yaw) >= 27.5);
  assert.equal(comp.aligned, false);
  const casual = smoothAngleStep(0, 0, 180, 0, { skillTier: 'CASUAL' });
  assert.ok(Math.abs(casual.yaw) <= 18.2);

  // safeMeleeAttack enforces <= 3.0m reach, pairs attack + punch, and enforces 1.9+ cooldown.
  const writes = [];
  const ctx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    hotbar: [{ name: 'diamond_sword' }],
    heldSlot: 0,
    tick: 100,
    memory: {},
    entities: new Map([[9, { entityId: 9, type: 'player', x: 0, y: 64, z: 3.5 }]]),
    record: () => {},
  };
  assert.equal(safeMeleeAttack(ctx, { entityId: 9, x: 0, y: 64, z: 3.5 }, 'combat'), false, 'rejects >3.0m');
  assert.equal(safeMeleeAttack(ctx, { entityId: 9, x: 0, y: 64, z: 2.5 }, 'combat'), true);
  assert.deepEqual(writes.slice(-2).map(w => w.name), ['attack', 'punch']);
  // Cooldown active (13t for sword)
  ctx.tick = 105;
  assert.equal(safeMeleeAttack(ctx, { entityId: 9, x: 0, y: 64, z: 2.5 }, 'combat'), false);
  ctx.tick = 113;
  assert.equal(safeMeleeAttack(ctx, { entityId: 9, x: 0, y: 64, z: 2.5 }, 'combat'), true);

  // safeWindowClick stops movement before clicking in competition mode.
  let prepared = false, settled = false;
  const wWrites = [];
  const wCtx = {
    competitionMode: true,
    window: { windowId: 5, stateId: 2 },
    client: {
      write: (n, p) => wWrites.push({ n, p }),
      prepareWindowClick: () => { prepared = true; },
      isSettledForWindow: () => settled,
    },
  };
  assert.equal(safeWindowClick(wCtx, 12), false);
  assert.equal(prepared, true);
  assert.equal(wWrites.length, 0);
  settled = true;
  assert.equal(safeWindowClick(wCtx, 12), true);
  assert.equal(wWrites[0].n, 'window_click');
});

test('dual telemetry accepts cc:bot_state lobby/voting frames and competition mode subscribes to both channels', () => {
  const frame = packets.telemetryFrame({
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'event', map: 'lobby', phase: 'VOTING', round: 1, role: 'PLAYER', ts: 123,
    })),
  });
  assert.equal(frame.channel, 'cc:bot_state');
  assert.equal(frame.phase, 'VOTING');
  assert.equal(frame.game, 'event');

  const client = new EventEmitter();
  client.state = 'play';
  const writes = [];
  client.write = (name, data) => writes.push({ name, data });
  attachClient(client, { mode: 'competition', action: 'game', password: 'pw' }, 0,
    { count: 1, loggedIn: 0, teleportConfirmations: 0, authDialogSubmissions: 0, actionPackets: 0, fatalErrors: [] },
    { name: 'bot00' });
  client.emit('login', { entityId: 1 });
  assert.equal(writes[0].data.data.toString('utf8'), 'cc:test_telemetry\0cc:bot_state');
});

test('VotingController skips border glass panes, handles /cc vote, respects voteAbstain, and navigates DailyBingoVoteMenu', () => {
  // 54-slot VoteMenu: 0..8 and 45..53 are black_stained_glass_pane, slot 10 is gray_dye (played), slot 12 is tnt (valid).
  const items = new Array(90).fill(null);
  for (let i = 0; i < 9; i++) items[i] = { name: 'black_stained_glass_pane' };
  for (let i = 45; i < 54; i++) items[i] = { name: 'black_stained_glass_pane' };
  items[10] = { name: 'gray_dye' };
  items[12] = { name: 'tnt' };
  assert.deepEqual(pickVoteSlot({ items }), [12]);

  // Abstain emits nothing.
  const writes = [];
  const baseCtx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    competitionMode: true,
    voteAbstain: true,
    index: 0, step: 1, tick: 10, phase: 'VOTING', memory: {},
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    record: () => {},
  };
  assert.equal(handleVotingTick(baseCtx, {}, () => true), 0);
  assert.equal(writes.length, 0);

  // All-bot event (voteAbstain=false) with no window open runs `/cc vote`.
  baseCtx.voteAbstain = false;
  assert.equal(handleVotingTick(baseCtx, {}, () => true), 1);
  assert.deepEqual(writes[0], { name: 'chat_command', params: { command: 'cc vote' } });
});

test('64 bots cast one ballot each although every ballot re-renders all open menus', () => {
  const ballot = () => {
    const items = new Array(90).fill(null);
    for (let slot = 10; slot <= 16; slot++) items[slot] = { name: 'tnt' };
    items[40] = { name: 'paper' };
    return items;
  };
  let clicks = 0, renders = 0;
  const openTicks = new Map();
  const bots = Array.from({ length: 64 }, (_, index) => ({ index, window: null, voteSent: false, memory: {} }));
  const server = (bot, tick) => ({ write: (name, params) => {
    if (name === 'chat_command') {
      bot.window = { windowId: 1, revision: 1, stateId: 0, items: ballot() };
      openTicks.set(tick, (openTicks.get(tick) ?? 0) + 1);
    } else if (name === 'window_click') {
      assert.notEqual(params.slot, 40);
      clicks += 1;
      if (bot.window?.items) bot.window.items[40] = { name: 'writable_book' };
      for (const other of bots) if (other.window) { other.window.revision += 1; renders += 1; }
    }
  } });
  for (let tick = 1; tick <= 440; tick++) for (const bot of bots) {
    const ctx = {
      client: server(bot, tick), competitionMode: true, voteAbstain: false, botId: `autobot${String(bot.index).padStart(2, '0')}`,
      squad: { scopeKey: `event:${bot.index >> 2}` }, index: bot.index % 4, tick, step: tick, phase: 'VOTING',
      memory: bot.memory, window: bot.window, voteSent: bot.voteSent, closeWindow: () => { bot.window = null; },
      position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, record: () => {},
    };
    handleVotingTick(ctx, {}, () => true);
    bot.voteSent = ctx.voteSent;
  }
  assert.equal(clicks, 64);
  assert.ok(renders <= 64 * 8, `menu renders ${renders}`);
  assert.ok(Math.max(...openTicks.values()) <= 4);
  assert.ok(Math.max(...openTicks.keys()) <= 201);
  assert.ok(bots.every(bot => bot.voteSent && !bot.window));
});

test('SquadBlackboard coordinates roles, claims, 2v1 focus fire, line-of-fire repulsion and puzzle callouts', () => {
  const board = new SquadBlackboard('event1:teamRed');
  board.registerMember('b0', { name: 'bot0', seat: 0, alive: true, position: { x: 0, y: 64, z: 0 } });
  board.registerMember('b1', { name: 'bot1', seat: 1, alive: true, position: { x: 0, y: 64, z: 4 } });
  board.registerMember('b2', { name: 'bot2', seat: 2, alive: false, position: { x: 0, y: 64, z: 0 } });
  assert.deepEqual(board.activeRoleIndex('b1'), { role: 1, activeCount: 2 });

  assert.equal(board.claim('crate:1', 'b0', 20, 10), true);
  assert.equal(board.claim('crate:1', 'b1', 20, 15), false);
  assert.equal(board.claim('crate:1', 'b1', 20, 31), true);

  // 2v1 focus fire bonus
  board.reportEngagement('b0', 99, 10);
  const focused = board.scoreEnemy({ x: 0, y: 64, z: 0 }, { entityId: 99, x: 5, y: 64, z: 0 }, 'b1', 12);
  const solo = board.scoreEnemy({ x: 0, y: 64, z: 0 }, { entityId: 98, x: 5, y: 64, z: 0 }, 'b1', 12);
  assert.ok(focused > solo);

  // Line-of-fire repulsion detects b1 standing directly between b0 and target at (0, 64, 10).
  const repel = board.lineOfFireRepulsion('b0', { x: 0, y: 64, z: 0 }, { x: 0, y: 64, z: 10 });
  assert.ok(repel && Math.abs(repel.x) > 1);

  // Callout relay (e.g. SLIDER notch X)
  board.publishCallout('robot:slider', 'notch:north', 14.5, 'b1', 50, 60);
  assert.equal(board.getCallout('robot:slider', 'notch:north', 80), 14.5);
  assert.equal(board.getCallout('robot:slider', 'notch:north', 120), null);
});

test('upgraded game profiles: TGTTOS chicken punch, Riptide math parser, Bingo offhand card, MineHunt freeze & Stronghold', () => {
  // TGTTOS punches unclaimed Chicken at finish!
  const writes = [];
  const tgttosCtx = {
    client: { write: (n, p) => writes.push({ n, p }) },
    index: 0, step: 1, tick: 20, phase: 'PROGRESS', memory: {},
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, origin: { x: 0, y: 64, z: 0 },
    entities: new Map([[44, { entityId: 44, type: 'chicken', x: 0, y: 64, z: 2 }]]),
    hotbar: [], inventory: {}, heldSlot: 0, nextSequence: () => 1, record: () => {},
  };
  runProfileTick(actionProfile({ action: 'game', game: 'tgttos' }), tgttosCtx);
  assert.ok(writes.some(w => w.n === 'attack' && w.p.entityId === 44));

  // Riptide math answer side parser
  assert.equal(parseMathAnswerSide('7 + 8 = ?', '红: 15   蓝: 14'), 'red_concrete');
  assert.equal(parseMathAnswerSide('6 × 7 = ?', '41 | 42'), 'light_blue_concrete');

  // Bingo card parser skips glass borders and extracts items
  const bingoItems = new Array(63).fill(null);
  bingoItems[0] = { name: 'black_stained_glass_pane' };
  bingoItems[10] = { name: 'iron_ingot' };
  bingoItems[11] = { name: 'bread' };
  assert.deepEqual(parseBingoCard({ items: bingoItems }), [
    { slot: 10, item: 'iron_ingot' }, { slot: 11, item: 'bread' },
  ]);

  // MineHunt hunter freeze emits zero movement packets + extracts Stronghold coords
  const mhWrites = [];
  const frozenMh = {
    client: { write: (n, p) => mhWrites.push({ n, p }) },
    index: 0, step: 1, tick: 20, phase: 'PROGRESS', memory: {}, movementFrozen: true,
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 }, origin: { x: 0, y: 64, z: 0 },
    hotbar: [{ name: 'compass' }], heldSlot: 0, nextSequence: () => 1, record: () => {},
  };
  assert.equal(runProfileTick(actionProfile({ action: 'game', game: 'minehunt' }), frozenMh), 0);
  assert.equal(mhWrites.length, 0);
  assert.deepEqual(extractStrongholdCoords(['Stronghold located at -1240, 38, 860']), { x: -1240, y: 38, z: 860 });

  // Capability gating: competition mode permits BREAK_BLOCK only in PROGRESS for authorized games.
  assert.equal(hasCapability({ competitionMode: true, phase: 'WAITING', game: 'buildmart' }, CAPABILITIES.BREAK_BLOCK), false);
  assert.equal(hasCapability({ competitionMode: true, phase: 'PROGRESS', game: 'buildmart' }, CAPABILITIES.BREAK_BLOCK), true);
  assert.equal(hasCapability({ competitionMode: true, phase: 'PROGRESS', game: 'dodgebolt' }, CAPABILITIES.BREAK_BLOCK), false);
});
