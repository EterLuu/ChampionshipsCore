const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const data = require('minecraft-data')('26.3');
const { GAME_PROFILES, actionProfile, runProfileTick } = require('../profiles');
const { playDodgebolt, solveBowBallistic, assignDodgeboltArrows } = require('../profiles/combat');
const { SquadBlackboard } = require('../squad/blackboard');
const { attachClient } = require('../client');
const { loadGround } = require('./support/terrain');

const DB_PROFILE = actionProfile({ action: 'game', game: 'dodgebolt' });

function simulateArrowFlight(shooterPos, yawDeg, pitchDeg, ticks) {
  const yaw = yawDeg * Math.PI / 180;
  const pitch = pitchDeg * Math.PI / 180;
  let vx = -Math.sin(yaw) * Math.cos(pitch) * 3.0;
  let vy = -Math.sin(pitch) * 3.0;
  let vz = Math.cos(yaw) * Math.cos(pitch) * 3.0;
  let x = shooterPos.x;
  let y = shooterPos.y + 1.62;
  let z = shooterPos.z;
  const whole = Math.floor(ticks);
  const frac = ticks - whole;
  for (let i = 0; i < whole; i++) {
    x += vx;
    y += vy;
    z += vz;
    vx *= 0.99;
    vy *= 0.99;
    vz *= 0.99;
    vy -= 0.05;
  }
  // Minecraft arrow collision sweeps continuously along the fractional tick segment.
  x += vx * frac;
  y += vy * frac;
  z += vz * frac;
  return { x, y, z };
}

test('dodgebolt profile cadenceMs is 50ms (every tick)', () => {
  assert.equal(GAME_PROFILES.dodgebolt.cadenceMs, 50);
});

test('solveBowBallistic accurately hits stationary and moving targets at 24m under Minecraft drag + gravity', () => {
  const shooter = { x: 0, y: 64, z: 0 };

  // Stationary target 24 blocks away on +Z
  const staticTarget = { x: 0, y: 64, z: 24 };
  const s1 = solveBowBallistic(shooter, staticTarget, { x: 0, y: 0, z: 0 });
  const impact1 = simulateArrowFlight(shooter, s1.yaw, s1.pitch, s1.flightTicks);
  const err1 = Math.hypot(impact1.x - staticTarget.x, impact1.y - (staticTarget.y + 1.15), impact1.z - staticTarget.z);
  assert.ok(err1 < 0.35, `stationary ballistic error too large: ${err1}`);

  // Laterally strafing target moving +0.2 blocks/tick on +X
  const movingTarget = { x: 0, y: 64, z: 24 };
  const vel = { x: 0.2, y: 0, z: 0 };
  const s2 = solveBowBallistic(shooter, movingTarget, vel);
  const impact2 = simulateArrowFlight(shooter, s2.yaw, s2.pitch, s2.flightTicks);
  const actualTargetAtImpact = {
    x: movingTarget.x + vel.x * s2.flightTicks,
    y: movingTarget.y + 1.15,
    z: movingTarget.z,
  };
  const err2 = Math.hypot(impact2.x - actualTargetAtImpact.x, impact2.y - actualTargetAtImpact.y, impact2.z - actualTargetAtImpact.z);
  assert.ok(err2 < 0.25, `moving-target ballistic error too large: ${err2}`);
  assert.ok(s2.yaw < -1, 'leads moving target in +X (negative yaw)');
});

