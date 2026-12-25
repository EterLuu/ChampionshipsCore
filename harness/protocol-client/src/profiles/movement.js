const { Vec3 } = require('vec3');
const packets = require('../packets');
const { Terrain } = require('../navigation');
const { runRace, iceBoat, bearing } = require('./course');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const {
  distanceTo,
  planarDistance,
  aimAt,
  selectSlot,
  findHotbar,
  safeMeleeAttack,
  moveToward,
  bridgeStep,
} = require('../squad/tactics');

function baseRunner(ctx, profile, opts = {}) {
  const pos = ctx.position;
  const heading = ((ctx.origin?.yaw ?? pos.yaw) + 90) * Math.PI / 180;
  const way = typeof ctx.walkingHeading === 'function'
    ? ctx.walkingHeading(heading, ctx.index % 2 ? -1 : 1)
    : { angle: heading, jump: false };
  if (way) {
    const stride = opts.stride ?? 0.27;
    pos.yaw = way.angle * 180 / Math.PI - 90;
    packets.positionLook(ctx.client, {
      ...pos,
      x: pos.x + Math.cos(way.angle) * stride,
      z: pos.z + Math.sin(way.angle) * stride,
      pitch: opts.pitch ?? pos.pitch ?? 0,
    }, true);
    ctx.record('actionTypes', 'move');
    ctx.record('mechanismPackets', profile.mechanism);
  }
  let emitted = !!way;
  if (profile.actions.includes('sprint') && !ctx.memory.sprinting && ctx.entityId != null) {
    packets.sprint(ctx.client, ctx.entityId, true);
    ctx.record('actionTypes', 'sprint');
    ctx.memory.sprinting = true;
    emitted = true;
  }
  const allowJump = opts.suppressJump !== true;
  if (allowJump && profile.actions.includes('jump')
      && (opts.forceJump || way?.jump || !profile.jumpEvery || (ctx.step || 0) % profile.jumpEvery === 0)) {
    packets.input(ctx.client, { forward: true, sprint: true, jump: true });
    ctx.record('actionTypes', 'jump');
    emitted = true;
  }
  if (way && profile.actions.includes('look')) ctx.record('actionTypes', 'look');
  if (profile.actions.includes('swing') && (ctx.step || 0) % (profile.jumpEvery || 20) === 0) {
    packets.swing(ctx.client, ctx.nextSequence());
    ctx.record('actionTypes', 'swing');
    emitted = true;
    ctx.record('mechanismPackets', profile.mechanism);
  }
  return Number(emitted);
}

// ---------------------------------------------------------------------------
// 9. Ace Race: Launch pad awareness (NO jump on RED/ORANGE_WOOL + upward pitch),
//    LIME_GLAZED_TERRACOTTA jump boost, Elytra glide, Riptide Trident in water.
// ---------------------------------------------------------------------------

function playAceRace(ctx, profile) {
  return ctx.client?.player && ctx.client.getBlock ? runRace(ctx, profile) : baseRunner(ctx, profile);
}

