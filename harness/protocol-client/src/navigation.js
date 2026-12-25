const { Vec3 } = require('vec3');

const CARDINAL = [[1, 0], [0, 1], [-1, 0], [0, -1]];
const DIAGONAL = [[1, 1], [-1, 1], [-1, -1], [1, -1]];
// Rank once per bearing sector, never sort candidate jumps inside A*.
const PARKOUR_JUMP_OFFSETS = CARDINAL.flatMap(([x, z]) =>
  [[2, 0], [3, 0], [4, 0], [5, 0], [2, 1], [2, -1], [2, 2],
    [3, 1], [3, -1], [3, 2], [3, -2]].map(([a, b]) => {
    const length = Math.hypot(a, b);
    return { dx: a * x - b * z, dz: a * z + b * x, length, span: Math.ceil(length) };
  }));
const JUMP_SECTORS = Array.from({ length: 32 }, (_, i) => {
  const angle = i * Math.PI / 16;
  const alignment = o => (o.dx * Math.cos(angle) + o.dz * Math.sin(angle)) / o.length;
  return PARKOUR_JUMP_OFFSETS.slice().sort((a, b) => alignment(b) - alignment(a)).slice(0, 12);
});
const HAZARDS = new Set(['lava', 'fire', 'soul_fire', 'powder_snow', 'cactus',
  'sweet_berry_bush', 'water', 'cobweb', 'magma_block', 'campfire', 'soul_campfire']);
const distance = (a, b) => Math.hypot(a.x - b.x, a.z - b.z);

// Compact 30-bit search-local coordinate key (10 bits each for dx, dz, dyHalf).
// Covers +-511 blocks horizontally and +-255 blocks vertically at 0.5-block Y
// resolution (slabs/stairs) without allocating millions of short-lived strings.
function localKey(x, y, z, ox, oy, oz) {
  const dx = Math.floor(x) - ox + 512;
  const dz = Math.floor(z) - oz + 512;
  const dy = Math.round((y - oy) * 2) + 512;
  if ((dx & ~1023) === 0 && (dz & ~1023) === 0 && (dy & ~1023) === 0)
    return dx * 1048576 + dz * 1024 + dy;
  return `${x},${y},${z}`;
}

const blockKey = (x, y, z, ox, oy, oz) => {
  const dx = x - ox + 512;
  const dz = z - oz + 512;
  const dy = y - oy + 512;
  if ((dx & ~1023) === 0 && (dz & ~1023) === 0 && (dy & ~1023) === 0)
    return dx * 1048576 + dz * 1024 + dy;
  return `${x},${y},${z}`;
};

const worldKey = (x, y, z) => `${x},${y},${z}`;

// Binary Min-Heap ordered by node.rank for O(log N) A* open-set operations.
class MinHeap {
  constructor() { this.items = []; }
  get length() { return this.items.length; }

  push(node) {
    const a = this.items;
    let i = a.length;
    a.push(node);
    while (i > 0) {
      const parent = (i - 1) >> 1;
      if (a[parent].rank <= node.rank) break;
      a[i] = a[parent];
      i = parent;
    }
    a[i] = node;
  }

  pop() {
    const a = this.items;
    const n = a.length;
    if (!n) return null;
    const top = a[0];
    const last = a.pop();
    if (n > 1) {
      let i = 0;
      const half = (n - 1) >> 1;
      while (i < half) {
        let left = (i << 1) + 1;
        const right = left + 1;
        if (right < n - 1 && a[right].rank < a[left].rank) left = right;
        if (last.rank <= a[left].rank) break;
        a[i] = a[left];
        i = left;
      }
      a[i] = last;
    }
    return top;
  }
}

const BACKPRESSURE_LEVELS = Object.freeze([
  Object.freeze({ name: 'NORMAL', budget: 512, cadenceMultiplier: 1, maxApproach: 512 }),
  Object.freeze({ name: 'ELEVATED', budget: 320, cadenceMultiplier: 1, maxApproach: 320 }),
  Object.freeze({ name: 'DEGRADED', budget: 128, cadenceMultiplier: 2, maxApproach: 128 }),
  Object.freeze({ name: 'CRITICAL', budget: 32, cadenceMultiplier: 4, maxApproach: 32 }),
]);

