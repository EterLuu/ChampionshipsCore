const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { PathBudgetScheduler, GroundNavigator } = require('../navigation');
const { ClientMovement } = require('../movement');
const { attachClient } = require('../client');
const { loadGround } = require('./support/terrain');

test('PathBudgetScheduler transitions across 4 backpressure levels with 3-window recovery hysteresis', () => {
  const budget = new PathBudgetScheduler(512);
  assert.equal(budget.level, 'NORMAL');
  assert.equal(budget.budgetPerTick, 512);
  assert.equal(budget.cadenceMultiplier, 1);

  // Step down immediately on >25ms -> ELEVATED
  budget.observeLag(28);
  assert.equal(budget.level, 'ELEVATED');
  assert.equal(budget.budgetPerTick, 320);
  assert.equal(budget.cadenceMultiplier, 1);

  // Step down immediately on >35ms -> DEGRADED
  budget.observeLag(40);
  assert.equal(budget.level, 'DEGRADED');
  assert.equal(budget.budgetPerTick, 128);
  assert.equal(budget.cadenceMultiplier, 2);

  // Step down immediately on >50ms -> CRITICAL
  budget.observeLag(62);
  assert.equal(budget.level, 'CRITICAL');
  assert.equal(budget.budgetPerTick, 32);
  assert.equal(budget.cadenceMultiplier, 4);

  // Requires 3 consecutive low-lag windows to step up ONE level (CRITICAL -> DEGRADED).
  budget.observeLag(8);
  assert.equal(budget.level, 'CRITICAL');
  budget.observeLag(8);
  assert.equal(budget.level, 'CRITICAL');
  // A spike resets the recovery streak!
  budget.observeLag(55);
  assert.equal(budget.level, 'CRITICAL');
  assert.equal(budget.lowLagStreak, 0);

  budget.observeLag(10);
  budget.observeLag(10);
  assert.equal(budget.level, 'CRITICAL');
  budget.observeLag(10);
  assert.equal(budget.level, 'DEGRADED');
  assert.equal(budget.budgetPerTick, 128);
  assert.equal(budget.cadenceMultiplier, 2);

  // 3 more low-lag windows -> ELEVATED
  for (let i = 0; i < 3; i++) budget.observeLag(10);
  assert.equal(budget.level, 'ELEVATED');
  assert.equal(budget.budgetPerTick, 320);
  assert.equal(budget.cadenceMultiplier, 1);

  // 3 more low-lag windows -> NORMAL
  for (let i = 0; i < 3; i++) budget.observeLag(10);
  assert.equal(budget.level, 'NORMAL');
  assert.equal(budget.budgetPerTick, 512);
  assert.equal(budget.cadenceMultiplier, 1);
});

test('GroundNavigator routes approach pathfinding through PathBudgetScheduler instead of bypassing with 4096', () => {
  const client = new EventEmitter();
  client.write = () => {};
  const budget = new PathBudgetScheduler(512);
  budget.observeLag(60); // CRITICAL -> budget=32, maxApproach=32
  const movement = new ClientMovement(client, '26.3', { budgetScheduler: budget });
  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  const pos = { x: 8.5, y: 64, z: 8.5, yaw: 0, pitch: 0 };
  movement.teleport(pos, {});
  movement.tick(pos);
  movement.tick(pos);

  const requested = [];
  const origRequest = budget.request.bind(budget);
  budget.request = (tick, desired) => {
    requested.push(desired);
    return origRequest(tick, desired);
  };

  // Approach search must request maxApproach (32), never 4096!
  const approach = {
    canStand: () => true,
    canMine: () => false, // unreachable so search uses full budget
  };
  movement.navigator.heading(movement.player, { x: 14.5, y: 64, z: 8.5 }, 'mine', 10, approach);
  assert.deepEqual(requested, [32]);
  assert.equal(budget.remaining, 0);

  // Next bot on the same tick gets 0 budget (shared cap respected).
  const nav2 = new GroundNavigator(movement, budget);
  const res = nav2.heading(movement.player, { x: 14.5, y: 64, z: 8.5 }, 'mine', 10, approach);
  assert.equal(res, null);
});

