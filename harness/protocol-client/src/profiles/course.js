const { Vec3 } = require('vec3');
const packets = require('../packets');
const { findHotbar, selectSlot, planarDistance, aimAt, moveToward } = require('../squad/tactics');

const clamp = (x, low, high) => Math.max(low, Math.min(high, x));
const isIce = name => /^(?:blue_ice|packed_ice|ice|frosted_ice)$/.test(name);
const launch = name => name === 'red_wool' || name === 'orange_wool';
const bearing = yaw => (yaw + 90) * Math.PI / 180;
const yawOf = angle => angle * 180 / Math.PI - 90;
const delta = angle => Math.atan2(Math.sin(angle), Math.cos(angle));

function afterMove(ctx, fn) {
  if (ctx.afterMove) ctx.afterMove(fn);
  else fn();
}

function surfaceScore(block, wet) {
  switch (block?.name) {
    case 'red_glazed_terracotta': return 25;
    case 'red_wool': case 'orange_wool': return 18;
    case 'yellow_glazed_terracotta': case 'lime_glazed_terracotta': return 12;
    case 'water': case 'bubble_column': return wet ? 15 : 0;
    default: return block?.shapes?.length ? 4 : -20;
  }
}

// Only commit to a drop when the runway, headroom and open shaft are loaded.
function launchLedge(world, pos, angle) {
  let gap = 0;
  for (let d = 1; d <= 11; d++) {
    const at = new Vec3(Math.floor(pos.x + d * Math.cos(angle)), Math.floor(pos.y),
      Math.floor(pos.z + d * Math.sin(angle)));
    const air = dy => world.getBlock(at.offset(0, dy, 0))?.name === 'air';
    if (!air(0) || !air(1)) return false;
    if (!gap && world.getBlock(at.offset(0, -1, 0))?.shapes?.length) continue;
    if (![-1, -2, -3, -4].every(air)) return false;
    if (++gap === 3) return true;
  }
  return false;
}

// Score flight paths through the air, never the top surface of a cave roof.
// Missing columns stop a ray. A fork must offer room for the wings and
// enough distance to redirect the current horizontal velocity.
function tunnelFlight(world, pos, track, tick, finish) {
  const vel = world.player.vel;
  const speed = Math.hypot(vel.x, vel.z);
  const forward = bearing(track.spawnYaw);

  if (!track.tunnel) {
    if (tick < track.roofCheck) return false;
    track.roofCheck = tick + 4;
    for (let h = 2; h <= 32; h++) {
      const block = world.getBlock(new Vec3(Math.floor(pos.x), Math.floor(pos.y + h), Math.floor(pos.z)));
      if (block?.shapes?.length) { track.tunnel = true; break; }
    }
    if (!track.tunnel) return false;
    track.review = tick;
  }
  const distance = finish && planarDistance(pos, finish);
  if (finish && distance < 30) {
    track.angle = Math.atan2(finish.z - pos.z, finish.x - pos.x);
    track.slope = clamp((finish.y - pos.y) / Math.max(4, distance), -0.9, 0.2);
    if (distance < 8) track.slope = Math.max(-0.22, track.slope);
    return true;
  }
  if (tick < track.review) return true;
  track.review = tick + 3;
  // Many rays share the same first blocks. Cache only for this decision,
  // so new terrain and block changes are visible on the next review.
  const cells = new Map();
  function clear(x, y, z) {
    x = Math.floor(x);
    y = Math.floor(y);
    z = Math.floor(z);
    const key = (x * 128 + y) * 128 + z;
    let air = cells.get(key);
    if (air == null) {
      air = world.openAir ? world.openAir(x, y, z) : world.getBlock(new Vec3(x, y, z))?.shapes?.length === 0;
      cells.set(key, air);
    }
    return air;
  }
  const sideX = -Math.sin(forward), sideZ = Math.cos(forward);
  function open(x, y, z) {
    for (let h = -1; h <= 1; h++) {
      if (!clear(x, y + h, z) || !clear(x + sideX, y + h, z + sideZ)
        || !clear(x - sideX, y + h, z - sideZ)) return false;
    }
    return true;
  }
  const heading = speed > 0.2 ? Math.atan2(vel.z, vel.x) : forward;
  let best = -Infinity;
  for (const yaw of [0, -12, 12, -26, 26, -45, 45, -62, 62]) {
    const angle = forward + yaw * Math.PI / 180;
    const dx = Math.cos(angle), dz = Math.sin(angle);
    for (const slope of [-0.15, -0.10, -0.05, -0.26, 0.07, -0.4, 0.18, -0.6]) {
      let score = -Math.abs(yaw) * 0.13 - Math.abs(slope + 0.12) * 100
        - Math.abs(delta(angle - heading)) * 4;
      // Predict pitch and turn inertia with the same drag and lift as Elytra
      // physics. Check the swept path, including the 0.6-block gliding pose.
      let x = pos.x, y = pos.y + 0.3, z = pos.z;
      const v = { x: vel.x, y: vel.y, z: vel.z };
      let d = 0;
      for (let i = 0; i < 40 && d < 40; i++) {
        const pitch = tunnelPitch(v, slope) * Math.PI / 180;
        const c = Math.cos(pitch), s = Math.hypot(v.x, v.z);
        v.y += 0.08 * (0.75 * c * c - 1);
        const dive = Math.max(0, -v.y * 0.1 * c * c);
        const lift = Math.max(0, -s * Math.sin(pitch) * 0.04);
        v.y = (v.y + dive + lift * 3.2) * 0.98;
        const push = 0.9 * (dive - lift) + 0.1 * s;
        v.x = (0.9 * v.x + dx * push) * 0.99;
        v.z = (0.9 * v.z + dz * push) * 0.99;
        x += v.x;
        y += v.y;
        z += v.z;
        if (!clear(x, y, z) || !clear(x - v.x / 2, y - v.y / 2, z - v.z / 2)) break;
        if (i > 0 && (!open(x, y, z) || !open(x - v.x / 2, y - v.y / 2, z - v.z / 2))) break;
        const span = Math.min(s, 40 - d);
        d += span;
        score += 5 * span;
        for (const margin of [2, 4, 8]) {
          const bonus = span * (margin === 2 ? 0.85 : 0.45);
          if (clear(x, y + margin, z)) score += bonus;
          if (clear(x, y - margin, z)) score += bonus;
          if (clear(x - dz * margin, y, z + dx * margin)) score += bonus;
          if (clear(x + dz * margin, y, z - dx * margin)) score += bonus;
        }
      }
      if (score > best) {
        best = score;
        track.angle = angle;
        track.slope = slope;
      }
    }
  }
  return true;
}