function playTGTTOS(ctx, profile) {
  const { client: world, tick = 0, memory: mem, position: pos } = ctx;
  const chickens = [...(ctx.entities?.values() || [])].filter(e =>
    e.type === 'chicken' && !e.dead && distanceTo(ctx, e) <= 128)
    .sort((a, b) => distanceTo(ctx, a) - distanceTo(ctx, b));
  const chicken = chickens.find(e => !ctx.squad?.claim ||
    ctx.squad.claim(`tgttos:chk:${e.entityId}`, ctx.botId, 40, tick)) ?? chickens[0];
  if (chicken) {
    const { x, y, z } = chicken;
    ctx.squad?.publishCallout?.('tgttos:finish', 'pos', { x, y, z }, ctx.botId, tick, 120);
  }
  const finish = chicken ?? ctx.squad?.getCallout?.('tgttos:finish', 'pos', tick);
  const a = bearing(ctx.origin?.yaw ?? pos.yaw);
  const goal = finish ?? { x: pos.x + Math.cos(a) * 16, y: pos.y, z: pos.z + Math.sin(a) * 16 };
  if (mem.tgTeleport !== ctx.teleportSerial) {
    const dismounted = mem.boatPhase === 'DISMOUNT' && finish && planarDistance(pos, finish) < 24;
    mem.tgTeleport = ctx.teleportSerial;
    mem.boatPhase = mem.route = mem.boatSample = mem.bridgeSupport = mem.bridgeSample = null;
    mem.placeAttempts = mem.boatTick = mem.bridgeRecoverUntil = 0;
    if (dismounted) mem.boatPhase = 'DISMOUNT';
  }
  const boatSlot = findHotbar(ctx, i => i.name?.endsWith('_boat'));
  if (world?.player && world.getBlock) {
    const boatAction = iceBoat(ctx, profile, goal, finish, boatSlot);
    if (boatAction != null) return boatAction;
  }
  if (chicken && distanceTo(ctx, chicken) <= 3) {
    return Number(safeMeleeAttack(ctx, chicken, profile.mechanism, { reach: 3, height: 0.35, cooldownTicks: 6 }));
  }
  if (finish && (mem.boatPhase === 'DISMOUNT' || (ctx.inventory?.[6]?.name === 'elytra' && world?.player?.onGround))) {
    // The last ice lip drops to a lower platform. Ground A* cannot walk
    // across that edge, so keep running toward the visible birds.
    const yaw = Math.atan2(pos.x - finish.x, finish.z - pos.z) * 180 / Math.PI;
    packets.positionLook(world, { ...pos, x: finish.x, z: finish.z, yaw, pitch: 0 }, world.player.onGround);
    packets.sprint(world, ctx.entityId, true);
    return 1;
  }
  if (ctx.inventory?.[6]?.name === 'elytra' && world?.player && world.getBlock)
    return runRace(ctx, profile, finish, true);
  const blocks = item => /(_concrete|^cobblestone)$/.test(item?.name);
  const offhand = blocks(ctx.inventory?.[45]);
  const slot = findHotbar(ctx, blocks);
  if ((offhand || slot >= 0) && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK) && world?.player) {
    if (!offhand && !(tick < mem.bridgeRecoverUntil)) selectSlot(ctx, slot);
    if (bridgeStep(ctx, goal, offhand ? 1 : 0, profile.mechanism)) return 1;
    if (tick < mem.bridgeRecoverUntil) return 0;
  }
  if (finish || ctx.navigate) {
    return Number(moveToward(ctx, goal, 'tgttos-finish', profile.mechanism, { parkour: true }));
  }
  return baseRunner(ctx, profile);
}

function forwardPlatform(ctx, course, wide) {
  const pos = ctx.position, { fx, fz, start } = course;
  const terrain = new Terrain(ctx.client, Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z));
  let best = null, highest = -Infinity;
  const radius = wide ? 15 : 5;
  for (let forward = 1; forward <= (wide ? 16 : 9); forward++) {
    for (let side = -radius; side <= radius; side++) {
      const x = Math.floor(pos.x + forward * fx - side * fz) + 0.5;
      const z = Math.floor(pos.z + forward * fz + side * fx) + 0.5;
      const lateral = Math.abs((x - start.x) * fz - (z - start.z) * fx);
      const score = forward - 0.65 * Math.abs(side) - 3 * Math.max(0, lateral - 11);
      if (score <= highest) continue;
      const stand = terrain.landing(x, z, pos.y, 3) ?? terrain.landing(x, z, pos.y + 3);
      if (!stand) continue;
      best = stand;
      highest = score;
    }
  }
  return best ?? { x: pos.x + fx * 8, y: pos.y, z: pos.z + fz * 8 };
}