test('Dodgebolt fixes Seat-0 claim-before-yield livelock and assigns 2 co-located arrows cleanly to 2 nearest unarmed teammates', () => {
  const squad = new SquadBlackboard('evt:red');
  // Seat 0 is farthest (dist 8), Seat 1 is closest (dist 2), Seat 2 is 2nd closest (dist 3), Seat 3 is dist 6.
  const bots = [
    { botId: 'bot0', seat: 0, pos: { x: 0, y: 64, z: 0 }, memory: {} },
    { botId: 'bot1', seat: 1, pos: { x: 0, y: 64, z: 6 }, memory: {} },
    { botId: 'bot2', seat: 2, pos: { x: 1, y: 64, z: 5 }, memory: {} },
    { botId: 'bot3', seat: 3, pos: { x: -4, y: 64, z: 2 }, memory: {} },
  ];
  for (const b of bots) {
    squad.registerMember(b.botId, { name: b.botId, seat: b.seat, alive: true, position: b.pos });
  }

  // Two co-located own-half arrows E1(10) and E2(11) at (0, 64, 8), plus an enemy-half arrow E3(12) at (0, 64, 20).
  const entities = new Map([
    [10, { entityId: 10, type: 'item', displayItem: 'arrow', x: 0, y: 64, z: 8 }],
    [11, { entityId: 11, type: 'item', displayItem: 'arrow', x: 0, y: 64, z: 8 }],
    [12, { entityId: 12, type: 'item', displayItem: 'arrow', x: 0, y: 64, z: 20 }],
    [99, { entityId: 99, type: 'player', x: 0, y: 64, z: 24 }], // enemy across court -> ownMaxProj = 11.5
  ]);

  // Pre-seed a stale claim on E1 held by Seat 0 to verify Seat 0 releases it when yielding!
  squad.claim('db:arrow:10', 'bot0', 30, 10);
  bots[0].memory.claimedArrowKey = 'db:arrow:10';

  const moves = new Map();
  // Run Seat 0 FIRST (this used to livelock by claiming E1 before yielding!).
  for (const b of bots) {
    const writes = [];
    const ctx = {
      client: { write: (name, params) => writes.push({ name, params }) },
      botId: b.botId,
      squad,
      index: b.seat,
      tick: 12,
      phase: 'PROGRESS',
      origin: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      position: { ...b.pos, yaw: 0, pitch: 0 },
      hotbar: [{ name: 'bow' }],
      heldSlot: 0,
      inventory: {},
      entities,
      enemies: () => [entities.get(99)],
      memory: b.memory,
      nextSequence: () => 1,
      record: () => {},
    };
    playDodgebolt(ctx, DB_PROFILE);
    moves.set(b.botId, writes.some(w => w.name === 'position_look'));
  }

  assert.equal(moves.get('bot0'), false, 'farthest Seat 0 yields cleanly');
  assert.equal(moves.get('bot3'), false, '4th-nearest Seat 3 yields cleanly');
  assert.equal(moves.get('bot1'), true, 'nearest Seat 1 claims E1 and moves');
  assert.equal(moves.get('bot2'), true, '2nd-nearest Seat 2 claims E2 and moves');
  assert.equal(squad.ownerOf('db:arrow:10', 12), 'bot1');
  assert.equal(squad.ownerOf('db:arrow:11', 12), 'bot2');
  assert.equal(squad.ownerOf('db:arrow:12', 12), null, 'enemy-half arrow never claimed');

  // Equal-distance tie-break favors lower seat deterministically.
  const ties = assignDodgeboltArrows(
    [{ entityId: 20, x: 0, z: 5 }, { entityId: 21, x: 0, z: 5 }],
    [
      { botId: 'b2', seat: 2, position: { x: 0, z: 0 } },
      { botId: 'b0', seat: 0, position: { x: 0, z: 0 } },
      { botId: 'b1', seat: 1, position: { x: 0, z: 0 } },
    ],
  );
  assert.equal(ties.get('b0').entityId, 20);
  assert.equal(ties.get('b1').entityId, 21);
  assert.equal(ties.has('b2'), false);
});