test('client scales AI decision cadence by budgetScheduler.cadenceMultiplier while keeping 50ms tick_end and pong intact', () => {
  const client = new EventEmitter();
  client.state = 'play';
  const writes = [];
  client.write = (name, params) => writes.push({ name, params });

  const intervals = new Map();
  const timeouts = new Set();
  const timers = {
    setInterval(fn, ms) { intervals.set(fn, ms); return fn; },
    clearInterval(fn) { intervals.delete(fn); },
    setTimeout(fn) { timeouts.add(fn); return fn; },
    clearTimeout(fn) { timeouts.delete(fn); },
  };
  const budget = new PathBudgetScheduler(512);
  const state = { name: 'bot00' };
  const result = { actionPackets: 0, teleportConfirmations: 0, loggedIn: 0 };
  const stop = attachClient(client, {
    mode: 'competition',
    action: 'game',
    game: 'tntrun',
    budgetScheduler: budget,
  }, 0, result, state, timers);

  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  client.emit('position', { teleportId: 1, x: 8.5, y: 64, z: 8.5, yaw: 0, pitch: 0 });
  for (const fn of timeouts) { timeouts.delete(fn); fn(); }
  client.emit('custom_payload', {
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'tntrun', map: 'm', phase: 'PROGRESS', stage: 'PROGRESS',
      round: 1, role: 'PLAYER', ts: 100,
    })),
  });

  const runTicks = n => { for (let i = 0; i < n; i++) for (const fn of intervals.keys()) fn(); };

  // NORMAL (1x): tntrun cadenceMs=80 -> baseCadence=2 ticks. Over 20 ticks -> ~10 decisions.
  const beforeNormal = state.actionTypes.move || 0;
  runTicks(20);
  const normalMoves = (state.actionTypes.move || 0) - beforeNormal;

  // CRITICAL (4x): cadence becomes 2 * 4 = 8 ticks. Over 20 ticks -> ~2-3 decisions,
  // while tick_end STILL emits 20 times and ping->pong still responds immediately!
  budget.observeLag(80);
  assert.equal(budget.cadenceMultiplier, 4);
  const tickEndsBefore = writes.filter(w => w.name === 'tick_end').length;
  const beforeCritical = state.actionTypes.move || 0;
  runTicks(20);
  const criticalMoves = (state.actionTypes.move || 0) - beforeCritical;
  const tickEndsAfter = writes.filter(w => w.name === 'tick_end').length;

  assert.equal(tickEndsAfter - tickEndsBefore, 20, 'tick_end stays strictly 1 per 50ms tick');
  assert.ok(criticalMoves < normalMoves, `expected fewer AI decisions under CRITICAL (${criticalMoves} < ${normalMoves})`);

  client.emit('ping', { id: 777 });
  assert.ok(writes.some(w => w.name === 'pong' && w.params.id === 777), 'pong unaffected by backpressure');
  stop();
});

test('M22 staggered local ticks cannot refill worker budget or steal a claim', () => {
  const { SquadBlackboard } = require('../squad/blackboard');
  let bucket = 100;
  const clock = () => bucket;
  const budget = new PathBudgetScheduler(32, clock);
  const board = new SquadBlackboard('team', clock);
  const client = new EventEmitter();
  client.write = () => {};
  const world = new ClientMovement(client, '26.3');
  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  const pos = { x: 8.5, y: 64, z: 8.5, yaw: 0, pitch: 0 };
  world.teleport(pos, {});
  world.tick(pos);
  world.tick(pos);
  function search(localTick) {
    const nav = new GroundNavigator(world, budget);
    nav.heading(world.player, { x: 14, y: 64, z: 8 }, 'mine', localTick,
      { canStand: () => true, canMine: () => false });
  }
  search(15000);
  assert.equal(budget.remaining, 0);
  search(5);
  assert.equal(budget.tick, 100);
  assert.equal(budget.remaining, 0);
  assert.ok(board.claim('loot', 'a', 2, 5));
  assert.equal(board.claim('loot', 'b', 2, 15000), false);
  bucket++;
  assert.equal(board.ownerOf('loot', 18000), 'a');
  assert.equal(budget.request(undefined, 20), 20);
  bucket++;
  assert.equal(board.ownerOf('loot', 0), null);
});