function playParkourWarrior(ctx, profile) {
  const { tick = 0, memory: mem, position: pos } = ctx;
  const a = bearing(ctx.origin?.yaw ?? pos.yaw);
  const course = mem.course ??= { start: { ...pos }, fx: Math.cos(a), fz: Math.sin(a) };
  const marker = /checkpoint|检查点|存档点|记录点|存档成功/i;
  const notices = [ctx.lastToast, ctx.lastTitle, ctx.lastSubtitle, ctx.lastActionBar,
    (ctx.recentChat || []).findLast(text => marker.test(text))];
  const checkpoint = notices.some((text, i) => text !== course.notices?.[i] && marker.test(text));
  course.notices = notices;
  if (!course.anchor || course.serial !== ctx.teleportSerial || checkpoint) {
    course.anchor = { ...pos };
    course.serial = ctx.teleportSerial;
    course.progress = 0;
    course.since = tick;
    course.goal = null;
    course.backAt = null;
    ctx.client.navigator?.reset();
  }
  const progress = (pos.x - course.anchor.x) * course.fx + (pos.z - course.anchor.z) * course.fz;
  if (progress > course.progress + 1.5) {
    course.since = tick;
    course.progress = progress;
  }
  const stalled = tick - course.since >= 120;
  const lowTime = Number.isFinite(ctx.timerRemaining) && ctx.timerRemaining <= 45;
  if (ctx.hotbar?.[8]?.name === 'barrier' && (course.backAt != null || (lowTime && stalled))) {
    if (course.backAt == null || tick >= course.backAt) {
      selectSlot(ctx, 8);
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: pos.yaw, y: pos.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      if (course.backAt != null) { course.since = tick; course.backAt = null; }
      else course.backAt = tick + 8;
      return 1;
    }
    return 0;
  }
  if (!ctx.client?.getBlock || !ctx.navigate) return baseRunner(ctx, profile);
  if (!course.goal || (ctx.client.player?.onGround && (tick >= course.review ||
      planarDistance(pos, course.goal) < 0.75 || stalled !== course.wide))) {
    course.wide = stalled;
    course.goal = forwardPlatform(ctx, course, stalled);
    course.review = tick + 16;
  }
  return Number(moveToward(ctx, course.goal, 'parkour-course', profile.mechanism, { parkour: true, strictNav: true }));
}

// ---------------------------------------------------------------------------
// 12. TNT Run: Auto-equip inventory ELYTRA before 90s removal, 4-quadrant
//     squad spread, perimeter/connected-tile survival, TNTPrimed evasion.
// ---------------------------------------------------------------------------

function playTNTRun(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const world = ctx.client;

  // Only the server's armor slot confirms a successful right-click equip.
  const mem = ctx.memory;
  mem.elytraEquipped = ctx.inventory?.[6]?.name === 'elytra';
  if (!mem.elytraEquipped && world?.player && tick >= (mem.equipReady ?? 0)) {
    const slot = findHotbar(ctx, i => i.name === 'elytra');
    if (slot >= 0 && selectSlot(ctx, slot)) {
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      mem.equipReady = tick + 12;
      return 1;
    }
  }
  if (mem.elytraEquipped && world?.player && !world.serverGliding && !world.player.onGround
      && world.player.vel?.y < -0.25 && tick >= (mem.glideReady ?? 0)
      && packets.startElytraFlying(world, ctx.entityId)) mem.glideReady = tick + 10;

  // Score candidate headings on live floor blocks: avoid holes, decaying tiles, and falling TNTPrimed!
  if (world?.player && typeof world.getBlock === 'function') {
    const feet = world.player.pos;
    const floorY = Math.floor(feet.y) - 1;
    const tnts = [...(ctx.entities?.values() || [])].filter(e => e.type === 'tnt' && distanceTo(ctx, e) < 10);
    const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
    const quadAngle = (role * Math.PI / 2) + Math.PI / 4;

    let bestAngle = null, bestScore = -Infinity, needJump = false;
    for (let i = 0; i < 16; i++) {
      const a = (i * Math.PI) / 8;
      let solidCount = 0;
      let gapAt1 = false;
      for (const dist of [1.2, 2.4, 3.6]) {
        const bx = Math.floor(feet.x + Math.cos(a) * dist);
        const bz = Math.floor(feet.z + Math.sin(a) * dist);
        const block = world.getBlock(new Vec3(bx, floorY, bz));
        if (block && block.shapes?.length > 0) solidCount += 1;
        else if (dist === 1.2) gapAt1 = true;
      }
      if (solidCount === 0) continue;
      let score = solidCount * 10 - (gapAt1 ? 4 : 0);
      // Slight quadrant preference so 4 teammates don't cut each other's tiles.
      score += 2.0 * Math.cos(a - quadAngle);
      // Evade falling TNTPrimed.
      for (const tnt of tnts) {
        const nx = feet.x + Math.cos(a) * 2.5, nz = feet.z + Math.sin(a) * 2.5;
        const d = Math.hypot(nx - tnt.x, nz - tnt.z);
        if (d < 5) score -= (5 - d) * 6;
      }
      if (score > bestScore) {
        bestScore = score;
        bestAngle = a;
        needJump = gapAt1 && solidCount >= 1;
      }
    }
    if (bestAngle != null) {
      const yaw = bestAngle * 180 / Math.PI - 90;
      ctx.position.yaw = yaw;
      packets.positionLook(ctx.client, {
        ...ctx.position,
        x: ctx.position.x + Math.cos(bestAngle) * 0.27,
        z: ctx.position.z + Math.sin(bestAngle) * 0.27,
        yaw,
      }, true);
      ctx.record('actionTypes', 'move');
      if (!ctx.memory.sprinting && ctx.entityId != null) {
        packets.sprint(ctx.client, ctx.entityId, true);
        ctx.record('actionTypes', 'sprint');
        ctx.memory.sprinting = true;
      }
      if (needJump || (ctx.step || 0) % (profile.jumpEvery || 12) === 0) {
        packets.input(ctx.client, { forward: true, sprint: true, jump: true });
        ctx.record('actionTypes', 'jump');
      }
      if ((ctx.step || 0) % (profile.jumpEvery || 12) === 0) {
        packets.swing(ctx.client, ctx.nextSequence());
        ctx.record('actionTypes', 'swing');
      }
      ctx.record('mechanismPackets', profile.mechanism);
      return 1;
    }
  }

  return baseRunner(ctx, profile);
}

