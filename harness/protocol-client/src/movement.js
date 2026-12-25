const { Vec3 } = require('vec3');
const packets = require('./packets');
const { GroundNavigator } = require('./navigation');
const { getAttributeValue } = require('@wp2508/prismarine-physics/lib/attribute');
const { Physics, PlayerState } = require('@wp2508/prismarine-physics');

// Return the first distance along a unit ray that crosses a box.
function rayHit(origin, direction, lower, upper, limit) {
  let near = 0, far = limit;
  for (const k of ['x', 'y', 'z']) {
    const d = direction[k];
    if (Math.abs(d) < 1e-9) {
      if (origin[k] < lower[k] || origin[k] > upper[k]) return Infinity;
      continue;
    }
    const a = (lower[k] - origin[k]) / d, b = (upper[k] - origin[k]) / d;
    near = Math.max(near, Math.min(a, b));
    far = Math.min(far, Math.max(a, b));
    if (near > far) return Infinity;
  }
  return near;
}

// Traverse just the voxels crossed by the ray, including partial collision shapes.
const sightCache = new WeakMap();
function hasLineOfSight(world, eye, targetPt, maxDist, tick = world.tickNumber ?? world.tick) {
  const start = new Vec3(eye.x, eye.y, eye.z);
  const target = new Vec3(targetPt.x, targetPt.y, targetPt.z);
  const ray = target.minus(start);
  const length = ray.norm();
  if (!Number.isFinite(length) || length > maxDist) return false;
  if (!length) return true;
  const cell = start.floored(), end = target.floored();
  const cached = sightCache.get(world);
  if (cached && tick >= cached.tick && tick - cached.tick < 2 &&
      cached.start.distanceSquared(start) < 0.04 && cached.target.distanceSquared(target) < 0.04
      && cached.cell.equals(cell) && cached.end.equals(end)) return cached.clear;
  const remember = clear => {
    if (Number.isFinite(tick)) sightCache.set(world, { tick, start, target, cell: start.floored(), end, clear });
    return clear;
  };
  const direction = ray.scaled(1 / length);
  const step = {}, next = {}, stride = {};
  for (const k of ['x', 'y', 'z']) {
    step[k] = Math.sign(direction[k]);
    stride[k] = Math.abs(1 / direction[k]);
    next[k] = step[k] ? (cell[k] + Number(step[k] > 0) - start[k]) / direction[k] : Infinity;
  }
  while (true) {
    const block = world.getBlock(cell);
    if (!block || block.shapes.some(([x0, y0, z0, x1, y1, z1]) =>
      rayHit(start, direction, cell.offset(x0, y0, z0), cell.offset(x1, y1, z1), length) < length))
      return remember(false);
    const t = Math.min(next.x, next.y, next.z);
    if (t >= length || cell.equals(end)) return remember(true);
    for (const k of ['x', 'y', 'z']) {
      if (next[k] > t + 1e-10) continue;
      cell[k] += step[k];
      next[k] += stride[k];
    }
  }
}

// Graceful mouse-like camera turn clamping + sensitivity-GCD quantization.
// Ensures human-like smooth turning (<= 32 deg/tick) instead of instant 180-deg snaps.
const DEFAULT_MOUSE_GCD = 0.15; // Vanilla ~50% sensitivity step (0.6*0.5+0.2)^3 * 1.2
const TIER_TURN_LIMITS = Object.freeze({
  CASUAL: 18,
  STANDARD: 24,
  COMPETITIVE: 28,
  PRO: 32,
});

function smoothAngleStep(currentYaw, currentPitch, targetYaw, targetPitch, opts = {}) {
  const maxTurn = Number.isFinite(opts.maxTurnDeg)
    ? opts.maxTurnDeg
    : (TIER_TURN_LIMITS[String(opts.skillTier || 'STANDARD').toUpperCase()] ?? 24);
  const gcd = Number.isFinite(opts.gcd) ? opts.gcd : DEFAULT_MOUSE_GCD;
  let dYaw = ((targetYaw - currentYaw) % 360 + 540) % 360 - 180;
  let dPitch = Math.max(-90, Math.min(90, targetPitch)) - currentPitch;
  const mag = Math.hypot(dYaw, dPitch);
  if (mag > maxTurn && mag > 1e-6) {
    const scale = maxTurn / mag;
    dYaw *= scale;
    dPitch *= scale;
  }
  if (gcd > 0) {
    dYaw = Math.round(dYaw / gcd) * gcd;
    dPitch = Math.round(dPitch / gcd) * gcd;
  }
  const yaw = Math.fround(currentYaw + dYaw);
  const pitch = Math.fround(Math.max(-90, Math.min(90, currentPitch + dPitch)));
  const aligned = Math.abs(((targetYaw - yaw) % 360 + 540) % 360 - 180) <= Math.max(3, gcd * 4)
    && Math.abs(Math.max(-90, Math.min(90, targetPitch)) - pitch) <= Math.max(3, gcd * 4);
  return { yaw, pitch, aligned };
}