const RECOVERY_WINDOWS_REQUIRED = 3;

function targetLevelForLag(p99Ms) {
  if (!Number.isFinite(p99Ms) || p99Ms <= 25) return 0; // NORMAL
  if (p99Ms <= 35) return 1; // ELEVATED (>25ms)
  if (p99Ms <= 50) return 2; // DEGRADED (>35ms)
  return 3; // CRITICAL (>50ms)
}

// All seats in a worker share this monotonic 20 Hz clock, even after reconnect.
function workerTick() {
  return Math.floor(performance.now() / 50);
}

// Per-worker shared A* expansion budget with 4-level lag hysteresis so a 4-bot
// squad stays well under CPU guardrails on a 12-thread shared host.
class PathBudgetScheduler {
  constructor(budgetPerTick = 512, clock = workerTick) {
    this.clock = clock;
    this.baseBudget = budgetPerTick;
    this.levelIndex = 0;
    this.level = BACKPRESSURE_LEVELS[0].name;
    this.budgetPerTick = budgetPerTick;
    this.cadenceMultiplier = BACKPRESSURE_LEVELS[0].cadenceMultiplier;
    this.maxApproach = Math.min(budgetPerTick, BACKPRESSURE_LEVELS[0].maxApproach);
    this.lowLagStreak = 0;
    this.lastLagMs = 0;
    this.tick = -1;
    this.remaining = this.budgetPerTick;
  }

  applyLevel(index) {
    const clamped = Math.max(0, Math.min(BACKPRESSURE_LEVELS.length - 1, index));
    const spec = BACKPRESSURE_LEVELS[clamped];
    this.levelIndex = clamped;
    this.level = spec.name;
    this.budgetPerTick = clamped === 0 ? this.baseBudget : Math.min(this.baseBudget, spec.budget);
    this.cadenceMultiplier = spec.cadenceMultiplier;
    this.maxApproach = Math.min(this.budgetPerTick, spec.maxApproach);
    this.remaining = Math.min(this.remaining, this.budgetPerTick);
  }

  observeLag(windowP99Ms) {
    const lag = Number.isFinite(windowP99Ms) ? Math.max(0, windowP99Ms) : 0;
    this.lastLagMs = lag;
    const target = targetLevelForLag(lag);
    if (target > this.levelIndex) {
      // Worsening lag: step down immediately.
      this.lowLagStreak = 0;
      this.applyLevel(target);
    } else if (target < this.levelIndex) {
      // Improving lag: require 3 consecutive low-lag windows to step back up one level.
      this.lowLagStreak += 1;
      if (this.lowLagStreak >= RECOVERY_WINDOWS_REQUIRED) {
        this.lowLagStreak = 0;
        this.applyLevel(this.levelIndex - 1);
      }
    } else {
      this.lowLagStreak = 0;
    }
    return this.level;
  }

  request(tick = this.clock(), desired = 144) {
    if (tick > this.tick) {
      this.tick = tick;
      this.remaining = this.budgetPerTick;
    }
    if (this.remaining <= 0) return 0;
    const granted = Math.min(desired, this.remaining);
    this.remaining -= granted;
    return granted;
  }

  refund(unused) {
    if (unused > 0) this.remaining = Math.min(this.budgetPerTick, this.remaining + unused);
  }

  status() {
    return {
      level: this.level,
      budgetPerTick: this.budgetPerTick,
      cadenceMultiplier: this.cadenceMultiplier,
      maxApproach: this.maxApproach,
      lastLagMs: this.lastLagMs,
      lowLagStreak: this.lowLagStreak,
    };
  }
}

// One bounded search sees one snapshot of the loaded collision shapes. The next
// search reads live blocks again, including snow, footprints and chunk changes.
class Terrain {
  constructor(world, ox = 0, oy = 0, oz = 0) {
    this.world = world;
    this.ox = ox;
    this.oy = oy;
    this.oz = oz;
    this.blocks = new Map();
  }