function tunnelPitch(vel, slope) {
  const speed = Math.hypot(vel.x, vel.z);
  const error = vel.y - speed * slope;
  // Pitching up trades speed for lift. Avoid stalling while levelling out.
  if (error < -0.025) return clamp(error * 65, -28, 0);
  return clamp(70 * error + 105 * Math.sqrt(Math.max(0, -slope - 0.1)), 0, 65);
}

// Follow the local tangent instead of continually steering back to the spawn yaw.
function trackSector(ctx, glide, wet, finish, launchCourse) {
  const { memory: mem, position: pos, client: world, tick = 0 } = ctx;
  const spawnYaw = ctx.origin?.yaw ?? mem.track?.spawnYaw ?? pos.yaw ?? 0;
  let track = mem.track;
  if (!track || track.serial !== ctx.teleportSerial || track.spawnYaw !== spawnYaw) {
    mem.launchUntil = mem.elytraTick = 0;
    mem.tridentDrawnAt = null;
    track = mem.track = { serial: ctx.teleportSerial, spawnYaw, angle: bearing(spawnYaw), review: tick };
  }
  if (launchCourse && glide && (track.deckY == null || pos.y < track.deckY - 13)
      && tunnelFlight(world, pos, track, tick, finish)) {
    delete track.deckY;
    return track;
  }
  // On a flight start, scoring solid ground would turn the runner back onto the deck.
  if (launchCourse && !finish && !wet) {
    if (track.deckY == null && world.player.onGround && launchLedge(world, pos, bearing(spawnYaw))) {
      track.deckY = pos.y;
      track.angle = bearing(spawnYaw);
    }
    if (track.deckY != null && (glide || pos.y === track.deckY)
      && planarDistance(pos, ctx.origin ?? pos) < 48) return track;
  }
  delete track.deckY;
  if (tick < track.review) return track;
  track.review = tick + 3;
  let best = -Infinity, angle = track.angle, targetY = pos.y;
  const finishAngle = finish && Math.atan2(finish.z - pos.z, finish.x - pos.x);
  for (let sector = -6; sector <= 6; sector++) {
    const a = track.angle + sector * Math.PI / 12;
    let score = -Math.abs(sector) * 1.5;
    if (finish) score += Math.cos(a - finishAngle) * 18;
    let height = finish?.y ?? pos.y, top = -Infinity;
    for (const d of glide ? [4, 8, 14] : [1.5, 3.5, 6]) {
      const x = Math.floor(pos.x + d * Math.cos(a)), z = Math.floor(pos.z + d * Math.sin(a));
      let value = -20, y = pos.y;
      for (const dy of glide ? [0, 2, -2, 4, -4, -7, -10, -1, 1] : [-1, 0, -2, 1, -3]) {
        const point = new Vec3(x, Math.floor(pos.y) + dy, z);
        const block = world.getBlock(point);
        const v = surfaceScore(block, wet);
        if (v <= value) continue;
        if (v === 4 && (world.getBlock(point.offset(0, 1, 0))?.shapes?.length
          || world.getBlock(point.offset(0, 2, 0))?.shapes?.length)) continue;
        value = v;
        y = point.y + (glide && v === 4 ? 3 : 1);
      }
      score += value;
      if (value > -20 && value >= top) { top = value; height = y; }
    }
    if (score > best) { best = score; angle = a; targetY = height; }
  }
  track.angle += clamp(delta(angle - track.angle), -Math.PI / 3, Math.PI / 3);
  track.targetY = targetY;
  return track;
}