// Copy sliced chunk payloads out of oversized zlib/Splitter ArrayBuffers so the
// 80-130 KiB parent buffer becomes immediately eligible for GC.
function detachChunkBytes(buf) {
  if (!(buf instanceof Uint8Array)) return buf;
  if (buf.buffer && buf.buffer.byteLength > buf.byteLength + 1024) {
    const detached = Buffer.allocUnsafeSlow(buf.byteLength);
    detached.set(buf);
    return detached;
  }
  return buf;
}

// Profiles choose actions at game-specific intervals. The wire client resolves their
// movement against the current dimension once per Minecraft tick, including idle ticks.
class ClientMovement {
  constructor(client, version, options = {}) {
    this.client = client;
    this.version = version;
    this.viewDistance = Number(options.viewDistance) || 4;
    this.chunkPool = options.chunkPool || null;
    this.smoothTurnLimit = Number.isFinite(options.maxTurnDeg) ? options.maxTurnDeg : null;
    this.mouseGcd = Number.isFinite(options.mouseGcd) ? options.mouseGcd : 0;
    const data = require('minecraft-data')(version);
    this.Block = require('prismarine-block')(version);
    this.effectFields = new Map(['JumpBoost', 'SlowFalling', 'Levitation', 'DolphinsGrace', 'Speed', 'Slowness']
      .map(name => [data.effectsByName[name].id, name[0].toLowerCase() + name.slice(1)]));
    this.Chunk = require('@wp2508/prismarine-chunk')(version);
    this.physics = Physics(data, this);
    // EntityDimensions stores floats. A decimal 0.3 half-width lets the player's
    // box overlap a wall when the server rebuilds it from a reported foot position.
    this.physics.playerHalfWidth = Math.fround(data.entitiesByName.player.width) / 2;
    this.standingHeight = Math.fround(data.entitiesByName.player.height);
    this.physics.playerHeight = this.standingHeight;
    this.blockStates = data.blocksByStateId;
    this.columns = new Map();
    this.receivedChunks = new Set();
    this.overlayBlocks = new Map(); // per-bot sparse COW overlay: "x,y,z" -> stateId
    this.overlayByChunk = new Map(); // chunkKey -> Set<"x,y,z">
    this.navigator = new GroundNavigator(this, options.budgetScheduler || null);
    const defaults = data.loginPacket.dimensionCodec['minecraft:dimension_type'].entries;
    this.dimensions = defaults;
    client.on('registry_data', packet => {
      if (packet.id === 'minecraft:dimension_type') {
        this.dimensions = packet.entries.map(entry => entry.value ? entry : defaults.find(d => d.key === entry.key));
      }
    });
    this.changeWorld();
    client.on('login', packet => {
      this.entityId = packet?.entityId;
      this.changeWorld(packet?.worldState);
    });
    client.on('respawn', packet => {
      if (packet?.worldState?.name !== this.worldName || packet?.worldState?.dimension !== this.dimension)
        this.changeWorld(packet?.worldState);
      else {
        this.player = null;
        this.serverGliding = false;
        this.setVehicle(null);
        this.useHand = null;
        this.pendingAction = null;
        this.navigator.reset();
        if (!(packet?.copyMetadata & 2)) this.effects = {};
      }
    });
    client.on('start_configuration', () => { this.changeWorld(); this.dimensions = defaults; });
    client.on('end', () => this.changeWorld());
    // Paper can center a new chunk batch before sending the teleport itself.
    // Keeping the old center here can evict the destination until the next world change.
    client.on('update_view_position', ({ chunkX, chunkZ }) => {
      this.viewCenter = { x: chunkX, z: chunkZ };
    });
    client.on('map_chunk', p => {
      const ck = this.key(p.x, p.z);
      this.releaseColumn(ck);
      this.clearChunkOverlay(ck);
      this.columns.set(ck, { bytes: detachChunkBytes(p.chunkData), cx: p.x, cz: p.z });
      this.receivedChunks.add(ck);
      this.enforceClientChunkCap();
    });
    client.on('chunk_batch_finished', () => client.write('chunk_batch_received', { chunksPerTick: 2 }));
    client.on('unload_chunk', p => {
      const ck = this.key(p.chunkX, p.chunkZ);
      this.releaseColumn(ck);
      this.clearChunkOverlay(ck);
      this.columns.delete(ck);
      this.receivedChunks.delete(ck);
    });
    client.on('block_change', p => this.updateBlock(p.location, p.type));
    client.on('multi_block_change', ({ chunkCoordinates: c, records }) => {
      if (!c) return;
      for (const v of records) {
        this.updateBlock(new Vec3(c.x * 16 + ((v >> 8) & 15), c.y * 16 + (v & 15),
          c.z * 16 + ((v >> 4) & 15)), v >>> 12);
      }
    });
    client.on('entity_update_attributes', p => {
      if (p.entityId !== this.entityId) return;
      for (const attr of p.properties) {
        if (attr.key === 'generic.movement_speed') this.attributes[this.physics.movementSpeedAttribute] = attr;
        if (attr.key === 'generic.gravity') this.physics.gravity = getAttributeValue(attr);
        if (attr.key === 'generic.step_height') this.physics.stepHeight = getAttributeValue(attr);
      }
    });
    client.on('entity_metadata', p => {
      if (p.entityId !== this.entityId) return;
      const entityFlags = p.metadata.find(entry => entry.key === 0);
      if (entityFlags) this.serverGliding = !!(entityFlags.value & 0x80);
      const flags = p.metadata.find(entry => entry.key === 8 && entry.type === 'byte');
      if (flags) this.useHand = (flags.value & 1) ? (flags.value & 2 ? 'off' : 'main') : null;
    });
    client.on('entity_effect', p => {
      if (p.entityId === this.entityId && this.effectFields.has(p.effectId))
        this.effects[p.effectId] = { amplifier: p.amplifier, duration: p.duration };
    });
    client.on('remove_entity_effect', p => {
      if (p.entityId === this.entityId) delete this.effects[p.effectId];
    });
    client.on('vehicle_move', ({ movingTo }) => {
      if (this.boat && !this.dismounting && movingTo) {
        this.boat = { ...movingTo.position, yaw: movingTo.yaw, vx: 0, vz: 0 };
        const { x, y, z } = movingTo.position;
        this.player?.pos.set(x, y, z);
        this.player?.vel.set(0, 0, 0);
        this.boatHeading = null;
        this.boatCorrection = (this.boatCorrection ?? 0) + 1;
      }
    });
    client.on('entity_velocity', p => {
      if (this.player && p.entityId === this.entityId && p.velocity)
        this.player.vel.set(p.velocity.x, p.velocity.y, p.velocity.z);
    });
    client.on('explosion', p => {
      if (this.player && p.playerKnockback) {
        const { x, y, z } = p.playerKnockback;
        this.player.vel.translate(x, y, z);
      }
    });
    client.on('abilities', p => {
      this.flying = (p.flags & 2) !== 0;
      this.flySpeed = p.flyingSpeed;
    });
  }