  block(x, y, z) {
    const id = blockKey(x, y, z, this.ox, this.oy, this.oz);
    if (!this.blocks.has(id)) this.blocks.set(id, this.world.getBlock(new Vec3(x, y, z)));
    return this.blocks.get(id);
  }

  getBlock(pos) { return this.block(pos.x, pos.y, pos.z); }

  clear(x, z, feet, head) {
    for (let cx = Math.floor(x - 0.299); cx <= Math.floor(x + 0.299); cx++) {
      for (let cz = Math.floor(z - 0.299); cz <= Math.floor(z + 0.299); cz++) {
        for (let y = Math.floor(feet) - 1; y < head - 0.001; y++) {
          const block = this.block(cx, y, cz);
          if (!block || (HAZARDS.has(block.name) && y + 1 > feet)) return false;
          if (block.shapes.some(([x0, y0, z0, x1, y1, z1]) => y + y1 > feet + 0.001
            && y + y0 < head - 0.001 && cx + x1 > x - 0.299 && cx + x0 < x + 0.299
            && cz + z1 > z - 0.299 && cz + z0 < z + 0.299)) return false;
        }
      }
    }
    return true;
  }

  landing(x, z, fromY, drop = 2) {
    const cx = Math.floor(x), cz = Math.floor(z);
    for (let y = Math.floor(fromY + 1); y >= Math.floor(fromY - drop - 1); y--) {
      const block = this.block(cx, y, cz);
      if (!block || HAZARDS.has(block.name)) return null;
      // Use a supported center and the actual top surface (slabs, stairs, snow).
      let top = -Infinity;
      for (const [x0, , z0, x1, y1, z1] of block.shapes) {
        if (x >= cx + x0 && x <= cx + x1 && z >= cz + z0 && z <= cz + z1)
          top = Math.max(top, y + y1);
      }
      if (Number.isFinite(top) && top <= fromY + 1.001 && top >= fromY - drop - 0.001
        && this.clear(x, z, top, top + 1.8)) return { x, y: top, z };
    }
    return null;
  }

  cliff(from, dx, dz) {
    const x = Math.floor(from.x) + dx, z = Math.floor(from.z) + dz;
    for (let y = Math.ceil(from.y) - 1; y >= Math.ceil(from.y) - 3; y--) {
      const b = this.block(x, y, z);
      if (!b || b.shapes.some(shape => y + shape[4] >= from.y - 2)) return false;
    }
    return true;
  }

  jumpEdge(from, { dx, dz, span, length }) {
    const to = this.landing(from.x + dx, from.z + dz, from.y, 3);
    if (!to) return null;
    const dy = to.y - from.y;
    if (span >= 4 && dy > 0) return null;
    const ux = dx / length, uz = dz / length;
    if (span === 5 && dy > -1) {
      if (dy !== 0 || this.landing(from.x - ux, from.z - uz, from.y)?.y !== from.y) return null;
    }
    for (const t of [0.25, 0.5, 0.75]) {
      const y = from.y + 5 * t * (1 - t) + dy * t;
      if (!this.clear(from.x + dx * t, from.z + dz * t, y, y + 1.8)) return null;
    }
    return { ...to, jump: true, gap: true, span, ux, uz, parkourJump: span >= 3 || dy > 0 };
  }

