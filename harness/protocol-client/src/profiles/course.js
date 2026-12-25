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
    } else pitch = glidePitch(player.vel, pos.y, track.targetY);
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

function steerIce(ctx, finish) {
  const { client: world, position: pos, memory: mem, tick = 0 } = ctx;
  const boat = world.boat;
  const a = mem.iceAngle ?? bearing(ctx.origin?.yaw ?? pos.yaw);
  const fx = Math.cos(a), fz = Math.sin(a);
  const look = 5 + 4 * Math.hypot(boat?.vx ?? 0, boat?.vz ?? 0);
  let first = null, last = null;
  for (let i = -10; i <= 10; i++) {
    const p = new Vec3(Math.floor(pos.x + fx * look - fz * i), Math.floor(pos.y - 0.1),
      Math.floor(pos.z + fz * look + fx * i));
    if (!isIce(world.getBlock(p)?.name)) continue;
    first ??= i;
    last = i;
  }
  const offset = first == null ? 0 : (first + last) / 2;
  mem.iceAngle = a + Math.atan2(offset, look) * 0.4;
  const drift = (boat?.vz ?? 0) * fx - (boat?.vx ?? 0) * fz;
  const goal = finish && (first == null || planarDistance(pos, finish) < 22)
    ? Math.atan2(finish.z - pos.z, finish.x - pos.x) : a + Math.atan2(offset - drift * 6, look);
  world.boatHeading = yawOf(goal);
  if (!mem.boatSample || planarDistance(pos, mem.boatSample) >= 0.6)
    mem.boatSample = { ...pos, tick };
  const ahead = world.getBlock(new Vec3(Math.floor(pos.x + fx), Math.floor(pos.y), Math.floor(pos.z + fz)));
  if (mem.boatPhase === 'DISMOUNT' || (finish && planarDistance(pos, finish) <= 10)
    || (tick - mem.boatSample.tick >= 20 && (ahead?.name?.includes('fence') || (finish && planarDistance(pos, finish) < 22)))) {
    mem.boatPhase = 'DISMOUNT';
    world.boatHeading = null;
    packets.input(world, { shift: true });
  } else mem.boatPhase = 'STEER';
}

function iceBoat(ctx, profile, goal, finish, boatSlot) {
  const { memory: mem, position: pos, client: world, tick = 0 } = ctx;
  if ((ctx.vehicleId ?? world.vehicleId) != null) {
    if (!world.dismounting) steerIce(ctx, finish);
    ctx.record('mechanismPackets', profile.mechanism);
    return true;
  }
  if (mem.boatPhase === 'DISMOUNT' || (finish && planarDistance(pos, finish) <= 10)) return false;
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
        if (!boat.occupied && !boat.dead && ctx.entities.get(boat.entityId) === boat && world.vehicleId == null)
          packets.useEntity(world, boat.entityId, { x: 0, y: 0.4, z: 0 });
      });
      mem.mountAt = tick + 6;
    }
    return true;
  }
  if (tick < mem.boatTick) return true;
  if (boatSlot < 0) return false;
  const a = Math.atan2(goal.z - pos.z, goal.x - pos.x);
  const ice = new Vec3(Math.floor(pos.x + Math.cos(a) * 1.8), Math.floor(pos.y - 0.1),
    Math.floor(pos.z + Math.sin(a) * 1.8));
  if (!isIce(world.getBlock(ice)?.name)) {
    moveToward(ctx, goal, 'ice-approach', profile.mechanism);
    return true;
  }
  mem.boatPhase = 'PLACE';
  selectSlot(ctx, boatSlot);
  if (!aimAt(ctx, ice.offset(0.5, 1, 0.5), 0)) return true;
  afterMove(ctx, () => {
    packets.place(world, ice, ctx.nextSequence(), 1, 0, { x: 0.5, y: 1, z: 0.5 });
    // BoatItem performs its own block raycast on use.
    packets.useItem(world, ctx.nextSequence(), 0, { x: pos.yaw, y: pos.pitch });
    mem.boatTick = tick + 20;
  });
  return true;
}

module.exports = { runRace, iceBoat, glidePitch, surfaceScore, bearing };