  releaseColumn(ck) {
    const existing = this.columns.get(ck);
    if (existing?.poolKey && this.chunkPool) this.chunkPool.release(existing.poolKey);
  }

  enforceClientChunkCap(maxClientChunks = (2 * ((this.viewDistance || 4) + 1) + 1) ** 2) {
    while (this.columns.size > maxClientChunks) {
      const px = this.viewCenter?.x ?? Math.floor((this.player?.pos.x ?? 0) / 16);
      const pz = this.viewCenter?.z ?? Math.floor((this.player?.pos.z ?? 0) / 16);
      let worstKey = null;
      let worstDist = -1;
      for (const [ck, col] of this.columns) {
        const dx = (col.cx ?? 0) - px;
        const dz = (col.cz ?? 0) - pz;
        const dist = dx * dx + dz * dz;
        if (dist > worstDist) {
          worstDist = dist;
          worstKey = ck;
        }
      }
      if (worstKey === null) break;
      this.releaseColumn(worstKey);
      this.clearChunkOverlay(worstKey);
      this.columns.delete(worstKey);
      this.receivedChunks.delete(worstKey);
    }
  }

  clearChunkOverlay(ck) {
    const keys = this.overlayByChunk.get(ck);
    if (!keys) return;
    for (const bk of keys) this.overlayBlocks.delete(bk);
    this.overlayByChunk.delete(ck);
  }

  changeWorld(world) {
    this.viewCenter = null;
    this.navigator.reset();
    sightCache.delete(this);
    this.tickNumber = 0;
    if (this.chunkPool && this.columns) {
      for (const ck of this.columns.keys()) this.releaseColumn(ck);
    }
    this.columns.clear();
    this.receivedChunks.clear();
    this.overlayBlocks.clear();
    this.overlayByChunk.clear();
    this.chunkPool?.purgeUnreferenced(32);
    this.player = null;
    this.serverGliding = false;
    this.inventory = { slots: [] };
    this.setVehicle(null);
    this.attributes = {};
    this.effects = {};
    this.physics.gravity = 0.08;
    this.physics.stepHeight = 0.6;
    this.leatherBoots = false;
    this.useHand = null;
    this.fallDistance = 0;
    this.keys = {};
    this.sprinting = false;
    this.pendingAction = null;
    this.flying = false;
    this.flySpeed = 0.05;
    this.settledTicks = 0;
    this.worldName = world?.name;
    this.dimension = world?.dimension;
    const type = this.dimensions[this.dimension ?? 0]?.value?.value;
    this.bounds = type && { minY: type.min_y.value, worldHeight: type.height.value };
  }