// ---------------------------------------------------------------------------
// 13. Riptide Rush: Moving block-raft 6-minigame gauntlet!
//     Solves PASS, MATH (Title/Subtitle RED vs LIGHT_BLUE concrete), RHYTHM
//     (LIME_CONCRETE shutters), COLOR_FLOOR (match held block), DODGE (mobs),
//     and SIDE_SWEEP / SIDE_MATH while staying on the moving raft deck.
// ---------------------------------------------------------------------------

function parseMathAnswerSide(title, subtitle) {
  const combined = `${title || ''} ${subtitle || ''}`.replace(/§./g, '').trim();
  const expr = combined.match(/(-?\d+)\s*([+\-×x*÷/])\s*(-?\d+)/);
  if (!expr) return null;
  const a = Number(expr[1]), op = expr[2], b = Number(expr[3]);
  const ans = op === '+' ? a + b : op === '-' ? a - b : (op === '÷' || op === '/') ? (b ? a / b : NaN) : a * b;
  if (!Number.isFinite(ans)) return null;
  // The title may also contain a level number. Only the final two options
  // are answers, including when an answer equals one of the operands.
  const choices = combined.replace(expr[0], '').match(/-?\d+/g)?.slice(-2).map(Number) || [];
  if (choices.length >= 2) {
    if (Math.abs(choices[0] - ans) < 1e-6) return 'red_concrete';
    if (Math.abs(choices[1] - ans) < 1e-6) return 'light_blue_concrete';
  }
  return null;
}

const REACTIONS = {
  CASUAL: { min: 11, max: 16, think: 5, decoy: 0.28, k: 6, jitter: 0.28 },
  STANDARD: { min: 8, max: 13, think: 4, decoy: 0.16, k: 4, jitter: 0.24 },
  COMPETITIVE: { min: 5, max: 9, think: 3, decoy: 0.07, k: 3, jitter: 0.20 },
  PRO: { min: 4, max: 6, think: 2, decoy: 0.02, k: 2, jitter: 0.16 },
};

function sample(seed) {
  let hash = 2166136261;
  for (const c of seed) hash = Math.imul(hash ^ c.charCodeAt(0), 16777619);
  hash = Math.imul(hash ^ (hash >>> 16), 0x7feb352d);
  hash = Math.imul(hash ^ (hash >>> 15), 0x846ca68b);
  return ((hash ^ (hash >>> 16)) >>> 0) / 4294967296;
}