test('Dodgebolt retreats from front non-shoot zone / stowed action bar and evades pale_moss_carpet', () => {
  // 1. Holding arrow in front 2-block non-shoot zone retreats along -fwd (-Z when yaw=0).
  const writes1 = [];
  const ctx1 = {
    client: { write: (n, p) => writes1.push({ n, p }) },
    botId: 'bot0', index: 0, tick: 20, phase: 'PROGRESS',
    origin: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    position: { x: 0, y: 64, z: 10.5, yaw: 0, pitch: 0 }, // enemy at z=24 -> ownMax=11.5, shootMax=9.5
    hotbar: [{ name: 'bow' }], heldSlot: 0, inventory: { 36: { name: 'arrow' } },
    entities: new Map([[99, { entityId: 99, type: 'player', x: 0, y: 64, z: 24 }]]),
    enemies: () => [{ entityId: 99, type: 'player', x: 0, y: 64, z: 24 }],
    memory: {}, nextSequence: () => 1, record: () => {},
  };
  playDodgebolt(ctx1, DB_PROFILE);
  assert.equal(ctx1.memory.dbState, 'RETREAT_TO_SHOOT_ZONE');
  const move1 = writes1.find(w => w.n === 'position_look');
  assert.ok(move1 && move1.p.z < 10.5, 'retreats backward along -fwd');

  // 2. Action bar stashed message triggers retreat even without arrow in inventory.
  const writes2 = [];
  const ctx2 = {
    ...ctx1,
    client: { write: (n, p) => writes2.push({ n, p }) },
    inventory: {},
    position: { x: 0, y: 64, z: 9, yaw: 0, pitch: 0 },
    lastActionBar: '你的箭已收起，请退回射击区',
    memory: {},
  };
  playDodgebolt(ctx2, DB_PROFILE);
  assert.equal(ctx2.memory.dbState, 'RETREAT_TO_SHOOT_ZONE');
  assert.ok(writes2.some(w => w.n === 'position_look' && w.p.z < 9));

  // 3. Standing on pale_moss_carpet triggers EVADE_BORDER.
  const writes3 = [];
  const ctx3 = {
    ...ctx1,
    client: {
      player: { pos: new Vec3(0, 64, 5) },
      getBlock: () => ({ name: 'pale_moss_carpet', shapes: [] }),
      write: (n, p) => writes3.push({ n, p }),
    },
    position: { x: 0, y: 64, z: 5, yaw: 0, pitch: 0 },
    memory: {},
  };
  playDodgebolt(ctx3, DB_PROFILE);
  assert.equal(ctx3.memory.dbState, 'EVADE_BORDER');
  assert.ok(writes3.some(w => w.n === 'position_look'));
});

test('Dodgebolt dodges ONLY approaching airborne arrows and ignores arrows flying away', () => {
  const mkCtx = (arrow, memory = {}) => {
    const writes = [];
    const ctx = {
      client: { player: { pos: new Vec3(0, 64, 0) }, getBlock: () => ({ name: 'stone', shapes: [[0,0,0,1,1,1]] }), write: (n, p) => writes.push({ n, p }) },
      botId: 'bot0', index: 0, tick: 30, phase: 'PROGRESS',
      origin: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      hotbar: [{ name: 'bow' }], heldSlot: 0, inventory: {},
      entities: new Map([[50, arrow]]),
      enemies: () => [],
      memory, nextSequence: () => 1, record: () => {},
    };
    return { ctx, writes };
  };

  // Arrow at z=10 moving AWAY (vz = +2.5): dot(vArrow, pos - arrow) < 0 -> MUST NOT dodge!
  const away = mkCtx({ entityId: 50, type: 'arrow', x: 0, y: 64.5, z: 10, vx: 0, vy: 0, vz: 2.5 });
  playDodgebolt(away.ctx, DB_PROFILE);
  assert.notEqual(away.ctx.memory.dbState, 'DODGE_INCOMING');
  assert.equal(away.writes.length, 0);

  // Arrow at z=10 moving TOWARD bot (vz = -2.5): dot(vArrow, pos - arrow) > 0 -> DODGES!
  const incoming = mkCtx({ entityId: 50, type: 'arrow', x: 0, y: 64.5, z: 10, vx: 0, vy: 0, vz: -2.5 });
  playDodgebolt(incoming.ctx, DB_PROFILE);
  assert.equal(incoming.ctx.memory.dbState, 'DODGE_INCOMING');
  assert.ok(incoming.writes.some(w => w.n === 'position_look'));
});