  key(x, z) { return x + ',' + z; }

  column(x, z) {
    const ck = this.key(Math.floor(x / 16), Math.floor(z / 16));
    if (!this.receivedChunks.has(ck)) return null;
    const entry = this.columns.get(ck);
    if (!entry || !this.bounds) return null;
    if (!entry.chunk) {
      if (this.chunkPool) {
        const pooled = this.chunkPool.acquire(entry.bytes, this.bounds);
        entry.chunk = pooled.chunk;
        entry.poolKey = pooled.key;
      } else {
        entry.chunk = new this.Chunk(this.bounds);
        entry.chunk.load(entry.bytes);
      }
      delete entry.bytes;
    }
    return entry.chunk;
  }

  // Flight probes only need passability. Avoid constructing thousands of
  // prismarine blocks per decision, while still honoring per-client edits.
  openAir(x, y, z) {
    const column = this.column(x, z);
    if (!column || y < this.bounds.minY || y >= this.bounds.minY + this.bounds.worldHeight) return false;
    const state = (this.overlayBlocks.size ? this.overlayBlocks.get(`${x},${y},${z}`) : undefined)
      ?? column.getBlockStateId({ x: x & 15, y, z: z & 15 });
    return this.blockStates[state]?.boundingBox === 'empty' && this.blockStates[state].name !== 'water';
  }

  getBlock(point) {
    const pos = point.floored();
    const ck = this.key(Math.floor(pos.x / 16), Math.floor(pos.z / 16));
    if (!this.receivedChunks.has(ck)) return null;
    let block;
    const bk = `${pos.x},${pos.y},${pos.z}`;
    const overlayState = this.overlayBlocks.get(bk);
    if (overlayState !== undefined) {
      block = this.Block.fromStateId(overlayState, 0);
    } else {
      block = this.column(pos.x, pos.z)?.getBlock(new Vec3(pos.x & 15, pos.y, pos.z & 15));
    }
    if (block) {
      block.position = pos;
      // PowderSnowBlock's collision shape depends on the entity and direction of entry.
      // Always assign a fresh array so shared Chunk base blocks are never mutated.
      if (block.name === 'powder_snow' && this.player) {
        if (this.fallDistance > 2.5) block.shapes = [[0, 0, 0, 1, 0.9, 1]];
        else if (this.leatherBoots && !this.keys.shift && this.player.pos.y >= pos.y + 1 - 1e-5)
          block.shapes = [[0, 0, 0, 1, 1, 1]];
        else block.shapes = [];
      }
    }
    return block;
  }

  // Stop directional movement and sprinting before clicking an inventory/GUI window.
  prepareWindowClick() {
    this.destination = null;
    this.wantsSprint = false;
    this.intent.forward = false;
    this.intent.backward = false;
    this.intent.left = false;
    this.intent.right = false;
    this.intent.jump = false;
  }

  isSettledForWindow() {
    if (!this.player) return true;
    return !this.sprinting && !this.keys.forward && !this.keys.backward
      && !this.keys.left && !this.keys.right && this.settledTicks >= 1;
  }

  // Check the next couple of steps for a solid floor and headroom. Try a
  // diagonal or a turn along the wall when the straight approach is blocked.
  walkingHeading(angle, side) {
    const { pos, onGround } = this.player;
    if (!onGround) return { angle, jump: false };
    for (const offset of [0, 0.55, -0.55, 1.05, -1.05, 1.57, -1.57, 2.3, -2.3, Math.PI]) {
      const heading = angle + side * offset;
      let floor = Math.floor(pos.y + 0.01) - 1;
      let jump = false;
      let clear = true;
      for (const distance of [0.8, 1.6]) {
        const x = pos.x + Math.cos(heading) * distance, z = pos.z + Math.sin(heading) * distance;
        const solid = y => this.getBlock(new Vec3(x, y, z))?.shapes.length;
        let y = floor + 1;
        while (y >= floor - 2 && !solid(y)) y--;
        if (y < floor - 2 || solid(y + 1) || solid(y + 2)) { clear = false; break; }
        jump ||= y > floor;
        floor = y;
      }
      if (clear) return { angle: heading, jump };
    }
    return null;
  }