  edge(from, dx, dz, gap = false) {
    const span = gap ? 2 : 1;
    const to = this.landing(from.x + span * dx, from.z + span * dz, from.y);
    if (!to || (gap && to.y > from.y)) return null;
    let jump = gap || to.y - from.y > 0.6;
    if (jump && !gap && (!dx || !dz)) {
      // A stair rises one block between cell centers, in two walkable half steps.
      // Sample the tread just inside the approaching edge, including its headroom.
      const tread = this.landing(to.x - dx * 0.4, to.z - dz * 0.4, from.y);
      if (tread && tread.y > from.y && tread.y - from.y <= 0.6 && to.y - tread.y <= 0.6)
        jump = false;
    }
    const high = Math.max(from.y, to.y);
    const head = jump ? from.y + 1.25 + 1.8 : high + 1.8;
    const mx = from.x + dx * 0.5, mz = from.z + dz * 0.5;
    if (!this.clear(mx, mz, high, head) || !this.clear(to.x, to.z, high, head)) return null;
    if (jump && !this.clear(from.x, from.z, from.y, head)) return null;
    if (gap && (!this.clear(from.x + dx, from.z + dz, high, head)
      || !this.clear(to.x - dx * 0.5, to.z - dz * 0.5, high, head))) return null;
    return { ...to, jump, gap };
  }
}

// A* over walkable surfaces. Return the best reachable prefix for distant
// goals so chase/escape does not wait for map-wide searches or unloaded chunks.
function route(terrain, pos, goal, avoid, exploring, approach, maxExpansions = null, parkour = false) {
  route.lastExpanded = 0;
  const ox = Math.floor(pos.x), oy = Math.floor(pos.y), oz = Math.floor(pos.z);
  terrain.ox = ox; terrain.oy = oy; terrain.oz = oz;
  let start = null, startCost = Infinity;
  for (let x = Math.floor(pos.x - 0.299); x <= Math.floor(pos.x + 0.299); x++) {
    for (let z = Math.floor(pos.z - 0.299); z <= Math.floor(pos.z + 0.299); z++) {
      const stand = terrain.landing(x + 0.5, z + 0.5, pos.y);
      if (!stand || Math.abs(stand.y - pos.y) > 0.6) continue;
      const cost = distance(stand, pos) + (Math.abs(stand.y - pos.y) > 0.06 ? 1 : 0);
      const feet = Math.max(stand.y, pos.y);
      if (cost < startCost && terrain.clear((pos.x + stand.x) / 2, (pos.z + stand.z) / 2, feet, feet + 1.8)) {
        start = stand;
        startCost = cost;
      }
    }
  }
  if (!start) return [];
  const estimate = node => distance(node, goal) + 0.7 * Math.abs(node.y - goal.y);
  const open = new MinHeap(), costs = new Map();
  start.cost = 0;
  start.h = estimate(start);
  start.rank = start.h;
  open.push(start);
  costs.set(localKey(start.x, start.y, start.z, ox, oy, oz), 0);
  let best = start, detour = start, reached = false;
  const visited = approach ? new Set() : null;
  const limit = maxExpansions ?? (approach ? 4096 : 144);
  let expanded = 0;
  for (; open.length && (visited ? visited.size < limit : expanded < limit); expanded++) {
    const node = open.pop();
    const id = localKey(node.x, node.y, node.z, ox, oy, oz);
    if (node.cost !== costs.get(id) || visited?.has(id)) continue;
    visited?.add(id);
    if (node.h < best.h) best = node;
    if (exploring && distance(start, node) >= 4 && (detour === start || node.h < detour.h)) detour = node;
    if (approach ? approach.canMine(terrain, node)
      : distance(node, goal) < 0.72 && Math.abs(node.y - goal.y) <= 1.25) {
      best = node;
      reached = true;
      break;
    }
    const neighbors = [], level = new Set();
    let cliff = false;
    for (const [dx, dz] of CARDINAL) {
      const next = terrain.edge(node, dx, dz) || (!parkour && terrain.edge(node, dx, dz, true));
      if (parkour && !next && !cliff) cliff = terrain.cliff(node, dx, dz);
      if (!next) continue;
      neighbors.push(next);
      if (!next.gap && next.y === node.y) level.add(dx + ',' + dz);
    }
    for (const [dx, dz] of DIAGONAL) {
      if (!level.has(dx + ',0') || !level.has('0,' + dz)) continue;
      const next = terrain.edge(node, dx, dz);
      if (next && next.y === node.y) neighbors.push(next);
    }
    if (cliff) {
      const bearing = Math.atan2(goal.z - node.z, goal.x - node.x);
      for (const offset of JUMP_SECTORS[Math.round(bearing * 16 / Math.PI) & 31]) {
        const next = terrain.jumpEdge(node, offset);
        if (next) neighbors.push(next);
      }
    }
    for (const next of neighbors) {
      const nid = localKey(next.x, next.y, next.z, ox, oy, oz);
      if ((avoid.size && avoid.has(worldKey(next.x, next.y, next.z)))
        || visited?.has(nid) || (approach && !approach.canStand(next))) continue;
      const cost = node.cost + distance(node, next) + (next.gap ? 1.2 : next.jump ? 0.6 : 0) + 0.2 * Math.abs(next.y - node.y);
      if (cost >= (costs.get(nid) ?? Infinity)) continue;
      costs.set(nid, cost);
      next.cost = cost;
      next.h = estimate(next);
      next.rank = cost + 1.25 * next.h + (approach ? 5 * Math.max(0, next.y - start.y) : 0);
      next.parent = node;
      open.push(next);
    }
  }
  route.lastExpanded = expanded;
  if (approach && !reached) return [];
  if (!approach && best === start && distance(start, goal) > 3) best = detour;
  const path = [];
  while (best.parent) { path.push(best); best = best.parent; }
  if ((approach && !path.length) || Math.floor(start.x) !== Math.floor(pos.x) || Math.floor(start.z) !== Math.floor(pos.z)) path.push(start);
  return path.reverse();
}