test('Dodgebolt verifies world.useHand within 4 ticks and fires look BEFORE releaseItem in the same tick via afterMove', () => {
  // Part A: Server cancels onBowDraw -> world.useHand remains null after 4 ticks -> resets & retreats!
  const writesCancel = [];
  const cancelMemory = {};
  const cancelCtx = {
    client: { useHand: null, write: (n, p) => writesCancel.push({ n, p }) },
    botId: 'bot0', index: 0, tick: 10, phase: 'PROGRESS',
    origin: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    position: { x: 0, y: 64, z: 2, yaw: 0, pitch: 0 },
    hotbar: [{ name: 'bow' }], heldSlot: 0, inventory: { 36: { name: 'arrow' } },
    entities: new Map([[99, { entityId: 99, type: 'player', x: 0, y: 64, z: 24 }]]),
    enemies: () => [{ entityId: 99, type: 'player', x: 0, y: 64, z: 24 }],
    memory: cancelMemory, nextSequence: () => 1, record: () => {},
  };
  playDodgebolt(cancelCtx, DB_PROFILE);
  assert.equal(cancelMemory.drawnAt, 10);
  cancelCtx.tick = 14; // +4 ticks, world.useHand still null!
  playDodgebolt(cancelCtx, DB_PROFILE);
  assert.equal(cancelMemory.drawnAt, null, 'resets drawnAt when server cancelled bow draw');
  assert.equal(cancelMemory.dbState, 'RETREAT_TO_SHOOT_ZONE');

  // Part B: Full attachClient + ClientMovement packet ordering: look precedes block_dig(6) before tick_end!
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
  const state = { name: 'bot00' };
  const stop = attachClient(client, {
    mode: 'competition', action: 'game', game: 'dodgebolt', skillTier: 'COMPETITIVE',
  }, 0, { actionPackets: 0, teleportConfirmations: 0, loggedIn: 0 }, state, timers);

  client.emit('login', { entityId: 1 });
  loadGround(client, 8, 8);
  client.emit('position', { teleportId: 1, x: 8.5, y: 64, z: 8.5, yaw: 0, pitch: 0 });
  for (const fn of timeouts) { timeouts.delete(fn); fn(); }

  const stack = name => ({ itemCount: 1, itemId: data.itemsByName[name].id, components: [] });
  client.emit('custom_payload', {
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'dodgebolt', map: 'arena', phase: 'PROGRESS', stage: 'PROGRESS',
      round: 1, role: 'PLAYER', ts: 1000,
    })),
  });
  client.emit('set_player_inventory', { slotId: 0, contents: stack('bow') });
  client.emit('set_player_inventory', { slotId: 1, contents: stack('arrow') });
  client.emit('spawn_entity', { entityId: 99, type: data.entitiesByName.player.id, x: 10.5, y: 64, z: 28.5 });

  const stepTick = () => { for (const fn of intervals.keys()) fn(); };
  stepTick(); // tick 1: starts bow draw (use_item)
  assert.ok(writes.some(w => w.name === 'use_item'));
  // Server confirms bow draw via entity_metadata flag bit 0 (main hand active)!
  client.emit('entity_metadata', { entityId: 1, metadata: [{ key: 8, type: 'byte', value: 1 }] });

  // Advance 25 ticks so bow reaches full 20-tick charge and releases!
  let releaseIdx = -1;
  for (let i = 0; i < 25; i++) {
    // Slightly move enemy so look updates on release tick too!
    client.emit('entity_teleport', { entityId: 99, x: 10.5 + i * 0.05, y: 64, z: 28.5, flags: 0 });
    const startIdx = writes.length;
    stepTick();
    const tickPackets = writes.slice(startIdx);
    const digPos = tickPackets.findIndex(w => w.name === 'block_dig' && w.params.status === 6);
    if (digPos >= 0) {
      releaseIdx = digPos;
      const lookPos = tickPackets.findIndex(w => w.name === 'look' || w.name === 'position_look');
      const endPos = tickPackets.findIndex(w => w.name === 'tick_end');
      assert.ok(lookPos >= 0 && lookPos < digPos, `look (${lookPos}) must precede releaseItem (${digPos}) in same tick`);
      assert.ok(digPos < endPos, `releaseItem (${digPos}) must precede tick_end (${endPos}) in same tick`);
      break;
    }
  }
  assert.ok(releaseIdx >= 0, 'bow released within 25 ticks');
  stop();
});