  crosshairIntersection(target, entities, maxReach = 3) {
    if (entities.get(target.entityId) !== target || !this.player) return null;
    const eye = this.player.pos.offset(0, this.keys.shift ? 1.27 : 1.62, 0);
    const yaw = this.lastYaw * Math.PI / 180, pitch = this.lastPitch * Math.PI / 180;
    const dir = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
    const distance = e => {
      const hitbox = e.type === 'interaction';
      const chicken = e.type === 'chicken';
      const r = chicken ? 0.25 : hitbox ? (e.width ?? 1) / 2 : 0.3;
      const h = chicken ? 0.7 : hitbox ? (e.height ?? 1) : 1.8;
      return rayHit(eye, dir, new Vec3(e.x - r, e.y, e.z - r),
        new Vec3(e.x + r, e.y + h, e.z + r), maxReach);
    };
    const reach = distance(target);
    if (!Number.isFinite(reach)) return null;
    for (const e of entities.values()) {
      if (e !== target && ['interaction', 'mannequin', 'player'].includes(e.type) && distance(e) < reach) return null;
    }
    const end = eye.plus(dir.scaled(reach));
    for (let x = Math.floor(Math.min(eye.x, end.x)); x <= Math.floor(Math.max(eye.x, end.x)); x++) {
      for (let y = Math.floor(Math.min(eye.y, end.y)); y <= Math.floor(Math.max(eye.y, end.y)); y++) {
        for (let z = Math.floor(Math.min(eye.z, end.z)); z <= Math.floor(Math.max(eye.z, end.z)); z++) {
          const pos = new Vec3(x, y, z), block = this.getBlock(pos);
          if (!block || block.shapes.some(([x0, y0, z0, x1, y1, z1]) =>
            rayHit(eye, dir, pos.offset(x0, y0, z0), pos.offset(x1, y1, z1), reach) < reach)) return null;
        }
      }
    }
    return end.minus(new Vec3(target.x, target.y, target.z));
  }

  updateBlock(pos, type) {
    if (!pos || !Number.isInteger(type)) return;
    const ck = this.key(Math.floor(pos.x / 16), Math.floor(pos.z / 16));
    if (!this.receivedChunks.has(ck)) return;
    if (this.chunkPool) {
      // Never mutate pooled shared chunks: write into this bot's sparse COW overlay.
      const bk = `${Math.floor(pos.x)},${Math.floor(pos.y)},${Math.floor(pos.z)}`;
      this.overlayBlocks.set(bk, type);
      let set = this.overlayByChunk.get(ck);
      if (!set) this.overlayByChunk.set(ck, set = new Set());
      set.add(bk);
      return;
    }
    this.column(pos.x, pos.z)?.setBlockStateId(new Vec3(pos.x & 15, pos.y, pos.z & 15), type);
  }

  teleport(pos, packet) {
    this.viewCenter = { x: Math.floor(pos.x / 16), z: Math.floor(pos.z / 16) };
    this.navigator.reposition(this.player?.pos, pos);
    let previous = this.player?.vel;
    if (previous && packet.flags?.yawDelta) {
      const pitch = (this.lastPitch - pos.pitch) * Math.PI / 180;
      const yaw = (this.lastYaw - pos.yaw) * Math.PI / 180;
      const y = previous.y * Math.cos(pitch) + previous.z * Math.sin(pitch);
      const z = previous.z * Math.cos(pitch) - previous.y * Math.sin(pitch);
      previous = new Vec3(previous.x * Math.cos(yaw) + z * Math.sin(yaw), y,
        z * Math.cos(yaw) - previous.x * Math.sin(yaw));
    }
    const velocity = new Vec3(...['x', 'y', 'z'].map(k =>
      (packet['d' + k] || 0) + (packet.flags?.['d' + k] ? previous?.[k] || 0 : 0)));
    if (this.player) {
      this.player.pos.set(pos.x, pos.y, pos.z);
      this.player.vel = velocity;
      // Drag belongs to the old block. In particular the escape impulse
      // must survive a server teleport from a web to clear air.
      this.player.isInWeb = false;
    } else {
      this.fallDistance = 0;
      this.player = new PlayerState({
        version: this.version, inventory: this.inventory, jumpTicks: 0, fireworkRocketDuration: 0,
        entity: { position: new Vec3(pos.x, pos.y, pos.z), velocity, effects: this.effects,
          attributes: this.attributes, onGround: false },
      }, { forward: false, back: false, left: false, right: false, jump: false, sprint: false, sneak: false });
    }
    this.lastSent = this.player.pos.clone();
    this.lastYaw = Math.fround(pos.yaw);
    this.lastPitch = Math.fround(pos.pitch);
    this.lastCollision = !!this.player.isCollidedHorizontally;
    this.lastGround = !!this.player.onGround;
    this.destination = null;
    this.wantsSprint = false;
    this.heldSneak = false;
    this.pendingAction = null;
    this.silentTicks = 0;
    this.settledTicks = 0;
    this.intent = {};
  }

  rotate(position, packet, sendLook = true) {
    position.yaw = Math.fround(packet.yaw + (packet.relativeYaw ? position.yaw : 0));
    position.pitch = Math.fround(Math.max(-90, Math.min(90,
      packet.pitch + (packet.relativePitch ? position.pitch : 0))));
    this.lastYaw = position.yaw;
    this.lastPitch = position.pitch;
    delete this.intent.look;
    delete this.intent.aimedActions;
    this.pendingAction = null;
    if (sendLook) this.client.write('look', { yaw: position.yaw, pitch: position.pitch,
      flags: { onGround: false, hasHorizontalCollision: false } });
  }