function planCue(ctx, key, block, math, anchor) {
  const { client: world, memory, tick = 0 } = ctx;
  const tier = REACTIONS[String(ctx.skillTier).toUpperCase()] ?? REACTIONS.STANDARD;
  memory.cueNumber = (memory.cueNumber ?? 0) + 1;
  const seed = [ctx.botId ?? ctx.index, key, memory.cueNumber].join('/');
  const draw = label => sample(seed + '/' + label);
  const seconds = !math && ctx.lastTitle?.match(/(\d+\.\d+|\d+(?=\s*(?:秒|s)))/i)?.[1];
  const remainingWindow = ctx.remainingWindow ?? (seconds ? Number(seconds) * 20 : 40);
  const limit = Math.max(0, Math.floor(remainingWindow * 0.42));
  const hesitate = draw('decoy') < tier.decoy ? Math.min(3, Math.max(0, limit - tier.min)) : 0;
  const delay = Math.min(limit - hesitate, tier.min + Math.floor(draw('delay') * (tier.max - tier.min + 1))
    + (math ? tier.think : 0));
  const tiles = [];
  const allies = ctx.teammates?.(12) ?? [...(ctx.squad?.members?.values() || [])]
    .filter(m => m.botId !== ctx.botId && m.alive && !m.spectator && m.position).map(m => m.position);
  const a = bearing(ctx.origin?.yaw ?? ctx.position.yaw);
  const crossX = Math.round(Math.sin(a)), crossZ = -Math.round(Math.cos(a));
  let left = 0, right = 0;
  for (let x = -8; x <= 8; x++) {
    for (let z = -8; z <= 8; z++) {
      const p = anchor.offset(x, 0, z);
      const floor = world.getBlock(p);
      if (math && x * crossZ === z * crossX && floor?.shapes?.length) {
        const lateral = x * crossX + z * crossZ;
        left = Math.max(left, lateral);
        right = Math.min(right, lateral);
      }
      if (floor?.name !== block) continue;
      const tile = p.offset(0.5, 1, 0.5);
      const crowd = allies.reduce((sum, m) => sum + Math.max(0, 1.6 - planarDistance(m, tile)), 0);
      tiles.push({ tile, cost: planarDistance(ctx.position, tile) + crowd });
    }
  }
  // Generated math gates can mark the sides on an overhead bar instead of the deck.
  if (math && !tiles.length) {
    const side = block === 'red_concrete' ? 1 : -1;
    const middle = Math.round((left + right) / 2);
    for (let d = 1; d <= 3; d++) {
      const lateral = middle + d * side;
      if (lateral < right || lateral > left) break;
      const tile = anchor.offset(0.5 + crossX * lateral, 1, 0.5 + crossZ * lateral);
      tiles.push({ tile, cost: d });
    }
  }
  tiles.sort((a, b) => a.cost - b.cost);
  const k = Math.min(tier.k, tiles.length);
  const chosen = tiles[Math.floor(draw('rank') * k)]?.tile;
  const jitter = axis => (2 * draw(axis) - 1) * tier.jitter;
  const goal = chosen?.offset(jitter('x'), 0, jitter('z'));
  return { key, anchor, tiles, goal, delay, hesitate, start: tick, ready: tick + delay, math, axis: a };
}

function followCue(ctx, profile, block, math) {
  const { client: world, tick = 0, memory } = ctx;
  // Keep probes fixed in world space so walking to another tile cannot restart a cue.
  let cue = memory.cue;
  const anchor = cue && !math && !cue.math ? cue.anchor : world.player.pos.floored().offset(0, -1, 0);
  const signature = math ? [ctx.lastTitle, ctx.lastSubtitle] :
    [ctx.lastActionBar?.match(/\d+\s*\/\s*\d+/)?.[0], ...[[0, 0], [-2, 1], [2, -1], [0, 2], [0, -2]]
      .map(([x, z]) => world.getBlock(anchor.offset(x, 0, z))?.name)];
  const key = [block, ...signature].join('|');
  if (cue?.key !== key) cue = memory.cue = planCue(ctx, key, block, math, anchor);
  if (tick === cue.start || tick < cue.ready) return 0;
  if (!cue.goal) return null;
  if (tick < cue.ready + cue.hesitate) {
    const dx = cue.goal.x - ctx.position.x, dz = cue.goal.z - ctx.position.z;
    aimAt(ctx, { x: ctx.position.x - dz, z: ctx.position.z + dx }, 1.62);
    return 1;
  }
  // Math gates cross a moving raft. Preserve the chosen lateral lane as
  // the raft advances instead of running back to the original world cell.
  const goal = cue.goal.clone();
  if (math) {
    const fx = Math.cos(cue.axis), fz = Math.sin(cue.axis);
    const advance = Math.max(0, (ctx.position.x - goal.x) * fx + (ctx.position.z - goal.z) * fz);
    goal.translate(fx * advance, 0, fz * advance);
  }
  const d = planarDistance(ctx.position, goal);
  return Number(d > 0.14 && moveToward(ctx, goal, math ? 'riptide-math' : 'riptide-color', profile.mechanism,
    { sprint: d > 1.2, sneak: d < 0.7, direct: d < 1.2 }));
}