class GroundNavigator {
  constructor(world, budgetScheduler = null) {
    this.world = world;
    this.budget = budgetScheduler;
    this.reset();
  }

  reset() {
    this.path = [];
    this.goal = null;
    this.runway = null;
    this.takeoff = null;
    this.parkour = false;
    this.landing = null;
    this.mode = null;
    this.avoid = new Map();
    this.unreachable = new Map();
    this.retryAt = 0;
    this.reviewAt = 0;
    this.previousEdge = null;
    this.previousTick = 0;
    this.lastTick = null;
    this.escapeReview = 0;
    this.stuckSince = 0;
    this.waypointDistance = Infinity;
  }

  reposition(from, to) {
    this.runway = null;
    this.takeoff = null;
    this.landing = null;
    if (!from || distance(from, to) > 3 || Math.abs(from.y - to.y) > 2) {
      this.reset();
      return;
    }
    const next = this.path[0];
    if (next && this.lastTick != null && (distance(from, to) > 0.1 || Math.abs(from.y - to.y) > 0.1)) {
      const id = worldKey(next.x, next.y, next.z);
      if (this.previousEdge === id && this.lastTick - this.previousTick < 40)
        this.avoid.set(id, this.lastTick + 60);
      this.previousEdge = id;
      this.previousTick = this.lastTick;
    }
    this.path = [];
    this.retryAt = 0;
    this.waypointDistance = Infinity;
  }