  beginDecision() {
    this.destination = null;
    this.heldSneak = false;
  }

  holdSneak() {
    this.heldSneak = true;
  }

  write(name, data) {
    if (name === 'position' || name === 'position_look') {
      this.destination = { x: data.x - this.player.pos.x, z: data.z - this.player.pos.z };
    }
    if (name === 'look' || name === 'position_look') this.intent.look = data;
    if (name === 'look' || name === 'position' || name === 'position_look') return;
    if (name === 'player_input') { Object.assign(this.intent, data.inputs); return; }
    if (name === 'entity_action' && ['start_sprinting', 'stop_sprinting'].includes(data.actionId)) {
      this.wantsSprint = data.actionId === 'start_sprinting';
      return;
    }
    if (this.intent.look && (name === 'attack' || name === 'use_item' || (name === 'punch' && this.intent.aimedActions))) {
      (this.intent.aimedActions ??= []).push({ name, data });
      return;
    }
    if (name === 'use_item' && this.player)
      data = { ...data, rotation: { x: this.lastYaw, y: this.lastPitch } };
    this.client.write(name, data);
  }

  stopDriving() {
    this.boatHeading = null;
    if (!this.boat) return;
    this.intent = {};
    this.heldSneak = false;
    this.boat.vx = this.boat.vz = 0;
    this.player?.vel.set(0, 0, 0);
    if (this.driving && this.player && this.client.state === 'play') {
      packets.input(this.client, { forward: false, left: false, right: false, shift: false });
      packets.steerBoat(this.client, false, false);
    }
    this.keys = {};
    this.driving = false;
  }

  setVehicle(id, entity, passenger = false) {
    if (id != null && id === this.vehicleId && this.passenger === passenger &&
        (this.boat || this.anchored || passenger || !entity)) return;
    this.stopDriving();
    this.vehicleId = id;
    this.passenger = passenger;
    this.anchored = id != null && entity?.type === 'block_display';
    this.dismounting = false;
    this.boat = id != null && !passenger && !this.anchored && entity ? { x: entity.x, y: entity.y, z: entity.z,
      yaw: this.lastYaw ?? 0, vx: 0, vz: 0 } : null;
    if (this.player) this.player.vel.set(0, 0, 0);
    this.destination = this.pendingAction = null;
    this.boatHeading = null;
    if (passenger) this.requestDismount();
  }

  requestDismount() {
    if (this.dismounting) return;
    this.dismounting = true;
    this.keys = { shift: true };
    packets.input(this.client, this.keys);
  }

  tickBoat(position, shift) {
    // Wait for the server's passenger update. Sending movement after shift races the dismount.
    if (shift || this.dismounting) return this.requestDismount();
    const boat = this.boat;
    if (!boat) return;
    const moving = this.boatHeading != null;
    const turn = moving ? ((this.boatHeading - boat.yaw) % 360 + 540) % 360 - 180 : 0;
    boat.yaw += Math.max(-9, Math.min(9, turn));
    const rad = boat.yaw * Math.PI / 180;
    const floor = this.getBlock(new Vec3(boat.x, boat.y - 0.1, boat.z));
    const ice = /^(blue_ice|packed_ice|ice|frosted_ice)$/.test(floor?.name);
    if (ice) boat.iceTrack = true;
    const drag = ice ? 0.98 : 0.65;
    const thrust = moving && Math.abs(turn) < 55 && Math.hypot(boat.vx, boat.vz) < 0.55 ? 0.04 : 0;
    boat.vx = boat.vx * drag - Math.sin(rad) * thrust;
    boat.vz = boat.vz * drag + Math.cos(rad) * thrust;
    const scale = Math.max(1, Math.hypot(boat.vx, boat.vz) / 0.55);
    boat.vx /= scale;
    boat.vz /= scale;
    // Sweep the full 1.375-wide hull, including the middle of each edge
    // and fence shapes extending above the block below the boat.
    const blocked = (x, z) => {
      const r = 0.6875;
      let support = false;
      for (let bx = Math.floor(x - r); bx <= x + r; bx++)
        for (let bz = Math.floor(z - r); bz <= z + r; bz++)
          for (let by = Math.floor(boat.y) - 1; by < boat.y + 0.5625; by++) {
            const block = this.getBlock(new Vec3(bx, by, bz));
            if (by < boat.y && block?.shapes?.length) support = true;
            if (!block || block.shapes.some(([x0, y0, z0, x1, y1, z1]) =>
              bx + x1 > x - r && bx + x0 < x + r && bz + z1 > z - r && bz + z0 < z + r &&
              by + y1 > boat.y && by + y0 < boat.y + 0.5625)) return true;
          }
      // Do not drive a horizontal ice simulation over unsupported air.
      return boat.iceTrack && !support;
    };
    const steps = Math.ceil(Math.hypot(boat.vx, boat.vz) * 5);
    for (let i = 0; i < steps; i++) {
      if (blocked(boat.x + boat.vx / steps, boat.z)) boat.vx = 0;
      boat.x += boat.vx / steps;
      if (blocked(boat.x, boat.z + boat.vz / steps)) boat.vz = 0;
      boat.z += boat.vz / steps;
    }
    const keys = { shift: false, forward: !!thrust, left: turn < -3, right: turn > 3 };
    this.driving = true;
    packets.input(this.client, keys);
    packets.steerBoat(this.client, keys.forward || keys.right, keys.forward || keys.left);
    packets.vehicleMove(this.client, boat, boat.yaw, 0, !!floor?.shapes.length);
    this.keys = keys;
    this.player.pos.set(boat.x, boat.y, boat.z);
    this.player.vel.set(boat.vx, 0, boat.vz);
    Object.assign(position, { x: boat.x, y: boat.y, z: boat.z, yaw: boat.yaw, pitch: 0 });
  }