function glidePitch(vel, y, targetY) {
  const speed = Math.hypot(vel.x, vel.z);
  if (speed < 0.65) return 12;
  if (speed > 1 && y < targetY - 0.5) return -10;
  return clamp(3 * (y - targetY) + 9 * vel.y, -12, 18);
}

function runRace(ctx, profile, finish = null, launchCourse = false) {
  const { client: world, position: pos, memory: mem, tick = 0 } = ctx;
  const player = world.player;
  const at = new Vec3(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z));
  const under = world.getBlock(at.offset(0, -1, 0))?.name;
  const body = world.getBlock(at)?.name;
  const trident = findHotbar(ctx, i => i.name === 'trident');
  const equipped = ctx.inventory?.[6]?.name === 'elytra';
  const glide = equipped && !player.onGround && !player.isInWater;
  const track = trackSector(ctx, glide, trident >= 0 || player.dolphinsGrace > 0, finish, launchCourse && equipped);
  let pitch = 0, jump = false;
  if (launch(under) || launch(world.getBlock(at.offset(0, -2, 0))?.name)) mem.launchUntil = tick + 3;
  if (tick < mem.launchUntil) {
    pitch = -22;
  } else if (body === 'bubble_column' || under === 'bubble_column') {
    pitch = -45;
    jump = true;
  } else if (glide) {
    if (!world.serverGliding && player.vel.y < -0.08 && tick >= (mem.elytraTick ?? 0)) {
      packets.startElytraFlying(world, ctx.entityId);
      mem.elytraTick = tick + 8;
    }
    // Dive below the lip before levelling out. The tunnel roof is not a landing surface.
    if (track.deckY != null) {
      pitch = pos.y > track.deckY - 10 ? 55 : player.vel.y < -0.35 ? -12 : -3;
    } else if (track.tunnel) pitch = tunnelPitch(player.vel, track.slope);
    else pitch = glidePitch(player.vel, pos.y, track.targetY);
  } else if (track.deckY == null) {
    const ahead = at.offset(Math.floor(pos.x + Math.cos(track.angle) * 1.1) - at.x, 0,
      Math.floor(pos.z + Math.sin(track.angle) * 1.1) - at.z);
    const floor = world.getBlock(ahead.offset(0, -1, 0));
    const runway = player.onGround && player.control?.sprint && !player.isInWater && !equipped &&
      [1, 2, 3, 4, 5].every(d => {
        const cell = new Vec3(Math.floor(pos.x + Math.cos(track.angle) * d), at.y,
          Math.floor(pos.z + Math.sin(track.angle) * d));
        const below = world.getBlock(cell.offset(0, -1, 0));
        return below?.shapes?.length && !launch(below.name) && [0, 1, 2, 3].every(h =>
          world.getBlock(cell.offset(0, h, 0))?.shapes?.length === 0);
      });
    jump = runway || under === 'lime_glazed_terracotta' || (player.onGround && !launch(floor?.name)
      && (player.isCollidedHorizontally || (floor?.name === 'air' && !player.isInWater)));
  }
  if (trident >= 0 && player.isInWater && tick >= mem.launchUntil) {
    selectSlot(ctx, trident);
    pitch = -18;
    if (mem.tridentDrawnAt == null) {
      afterMove(ctx, () => {
        packets.useItem(world, ctx.nextSequence(), 0, { x: yawOf(track.angle), y: pitch });
        mem.tridentDrawnAt = tick;
        ctx.record('actionTypes', 'use-item');
      });
    }
  }
  if (mem.tridentDrawnAt != null && (tick - mem.tridentDrawnAt >= 11 || !player.isInWater || trident < 0)) {
    afterMove(ctx, () => {
      packets.releaseItem(world, ctx.nextSequence());
      mem.tridentDrawnAt = null;
    });
  }
  packets.positionLook(world, { ...pos, x: pos.x + Math.cos(track.angle) * 0.28,
    z: pos.z + Math.sin(track.angle) * 0.28, yaw: yawOf(track.angle), pitch }, player.onGround);
  if (!mem.sprinting && ctx.entityId != null) {
    packets.sprint(world, ctx.entityId, true);
    mem.sprinting = true;
    ctx.record('actionTypes', 'sprint');
  }
  if (jump) {
    packets.input(world, { forward: true, sprint: true, jump: true });
    ctx.record('actionTypes', 'jump');
  }
  ctx.record('actionTypes', 'move');
  ctx.record('actionTypes', 'look');
  ctx.record('mechanismPackets', profile.mechanism);
  return 1;
}