function playRiptide(ctx, profile) {
  const world = ctx.client;
  if (world?.player && typeof world.getBlock === 'function') {
    const feet = world.player.pos;
    const floorY = Math.floor(feet.y) - 1;
    const x0 = Math.floor(feet.x), z0 = Math.floor(feet.z);

    // 1. DODGE stage: evade sliding/falling hostile mobs on raft!
    const hostiles = [...(ctx.entities?.values() || [])].filter(e =>
      ['zombie', 'husk', 'skeleton', 'spider', 'creeper'].includes(e.type) && distanceTo(ctx, e) < 8);
    if (hostiles.length) {
      let best = null, bestSafety = -Infinity;
      for (let dx = -4; dx <= 4; dx++) {
        for (let dz = -4; dz <= 4; dz++) {
          const b = world.getBlock(new Vec3(x0 + dx, floorY, z0 + dz));
          if (!b || !b.shapes?.length || b.name === 'water' || b.name === 'lava') continue;
          const px = x0 + dx + 0.5, pz = z0 + dz + 0.5;
          const safety = Math.min(...hostiles.map(h => Math.hypot(h.x - px, h.z - pz)));
          if (safety > bestSafety) { bestSafety = safety; best = { x: px, y: feet.y, z: pz }; }
        }
      }
      if (best) {
        return Number(moveToward(ctx, best, 'riptide-dodge', profile.mechanism, { stride: 0.28, sprint: true }));
      }
    }

    const held = ctx.hotbar?.[0];
    const color = held?.itemCount >= 32 && held.name === ctx.hotbar?.[1]?.name && held.name;
    const math = !color && parseMathAnswerSide(ctx.lastTitle, ctx.lastSubtitle);
    if (color || math) {
      const emitted = followCue(ctx, profile, color || math, !!math);
      if (emitted != null) return emitted;
    } else ctx.memory.cue = null;

    // 4. PASS / RHYTHM / SIDE_SWEEP: find nearest open passable column on the raft deck ahead.
    const heading = ((ctx.origin?.yaw ?? ctx.position.yaw) + 90) * Math.PI / 180;
    const fx = Math.cos(heading), fz = Math.sin(heading);
    const lx = -fz, lz = fx;
    let openGoal = null, bestScore = -Infinity;
    for (let lat = -5; lat <= 5; lat++) {
      const tx = Math.floor(feet.x + fx * 3 + lx * lat);
      const tz = Math.floor(feet.z + fz * 3 + lz * lat);
      const deck = world.getBlock(new Vec3(tx, floorY, tz));
      const body = world.getBlock(new Vec3(tx, floorY + 1, tz));
      const head = world.getBlock(new Vec3(tx, floorY + 2, tz));
      if (!deck || !deck.shapes?.length || deck.name === 'water') continue;
      if (body?.shapes?.length || head?.shapes?.length) continue;
      const topIndicator = world.getBlock(new Vec3(tx, floorY + 4, tz));
      const bonus = topIndicator?.name === 'lime_concrete' ? 10 : topIndicator?.name === 'red_concrete' ? -10 : 0;
      const score = bonus - Math.abs(lat);
      if (score > bestScore) {
        bestScore = score;
        openGoal = { x: tx + 0.5, y: feet.y, z: tz + 0.5 };
      }
    }
    if (openGoal) {
      moveToward(ctx, openGoal, 'riptide-pass', profile.mechanism, { stride: 0.28, sprint: true });
      if ((ctx.step || 0) % (profile.jumpEvery || 8) === 0) {
        packets.input(ctx.client, { forward: true, sprint: true, jump: true });
        ctx.record('actionTypes', 'jump');
      }
      return 1;
    }
  }

  return baseRunner(ctx, profile);
}

// ---------------------------------------------------------------------------
// 14. Parkour Tag: Prep wall-button chaser volunteer, GroundNavigator chase &
//     escape, coordinated staggered ENDER_EYE reveals and FEATHER burst.
// ---------------------------------------------------------------------------