  tick(position, mainHand, offHand) {
    this.tickNumber++;
    const { look, jump, afterMove, aimedActions } = this.intent;
    const shift = this.heldSneak || this.intent.shift;
    this.intent = {};
    const player = this.player;
    if (this.vehicleId != null && !this.anchored) return this.tickBoat(position, shift);
    if (look) {
      if (this.smoothTurnLimit != null) {
        const stepped = smoothAngleStep(position.yaw, position.pitch, look.yaw, look.pitch, {
          maxTurnDeg: this.smoothTurnLimit,
          gcd: this.mouseGcd,
        });
        position.yaw = stepped.yaw;
        position.pitch = stepped.pitch;
      } else {
        const turn = ((look.yaw - position.yaw) % 360 + 540) % 360 - 180;
        position.yaw = Math.fround(position.yaw + turn);
        position.pitch = Math.fround(Math.max(-90, Math.min(90, look.pitch)));
      }
    }
    if (this.anchored) {
      // BlockDisplay mounts (rope/lift) are server driven. Only aim and interact.
      if (look) {
        this.lastYaw = position.yaw;
        this.lastPitch = position.pitch;
        packets.look(this.client, position.yaw, position.pitch);
      }
      if (aimedActions) for (const { name, data } of aimedActions) this.write(name, data);
      this.pendingAction = afterMove;
      return;
    }
    const yaw = position.yaw * Math.PI / 180;
    const point = this.destination;
    const dx = point?.x ?? 0, dz = point?.z ?? 0;
    const forward = dz * Math.cos(yaw) - dx * Math.sin(yaw);
    const right = -dx * Math.cos(yaw) - dz * Math.sin(yaw);
    const deadZone = Math.max(0.02, Math.hypot(dx, dz) * Math.sin(Math.PI / 8));
    const usedStack = this.useHand === 'off' ? offHand : mainHand;
    const useEffects = usedStack?.components?.find(c => c.type === 'use_effects')?.data;
    const inputScale = this.useHand ? useEffects?.speed_multiplier ?? 0.2 : 1;
    const canSprint = !this.useHand || useEffects?.can_sprint === true;
    const keys = { forward: forward > deadZone, backward: forward < -deadZone,
      right: right > deadZone, left: right < -deadZone, jump: !!jump,
      shift: !!shift, sprint: canSprint && this.wantsSprint && forward > deadZone && !shift };
    if (Object.keys(keys).some(k => keys[k] !== !!this.keys[k])) {
      this.client.write('player_input', { inputs: keys });
      this.keys = keys;
    }
    if (keys.sprint !== this.sprinting) {
      this.client.write('entity_action', { entityId: this.entityId,
        actionId: keys.sprint ? 'start_sprinting' : 'stop_sprinting', jumpBoost: 0 });
      this.sprinting = keys.sprint;
    }
    if (!keys.forward && !keys.backward && !keys.left && !keys.right && !keys.sprint)
      this.settledTicks += 1;
    else
      this.settledTicks = 0;
    player.yaw = Math.PI - yaw;
    player.pitch = -position.pitch * Math.PI / 180;
    Object.assign(player.control, { forward: Number(keys.forward) * inputScale, back: Number(keys.backward) * inputScale,
      left: Number(keys.left) * inputScale, right: Number(keys.right) * inputScale, jump: keys.jump, sprint: keys.sprint, sneak: keys.shift });
    for (const [id, field] of this.effectFields) {
      const effect = this.effects[id];
      player[field] = effect ? effect.amplifier + 1 : 0;
      if (effect && effect.duration > 0 && --effect.duration === 0) delete this.effects[id];
    }
    const startY = player.pos.y;
    const dest = player.pos.plus(player.vel);
    const available = [-0.3, 0.3].every(x => [-0.3, 0.3].every(z =>
      this.column(player.pos.x + x, player.pos.z + z) && this.column(dest.x + x, dest.z + z)));
    player.elytraEquipped = this.inventory.slots[6]?.name === 'elytra';
    player.elytraFlying = this.serverGliding && player.elytraEquipped;
    this.physics.playerHeight = player.elytraFlying ? Math.fround(0.6) : this.standingHeight;
    if (available) {
      if (this.flying) {
        player.vel.y += (Number(keys.jump) - Number(keys.shift)) * this.flySpeed * 3;
        const vertical = player.vel.y, acceleration = this.physics.airborneAcceleration;
        player.control.jump = false;
        this.physics.airborneAcceleration = keys.sprint ? (2 / 1.3) * this.flySpeed : this.flySpeed;
        try { this.physics.simulatePlayer(player, this); }
        finally { this.physics.airborneAcceleration = acceleration; }
        player.vel.y = player.isCollidedVertically ? 0 : vertical * 0.6;
      } else this.physics.simulatePlayer(player, this);
    }
    this.unobstructed = available && !player.isCollidedHorizontally && !player.isInWater && !this.useHand;
    if (player.onGround || player.isInWater || this.flying) this.fallDistance = 0;
    else this.fallDistance += Math.max(0, startY - player.pos.y);
    Object.assign(position, { x: player.pos.x, y: player.pos.y, z: player.pos.z });
    const flags = { onGround: !!player.onGround, hasHorizontalCollision: !!player.isCollidedHorizontally };
    this.silentTicks++;
    const moved = player.pos.distanceSquared(this.lastSent) > 4e-8 || this.silentTicks >= 20;
    const rotated = position.yaw !== this.lastYaw || position.pitch !== this.lastPitch;
    if (moved || rotated || flags.onGround !== this.lastGround || flags.hasHorizontalCollision !== this.lastCollision) {
      const packet = moved ? (rotated ? 'position_look' : 'position') : rotated ? 'look' : 'flying';
      this.client.write(packet, { ...position, flags });
      if (moved) { this.lastSent = player.pos.clone(); this.silentTicks = 0; }
      this.lastGround = flags.onGround;
      this.lastCollision = flags.hasHorizontalCollision;
      this.lastYaw = position.yaw;
      this.lastPitch = position.pitch;
    }
    if (aimedActions) for (const { name, data } of aimedActions) this.write(name, data);
    if (afterMove?.immediate) {
      this.pendingAction = null;
      afterMove();
    } else {
      this.pendingAction = afterMove;
    }
  }
}