  escapeHeading(player, threats, bearing, tick) {
    const pos = player.pos;
    const safety = point => Math.min(...threats.map(e => distance(point, e)));
    if (this.mode === 'escape' && this.goal) {
      if ((!player.onGround && this.landing) || tick < this.escapeReview
        || (this.path.length && distance(pos, this.goal) > 1.2 && safety(this.goal) > safety(pos) + 2)) {
        return this.heading(player, this.goal, 'escape', tick);
      }
    }
    if (!player.onGround) return null;
    const terrain = new Terrain(this.world), candidates = [];
    for (let i = 0; i < 10; i++) {
      const angle = bearing + (i - 4.5) * Math.PI / 9;
      const radius = 10 + (i * 3 + Math.floor(tick / 20)) % 7;
      const x = Math.floor(pos.x + radius * Math.cos(angle)) + 0.5;
      const z = Math.floor(pos.z + radius * Math.sin(angle)) + 0.5;
      for (const dy of [0, 3, -3, 6, -6]) {
        const stand = terrain.landing(x, z, pos.y + dy);
        if (stand) { candidates.push(stand); break; }
      }
    }
    candidates.sort((a, b) => safety(b) - safety(a));
    const fallback = { x: pos.x + 12 * Math.cos(bearing), y: pos.y, z: pos.z + 12 * Math.sin(bearing) };
    this.mode = 'escape';
    this.goal = fallback;
    this.path = [];
    for (const [id, expiry] of this.avoid) if (expiry <= tick) this.avoid.delete(id);
    let best = -Infinity;
    for (const candidate of candidates.length ? candidates.slice(0, 3) : [fallback]) {
      const budget = this.budget ? this.budget.request(undefined, 144) : 144;
      if (this.budget && budget <= 0) break;
      const path = route(terrain, pos, candidate, this.avoid, true, null, budget);
      if (this.budget) this.budget.refund(budget - (route.lastExpanded || 0));
      const end = path.at(-1);
      if (!end) continue;
      const rank = safety(end) - 0.15 * end.cost;
      if (rank > best) {
        this.goal = { x: end.x, y: end.y, z: end.z };
        this.path = path;
        best = rank;
      }
      if (distance(end, candidate) < 1 && safety(end) > safety(pos) + 3) break;
    }
    this.escapeReview = tick + 8;
    this.retryAt = this.path.length ? 0 : this.escapeReview;
    this.waypointDistance = Infinity;
    this.stuckSince = tick;
    return this.heading(player, this.goal, 'escape', tick);
  }

  sprintJump(player, edge, tick) {
    const { pos, vel } = player;
    const { parent: from, ux, uz, span } = edge;
    const angle = Math.atan2(uz, ux);
    const along = (pos.x - from.x) * ux + (pos.z - from.z) * uz;
    const speed = vel.x * ux + vel.z * uz;
    if (this.takeoff?.edge !== edge) {
      // A level four-block gap needs the momentum of a running hop. Use
      // the rear support for that hop, then jump again on the landing tick.
      const boost = span === 5 && edge.y === from.y && speed < 0.2 && along < 0.34;
      this.takeoff = { edge, phase: 'APPROACH_EDGE', started: tick, boost,
        backing: span >= 4 && speed < 0.1 && along > -0.35 && along < 0.34 };
    }
    const state = this.takeoff;
    const toward = (x, z) => Math.atan2(z - pos.z, x - pos.x);
    if (state.boost && tick - state.started > 32) state.boost = false;
    if (state.boost) {
      if (!state.hopping) {
        if (along > -1.44) return { angle: angle + Math.PI, cameraAngle: angle, sprint: false,
          sneak: along < -1.29, jump: false };
        state.hopping = true;
        state.hopTick = tick;
        return { angle, sprint: true, jump: true };
      }
      if (!player.onGround) {
        // Skip early thrust if full acceleration would miss the far lip.
        const n = Math.max(0, 12 - (tick - state.hopTick));
        const decay = (1 - 0.91 ** n) / 0.09;
        const projected = along + speed * decay + 0.02548 * (n - 0.91 * decay) / 0.09;
        return { angle, sprint: true, jump: false, coast: projected > 0.78 };
      }
      state.boost = state.backing = false;
      state.started = tick;
    }
    if (!player.onGround) state.phase = 'AIR_STEER';
    else if (state.phase === 'AIR_STEER') state.phase = 'LAND_STABILIZE';
    if (state.phase === 'LAND_STABILIZE') {
      const landed = Math.floor(pos.x) === Math.floor(edge.x) && Math.floor(pos.z) === Math.floor(edge.z)
        && Math.abs(pos.y - edge.y) < 0.12;
      if (!landed && Math.max(Math.abs(pos.x - edge.x), Math.abs(pos.z - edge.z)) < 0.8 && Math.abs(pos.y - edge.y) < 0.12)
        return { angle: toward(edge.x, edge.z), jump: false, sprint: false };
      if (landed) this.path.shift();
      else this.path = [];
      this.takeoff = null;
      this.waypointDistance = Infinity;
      this.retryAt = 0;
      return { angle, sprint: false, jump: false, coast: true };
    }
    if (state.phase === 'AIR_STEER') {
      // Estimate the remaining coast under normal gravity and air drag. Short
      // diagonals and downhill jumps need to shed momentum before the apex.
      let y = pos.y, vy = vel.y, ticks = 0;
      while (ticks < 20 && (vy > 0 || y > edge.y)) {
        y += vy;
        vy = (vy - 0.08) * 0.98;
        ticks++;
      }
      const coast = (1 - 0.91 ** ticks) / 0.09;
      const remaining = (edge.x - pos.x) * ux + (edge.z - pos.z) * uz;
      const overshoot = speed * coast - remaining;
      if (overshoot > 0.15)
        return { angle: angle + Math.PI, cameraAngle: angle, jump: false, sprint: false };
      if (distance(pos, edge) < 0.35 || overshoot > -0.1)
        return { angle, jump: false, sprint: false, coast: true };
      return { angle: toward(edge.x, edge.z), jump: false, sprint: true };
    }
    if (tick - state.started > 20) {
      this.path = [];
      this.takeoff = null;
      return null;
    }
    if (state.backing && along > -0.4)
      return { angle: toward(from.x - 0.45 * ux, from.z - 0.45 * uz), cameraAngle: angle, jump: false, sprint: false };
    state.backing = false;
    const leaving = speed > 0 && (Math.abs(pos.x + vel.x - from.x) >= 0.5 || Math.abs(pos.z + vel.z - from.z) >= 0.5);
    if (along >= (span >= 4 ? 0.34 : 0.22) || leaving) {
      state.phase = 'SPRINT_TAKEOFF';
      return { angle, jump: true, sprint: true };
    }
    return { angle: toward(from.x + 0.42 * ux, from.z + 0.42 * uz), sprint: true, jump: false };
  }