// Flood the connected, loaded ice. A hairpin may require travelling sideways
// or backwards before the next straight, so a single transverse scan is unsafe.
function iceRoute(world, pos, forward, finish) {
  const y = Math.floor(pos.y - 0.1);
  const start = new Vec3(Math.floor(pos.x), y, Math.floor(pos.z));
  const queue = [start], seen = new Set([0]), tiles = new Map();
  const offsets = [[0, 1], [1, 0], [0, -1], [-1, 0], [1, 1], [-1, 1], [1, -1], [-1, -1]];
  const tile = (p, key) => {
    if (!tiles.has(key)) {
      const floor = world.getBlock(p);
      const open = floor && world.getBlock(p.offset(0, 1, 0))?.shapes?.length === 0;
      tiles.set(key, !open ? 'blocked' : isIce(floor.name) ? 'ice' : 'gap');
    }
    return tiles.get(key);
  };
  const fx = Math.cos(forward), fz = Math.sin(forward);
  let best = start, score = -Infinity;
  for (let i = 0; i < queue.length && i < 4500; i++) {
    const p = queue[i];
    const dx = p.x - start.x, dz = p.z - start.z;
    const value = finish ? -planarDistance(p, finish) : dx * fx + dz * fz - 0.04 * Math.abs(dx * fz - dz * fx);
    if (value > score) { best = p; score = value; }
    for (const [sx, sz] of offsets) {
      const key = (dx + sx) * 256 + dz + sz;
      if (seen.has(key) || Math.max(Math.abs(dx + sx), Math.abs(dz + sz)) > 64) continue;
      let next = p.offset(sx, 0, sz);
      const cell = tile(next, key);
      if (cell === 'blocked') continue;
      if (cell === 'gap') {
        // The 1.375-wide hull can span one missing tile along a cardinal.
        // Require loaded ice on both sides and a clear swept path.
        if ((sx && sz) || tile(p, dx * 256 + dz) !== 'ice') continue;
        const across = key + sx * 256 + sz;
        if (seen.has(across)) continue;
        next = next.offset(sx, 0, sz);
        if (tile(next, across) !== 'ice') continue;
        seen.add(across);
      }
      seen.add(key);
      next.parent = p;
      queue.push(next);
    }
  }
  const route = [];
  for (let p = best; p !== start; p = p.parent) route.push(p.offset(0.5, 1, 0.5));
  return route.reverse();
}

function steerIce(ctx, finish) {
  const { client: world, position: pos, memory: mem, tick = 0 } = ctx;
  const boat = world.boat;
  const a = bearing(ctx.origin?.yaw ?? pos.yaw);
  if (mem.correction !== world.boatCorrection || !mem.route || tick >= mem.reviewIce) {
    mem.route = iceRoute(world, pos, a, finish);
    mem.correction = world.boatCorrection;
    mem.reviewIce = tick + 18;
  }
  const onIce = isIce(world.getBlock(new Vec3(pos.x, pos.y - 0.1, pos.z))?.name);
  while (mem.route.length && planarDistance(pos, mem.route[0]) < (onIce ? 4 : 0.75)) mem.route.shift();
  const goal = mem.route[0] ?? finish;
  const vx = boat?.vx ?? 0, vz = boat?.vz ?? 0;
  world.boatHeading = yawOf(goal ? Math.atan2(goal.z - pos.z - vz * 5, goal.x - pos.x - vx * 5) : a);
  if (!mem.boatSample || planarDistance(pos, mem.boatSample) >= 0.6)
    mem.boatSample = { ...pos, tick };
  const ahead = world.getBlock(new Vec3(Math.floor(pos.x + Math.cos(a)), Math.floor(pos.y),
    Math.floor(pos.z + Math.sin(a))));
  if (mem.boatPhase === 'DISMOUNT' || (finish && planarDistance(pos, finish) <= 12)
    || (tick - mem.boatSample.tick >= 20 && (ahead?.name?.includes('fence') || (finish && planarDistance(pos, finish) < 22)))) {
    mem.boatPhase = 'DISMOUNT';
    world.boatHeading = null;
    packets.input(world, { shift: true });
  } else mem.boatPhase = 'STEER';
}