// Physics integrates exactly once per game tick. Only the scheduling interval changes.
class TickLoop {
  constructor(client, state, timers, advance) {
    this.timers = timers;
    this.advance = advance;
    this.state = state;
    state.tickRateHistory ??= [];
    this.configure(20, false);
    for (const name of ['ticking_state', 'set_ticking_state']) client.on(name, packet => {
      this.configure(packet.tick_rate ?? packet.tickRate ?? this.rate,
        packet.is_frozen ?? packet.isFrozen ?? this.frozen);
    });
    for (const name of ['ticking_step', 'step_tick']) client.on(name, packet => {
      const steps = packet.tick_steps ?? packet.tickSteps;
      if (!this.frozen || !this.ready || !Number.isSafeInteger(steps) || steps < 1) return;
      for (let i = 0; i < Math.min(steps, 20) && this.ready && this.frozen; i++) this.advance();
    });
  }

  configure(rate, frozen) {
    if (!Number.isFinite(rate) || rate <= 0 || typeof frozen !== 'boolean'
        || (rate === this.rate && frozen === this.frozen)) return;
    this.rate = this.state.lastTickRate = rate;
    this.frozen = frozen;
    this.stepMs = Math.max(5, Math.round(1000 / rate));
    this.state.tickRateHistory.push({ tick: this.state.clientTick ?? 0, tickRate: rate, frozen, stepMs: this.stepMs });
    if (this.state.tickRateHistory.length > 128) this.state.tickRateHistory.shift();
    if (this.ready) this.schedule();
  }

  schedule() {
    this.clear();
    if (this.frozen) return;
    this.timer = this.timers.setInterval(this.advance, this.stepMs);
  }

  start() {
    if (this.ready) return;
    this.ready = true;
    // Allow 20 server ticks for a newly loaded destination to settle.
    if (!this.frozen) this.delay = this.timers.setTimeout(() => {
      this.delay = null;
      this.schedule();
    }, 20 * this.stepMs);
  }

  clear() {
    if (this.timer != null) this.timers.clearInterval(this.timer);
    if (this.delay != null) this.timers.clearTimeout(this.delay);
    this.timer = this.delay = null;
  }

  stop() {
    this.ready = false;
    this.clear();
  }
}

module.exports = { ClientMovement, hasLineOfSight, detachChunkBytes, rayHit, TickLoop, smoothAngleStep, TIER_TURN_LIMITS, DEFAULT_MOUSE_GCD };