function playParkourTagPrep(ctx) {
  const world = ctx.client;
  if (!world?.player || typeof world.getBlock !== 'function') return 0;
  const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
  if (role !== 0 || ctx.memory.chaserClicked) return 0;
  const x0 = Math.floor(world.player.pos.x), y0 = Math.floor(world.player.pos.y), z0 = Math.floor(world.player.pos.z);
  for (let x = x0 - 8; x <= x0 + 8; x++) {
    for (let y = y0 - 2; y <= y0 + 3; y++) {
      for (let z = z0 - 8; z <= z0 + 8; z++) {
        const pos = new Vec3(x, y, z);
        const b = world.getBlock(pos);
        if (b && /_button$/.test(b.name)) {
          if (distanceTo(ctx, pos.offset(0.5, 0.5, 0.5)) <= 3.5) {
            aimAt(ctx, pos.offset(0.5, 0.5, 0.5), 0);
            packets.interactBlock(ctx.client, pos, ctx.nextSequence(), 1);
            ctx.record('actionTypes', 'block-interact');
            ctx.record('mechanismPackets', 'tag-chase');
            ctx.memory.chaserClicked = true;
          } else {
            moveToward(ctx, pos.offset(0.5, 0, 0.5), 'pt-button', 'tag-chase', { stride: 0.25, sprint: false });
          }
          return 1;
        }
      }
    }
  }
  return 0;
}

function playParkourTag(ctx, profile) {
  const kit = ctx.hotbar?.[0]?.name;
  if (kit !== 'feather' && kit !== 'ender_eye') return 0;
  const tick = ctx.tick ?? 0;
  const chaser = kit === 'feather';

  let opponent = null, closest = 48;
  for (const e of ctx.entities?.values() || []) {
    if (e.type !== 'player' || e.dead || e.entityId === ctx.entityId) continue;
    if (e.hand !== (chaser ? 'ender_eye' : 'feather')) continue;
    const d = distanceTo(ctx, e);
    if (d < closest) { closest = d; opponent = e; }
  }

  let acted = false;
  if (opponent && chaser && closest <= 2.9 && tick >= (ctx.memory.tagReady ?? 0)) {
    if (safeMeleeAttack(ctx, opponent, 'tag-chase', { reach: 2.9, cooldownTicks: 8 })) {
      ctx.memory.tagReady = tick + 8;
      acted = true;
    }
  } else if (opponent) {
    if (chaser) {
      acted = moveToward(ctx, opponent, `pt-chase-${opponent.entityId}`, 'tag-chase', { stride: 0.33, sprint: true });
    } else if (typeof ctx.fleeFrom === 'function' && ctx.client?.player) {
      const bearing = Math.atan2(ctx.position.z - opponent.z, ctx.position.x - opponent.x)
        + ((ctx.index ?? 0) % 3 - 1) * 0.45;
      const way = ctx.fleeFrom([opponent], bearing);
      if (way) {
        const yaw = way.angle * 180 / Math.PI - 90;
        ctx.position.yaw = yaw;
        packets.positionLook(ctx.client, {
          ...ctx.position,
          x: ctx.position.x + Math.cos(way.angle) * 0.27,
          z: ctx.position.z + Math.sin(way.angle) * 0.27,
          yaw,
        }, true);
        ctx.record('actionTypes', 'move');
        acted = true;
        if (way.jump) {
          packets.input(ctx.client, { forward: true, sprint: true, jump: true });
          ctx.record('actionTypes', 'jump');
        }
        ctx.record('mechanismPackets', 'tag-chase');
      } else {
        const dest = { x: 2 * ctx.position.x - opponent.x, y: ctx.position.y, z: 2 * ctx.position.z - opponent.z };
        acted = moveToward(ctx, dest, 'pt-flee', 'tag-chase', { stride: 0.26, sprint: true });
      }
    } else {
      const dest = { x: 2 * ctx.position.x - opponent.x, y: ctx.position.y, z: 2 * ctx.position.z - opponent.z };
      acted = moveToward(ctx, dest, 'pt-flee', 'tag-chase', { stride: 0.25, sprint: true });
    }
  } else {
    acted = baseRunner(ctx, profile);
  }

  // Smart tool usage: Escapees coordinate shared 200t ENDER_EYE cooldown across squad.
  const teamReady = chaser || !ctx.squad || ctx.squad.claim('pt:eye-cd', ctx.botId, 200, tick);
  if (teamReady && tick >= (ctx.memory.toolReady ?? 0)) {
    if (ctx.heldSlot !== 0) selectSlot(ctx, 0);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
    ctx.memory.toolReady = tick + 200;
    return 1;
  }
  return Number(acted);
}

module.exports = {
  baseRunner,
  playAceRace,
  playTGTTOS,
  playParkourWarrior,
  playTNTRun,
  playRiptide,
  parseMathAnswerSide,
  playParkourTagPrep,
  playParkourTag,
};