function iceBoat(ctx, profile, goal, finish, boatSlot) {
  const { memory: mem, position: pos, client: world, tick = 0 } = ctx;
  if ((ctx.vehicleId ?? world.vehicleId) != null) {
    if (world.dismounting) return 0;
    steerIce(ctx, finish);
    ctx.record('mechanismPackets', profile.mechanism);
    return 1;
  }
  if (mem.boatPhase === 'DISMOUNT' || (finish && planarDistance(pos, finish) <= 10)) return null;
  let boat = null, nearest = 3.5;
  for (const e of ctx.entities?.values() || []) {
    if (e.dead || e.occupied || typeof e.type !== 'string' || !e.type.endsWith('_boat')) continue;
    const distance = Math.hypot(e.x - pos.x, e.y - pos.y, e.z - pos.z);
    if (distance <= nearest) { boat = e; nearest = distance; }
  }
  if (boat) {
    mem.boatPhase = 'MOUNT';
    if (aimAt(ctx, boat, 0.4) && tick >= (mem.mountAt ?? 0)) {
      afterMove(ctx, () => {
        if (!boat.occupied && !boat.dead && ctx.entities.get(boat.entityId) === boat && world.vehicleId == null) {
          packets.useEntity(world, boat.entityId, { x: 0, y: 0.4, z: 0 });
          ctx.record('actionTypes', 'entity-interact');
        }
      });
      mem.mountAt = tick + 6;
    }
    return 1;
  }
  if (tick < mem.boatTick) return 0;
  if (boatSlot < 0) return null;
  // A crowded start can block the BoatItem raycast. Vary the launch
  // distance and aim across adjacent lanes on subsequent attempts.
  const attempt = mem.placeAttempts ?? 0;
  const a = Math.atan2(goal.z - pos.z, goal.x - pos.x) + [0, 0, 0.45, -0.45][attempt % 4];
  // When several players stack at the same edge, BoatItem rejects a
  // ray starting inside another player. Walk onto clear ice and retry.
  if (attempt && attempt % 3 === 0 && tick >= (mem.retryFromIce ?? 0)) {
    const step = new Vec3(Math.floor(pos.x + 2 * Math.cos(a)), Math.floor(pos.y - 0.1),
      Math.floor(pos.z + 2 * Math.sin(a)));
    if (isIce(world.getBlock(step)?.name) && !world.getBlock(step.offset(0, 1, 0))?.shapes?.length) {
      moveToward(ctx, step.offset(0.5, 1, 0.5), 'ice-launch', profile.mechanism, { direct: true });
      mem.retryFromIce = tick + 10;
      mem.boatTick = tick + 3;
      return 1;
    }
  }
  const reach = attempt ? 2.9 : 1.8;
  const ice = new Vec3(Math.floor(pos.x + Math.cos(a) * reach), Math.floor(pos.y - 0.1),
    Math.floor(pos.z + Math.sin(a) * reach));
  if (!isIce(world.getBlock(ice)?.name)) {
    moveToward(ctx, goal, 'ice-approach', profile.mechanism);
    return 1;
  }
  mem.boatPhase = 'PLACE';
  selectSlot(ctx, boatSlot);
  if (!aimAt(ctx, ice.offset(0.5, 1, 0.5), 0)) return 1;
  afterMove(ctx, () => {
    packets.place(world, ice, ctx.nextSequence(), 1, 0, { x: 0.5, y: 1, z: 0.5 });
    // BoatItem performs its own block raycast on use.
    packets.useItem(world, ctx.nextSequence(), 0, { x: pos.yaw, y: pos.pitch });
    ctx.record('actionTypes', 'block-place');
    ctx.record('actionTypes', 'use-item');
    mem.placeAttempts = attempt + 1;
    mem.boatTick = tick + 10 + ctx.index % 7;
  });
  return 1;
}

module.exports = { runRace, iceBoat, glidePitch, surfaceScore, bearing };