  heading(player, goal, mode, tick, approach, opts = {}) {
    if (approach?.parkour != null && !approach.canMine) { opts = approach; approach = null; }
    const parkour = opts.parkour === true;
    if (parkour !== this.parkour) {
      this.reset();
      this.parkour = parkour;
    }
    this.lastTick = tick;
    const pos = player.pos;
    if (this.runway && this.mode === mode) {
      if (!player.onGround) return { angle: this.runway.angle, jump: false, sprint: true };
      this.path.splice(0, this.runway.skip);
      this.runway = null;
      this.waypointDistance = Infinity;
    }
    const waypoint = this.path[0];
    if (this.takeoff && waypoint === this.takeoff.edge && mode === this.mode)
      return this.sprintJump(player, waypoint, tick);
    this.takeoff = null;
    if (approach && waypoint && (waypoint.y - pos.y > 1.25 || distance(pos, waypoint) > 2.75)) {
      this.path = [];
      this.landing = null;
      this.waypointDistance = Infinity;
      this.retryAt = 0;
    }
    if (this.landing && !player.onGround) {
      const d = distance(pos, this.landing);
      if (d < 0.22) return null;
      return { angle: Math.atan2(this.landing.z - pos.z, this.landing.x - pos.x), jump: false, sprint: player.control.sprint };
    }
    this.landing = null;
    const shifted = this.goal && (distance(goal, this.goal) >= 1.25 || Math.abs(goal.y - this.goal.y) > 1);
    if (!this.goal || mode !== this.mode || (shifted && (!this.path.length || tick >= this.reviewAt))) {
      this.path = [];
      this.retryAt = 0;
      this.goal = { ...goal };
      this.mode = mode;
      this.waypointDistance = Infinity;
    }
    while (this.path.length && !this.path[0].parkourJump && distance(pos, this.path[0]) < (approach && this.path.length === 1 ? 0.12 : 0.43)
      && Math.abs(pos.y - this.path[0].y) < 0.61) {
      this.path.shift();
      this.waypointDistance = Infinity;
    }
    if (this.path.length && player.onGround) {
      const next = this.path[0], d = distance(pos, next);
      if (d < this.waypointDistance - 0.12) {
        this.waypointDistance = d;
        this.stuckSince = tick;
      } else if (tick - this.stuckSince >= 16) {
        this.avoid.set(worldKey(next.x, next.y, next.z), tick + 50);
        this.path = [];
        this.retryAt = 0;
      }
      if (this.path.length) {
        const live = new Terrain(this.world).landing(next.x, next.z, next.y);
        if (!live || live.y !== next.y) { this.path = []; this.retryAt = 0; }
      }
    }
    if (!this.path.length && tick >= this.retryAt && player.onGround) {
      for (const [id, expiry] of this.avoid) if (tick >= expiry) this.avoid.delete(id);
      for (const [id, expiry] of this.unreachable) if (tick >= expiry) this.unreachable.delete(id);
      const negKey = !approach ? `${mode}:${Math.floor(goal.x)},${Math.floor(goal.y)},${Math.floor(goal.z)}` : null;
      if (negKey && this.unreachable.has(negKey)) return null;
      const desired = approach ? (this.budget ? this.budget.maxApproach : 4096) : 144;
      const granted = this.budget ? this.budget.request(undefined, desired) : desired;
      if (granted > 0) {
        this.path = route(new Terrain(this.world), pos, goal, this.avoid, mode === 'escape' || mode === 'roam', approach, granted, parkour);
        if (this.budget) this.budget.refund(granted - (route.lastExpanded || 0));
        this.goal = { ...goal };
        this.reviewAt = tick + (distance(pos, goal) > 16 ? 10 : 5);
        this.retryAt = this.path.length ? 0 : tick + 8;
        if (!this.path.length && negKey) this.unreachable.set(negKey, tick + 24);
        this.waypointDistance = Infinity;
        this.stuckSince = tick;
      }
    }
    const first = this.path[0], second = this.path[1];
    if (first && second?.jump && !first.jump && player.onGround && player.control.sprint) {
      const dx = second.x - first.x, dz = second.z - first.z;
      const along = player.vel.x * dx + player.vel.z * dz;
      const inLine = Math.abs((pos.x - first.x) * dz - (pos.z - first.z) * dx) < 0.25;
      if (inLine && along > 0.1 && distance(pos, second) < (second.gap ? 2.4 : 2.1))
        this.path.shift();
    }
    const next = this.path[0];
    if (!next) return null;
    if (next.parkourJump) return this.sprintJump(player, next, tick);
    if (parkour && player.onGround && player.control.sprint && this.path.length >= 5) {
      const dx = this.path[1].x - next.x, dz = this.path[1].z - next.z;
      const runway = this.path.slice(0, 5);
      const terrain = new Terrain(this.world);
      if ((!dx || !dz) && runway.every((n, i) => !n.jump && n.y === pos.y &&
          n.x === next.x + i * dx && n.z === next.z + i * dz &&
          terrain.clear(n.x, n.z, n.y, n.y + 3.05))) {
        this.runway = { angle: Math.atan2(dz, dx), skip: 3 };
        return { angle: this.runway.angle, sprint: true, jump: true };
      }
    }
    const jump = !!(next.jump && player.onGround && (next.gap || next.y > pos.y + 0.6));
    if (jump && parkour && next.gap) {
      // Short level/downhill hops take off immediately but still need to brake.
      this.takeoff = { edge: next, phase: 'SPRINT_TAKEOFF', started: tick };
    } else if (jump) this.landing = next;
    const dx = next.x - pos.x, dz = next.z - pos.z;
    const following = this.path[1];
    let sprint = !!next.gap;
    if (following && !sprint) {
      const fx = following.x - next.x, fz = following.z - next.z;
      const straight = dx * fx + dz * fz > 0.6 * Math.hypot(dx, dz) * Math.hypot(fx, fz);
      sprint = straight && next.y >= pos.y - 0.6;
    }
    return { angle: Math.atan2(dz, dx), jump, sprint };
  }
}

module.exports = { workerTick, Terrain, PARKOUR_JUMP_OFFSETS, GroundNavigator, MinHeap, PathBudgetScheduler, BACKPRESSURE_LEVELS, localKey };
