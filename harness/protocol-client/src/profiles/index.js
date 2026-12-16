const packets = require('../packets');
const { playHotyCodyDusky } = require('./hotycodydusky');
const { gameContract, supportedMatrixGames } = require('../matrix');

const verificationPlayTitle = /^(?:请验证你是人类\.{3}开始！|第三关\s*·\s*向右推动滑块到底，完全嵌合)$/;

const PROFILE_DEFINITIONS = {
  iamnotarobot: { kind: 'walk', cadenceMs: 50, interaction: 'block-dig',
    markers: { activePlay: verificationPlayTitle } },
  bingo: { kind: 'bingo-walk', cadenceMs: 250, stride: 0.25, grounded: true, interaction: 'swing', mechanism: 'task-progress' },
  tntrun: { kind: 'walk', cadenceMs: 80, stride: 0.1, sprint: true, jumpEvery: 12, interaction: 'swing', mechanism: 'floor-break' },
  parkourtag: { kind: 'walk', cadenceMs: 80, stride: 0.1, sprint: true, jumpEvery: 8, interaction: 'look', mechanism: 'tag-chase' },
  battlebox: { kind: 'look', cadenceMs: 180, yawStep: 7, sprint: true, jumpEvery: 16, interaction: 'combat', mechanism: 'weapon-combat' },
  lasershowdown: { kind: 'look', cadenceMs: 180, yawStep: 8, interaction: 'swing', mechanism: 'laser-shot' },
  skywars: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, interaction: 'use-item', mechanism: 'resource-combat' },
  skyblockle: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, interaction: 'use-item', mechanism: 'resource-combat' },
  tgttos: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 5, interaction: 'look', mechanism: 'parkour-finish' },
  dragoneggcarnival: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 14, interaction: 'entity', mechanism: 'egg-objective' },
  parkourwarrior: { kind: 'walk', cadenceMs: 70, stride: 0.1, sprint: true, jumpEvery: 4, interaction: 'look', mechanism: 'checkpoint' },
  hotycodydusky: { kind: 'walk', cadenceMs: 100, interaction: 'entity',
    markers: { activePlay: /鳕鱼点名啦|鳕鱼抓人倒数/ } },
  buildmart: { kind: 'walk', cadenceMs: 120, stride: 0.06, interaction: 'build', mechanism: 'collect-place-submit' },
  dodgebolt: { kind: 'look', cadenceMs: 180, yawStep: 8, interaction: 'combat', mechanism: 'arrow-round' },
  acerace: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 6, interaction: 'look', mechanism: 'checkpoint-race' },
  riptide: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 8, interaction: 'use-item', mechanism: 'raft-stage' },
  'frostbite-conquest': { kind: 'walk', cadenceMs: 200, interaction: 'attack', markers: { activePlay: /^争夺开始$/ } },
  'frostbite-showdown': { kind: 'look', cadenceMs: 180, yawStep: 6, interaction: 'use-item', mechanism: 'freeze-cycle' },
  laserbox: { kind: 'look', cadenceMs: 180, yawStep: 8, interaction: 'swing', mechanism: 'two-target-laser' },
  craftingfeast: { kind: 'walk', cadenceMs: 150, stride: 0.12, interaction: 'entity', mechanism: 'take-order' },
  sulfursoccer: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, targetEntityTypes: ['sulfur_cube'], interaction: 'combat', mechanism: 'kick-pearl-score' },
};

// Keep game behavior data-driven.  The profile owns client actions; the matrix
// owns the evidence and lifecycle contract.  Combining them here gives callers
// one immutable object and makes drift fail in tests instead of at runtime.
const GAME_PROFILES = Object.freeze(Object.fromEntries(
  Object.entries(PROFILE_DEFINITIONS).map(([game, profile]) => {
    const contract = gameContract(game);
    return [game, Object.freeze({
      ...profile,
      game,
      actions: contract.actions,
      mechanism: profile.mechanism || contract.mechanism,
      contract,
    })];
  }),
));

if (Object.keys(GAME_PROFILES).some(game => !supportedMatrixGames().includes(game)))
  throw new Error('game action profile is missing from the executable test matrix');

const GAME_TITLES = new Map(Object.entries({
  '人机验证': 'iamnotarobot', 'I am not a ROBOT': 'iamnotarobot',
  '宾果飞速': 'bingo', '跑酷追击': 'parkourtag', '斗战方框': 'battlebox', 'TNT飞跃': 'tntrun',
  '激光乱斗': 'lasershowdown', '空岛乱斗': 'skywars', '空岛生存战': 'skyblockle', '去到另一边': 'tgttos',
  '龙蛋狂欢': 'dragoneggcarnival', '跑路战士': 'parkourwarrior', '烫手鳕鱼': 'hotycodydusky',
  '匹配赛建': 'buildmart', '躲避箭': 'dodgebolt', '王牌竞速': 'acerace', '激流勇进': 'riptide',
  '霜冻纷争': 'frostbite-conquest', '霜冻纷争 · Frostbite Conquest': 'frostbite-conquest', '争夺开始': 'frostbite-conquest', '霜冻决斗': 'frostbite-showdown', '激光方盒': 'laserbox', '硫方足球': 'sulfursoccer', '合成盛宴': 'craftingfeast',
}));

function announcedGame(packetName, text) {
  if (packetName === 'set_title_text')
    return verificationPlayTitle.test(text) ? 'iamnotarobot' : GAME_TITLES.get(text);
  const header = text.match(/^([^•]+?)\s*•\s*(?:开赛|即将开始)$/);
  if (header) return GAME_TITLES.get(header[1].trim()) ?? null;
  if (/^(鳕鱼点名啦|第\s*\d+\s*趟\s*•\s*鳕鱼抓人倒数)/.test(text)) return 'hotycodydusky';
}

function actionProfile(settings) {
  if (settings.action !== 'game') {
    if (settings.action === 'bingo-walk') return GAME_PROFILES.bingo;
    return { kind: settings.action, cadenceMs: 50, stride: 0.05, yawStep: 3 };
  }
  return GAME_PROFILES[String(settings.game || '').toLowerCase()] || {
    kind: 'observe', cadenceMs: 100,
  };
}

function supportedGameProfiles() {
  return Object.keys(GAME_PROFILES);
}

function recordMechanism(ctx, key) {
  ctx.record('mechanismPackets', key);
}

function phaseAllows(profile, phase, action) {
  const allowed = profile.contract?.phaseActions?.[phase];
  return !allowed || allowed.includes(action);
}

const ACTION_INTERVALS = Object.freeze({
  look: 10,
  sprint: 20,
  jump: 12,
  'use-item': 20,
  attack: 20,
  'entity-interact': 20,
  swing: 10,
  'block-dig': 20,
  'block-place': 20,
  'block-interact': 20,
  submit: 20,
});

function blockTarget(ctx) {
  const target = ctx.targetBlock;
  if (!target || !Number.isInteger(target.x) || !Number.isInteger(target.y) || !Number.isInteger(target.z)) return null;
  return target;
}

// ---------------------------------------------------------------------------
// Geometry and aim helpers.  Movement is bounded client input; aim and reach
// checks use only coordinates the server already told the client about, so the
// harness never invents targets.
// ---------------------------------------------------------------------------

function locationOf(ctx, entityId) {
  if (typeof ctx.entityLocation !== 'function' || !Number.isInteger(entityId)) return null;
  const location = ctx.entityLocation(entityId);
  if (!location || ![location.x, location.y, location.z].every(Number.isFinite)) return null;
  return location;
}

function distanceTo(ctx, location) {
  return Math.hypot(
    location.x - ctx.position.x,
    location.y - ctx.position.y,
    location.z - ctx.position.z);
}

function inReach(ctx, entityId, reach = 4.5) {
  const location = locationOf(ctx, entityId);
  return location != null && distanceTo(ctx, location) <= reach;
}

// Prefer the nearest server-observed block the player can actually reach; fall
// back to the single target block when the server has only sent one update.
function nearestObservedBlock(ctx, reach = 4.5) {
  const blocks = Array.isArray(ctx.recentBlocks) ? ctx.recentBlocks : [];
  let best = null;
  let bestDistance = Infinity;
  for (const block of blocks) {
    if (![block.x, block.y, block.z].every(Number.isFinite)) continue;
    const distance = distanceTo(ctx, block);
    if (distance <= reach && distance < bestDistance) {
      best = block;
      bestDistance = distance;
    }
  }
  return best;
}

const EYE_HEIGHT = 1.62;

function aimAt(ctx, location) {
  const dx = location.x - ctx.position.x;
  const dy = location.y + EYE_HEIGHT - (ctx.position.y + EYE_HEIGHT);
  const dz = location.z - ctx.position.z;
  const yaw = Math.atan2(-dx, dz) * 180 / Math.PI;
  const pitch = Math.max(-90, Math.min(90, -Math.atan2(dy, Math.hypot(dx, dz)) * 180 / Math.PI));
  ctx.position.yaw = yaw;
  ctx.position.pitch = pitch;
  packets.look(ctx.client, yaw, pitch, true);
  ctx.record('actionTypes', 'look');
}

function lookAround(ctx, profile, mechanism) {
  const yaw = (ctx.position.yaw || 0) + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 3);
  ctx.position.yaw = yaw;
  packets.look(ctx.client, yaw, ctx.position.pitch || 0, true);
  ctx.record('actionTypes', 'look');
  if (mechanism) recordMechanism(ctx, mechanism);
}

function doSprint(ctx) {
  if (ctx.entityId == null) return;
  packets.sprint(ctx.client, ctx.entityId, true);
  ctx.record('actionTypes', 'sprint');
}

function doJump(ctx) {
  packets.input(ctx.client, { forward: true, sprint: true, jump: true });
  ctx.record('actionTypes', 'jump');
}

function doUse(ctx, mechanism) {
  packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
  ctx.record('actionTypes', 'use-item');
  recordMechanism(ctx, mechanism);
}

function doSwing(ctx, mechanism) {
  packets.swing(ctx.client, ctx.nextSequence());
  ctx.record('actionTypes', 'swing');
  recordMechanism(ctx, mechanism);
}

function doInteract(ctx, entityId, mechanism) {
  packets.useEntity(ctx.client, entityId, { x: 0, y: 0.5, z: 0 });
  ctx.record('actionTypes', 'entity-interact');
  recordMechanism(ctx, mechanism);
}

function doAttack(ctx, entityId, mechanism) {
  const location = locationOf(ctx, entityId);
  if (location) aimAt(ctx, location);
  packets.attack(ctx.client, entityId);
  ctx.record('actionTypes', 'attack');
  recordMechanism(ctx, mechanism);
}

function itemLabel(item) {
  if (!item) return '';
  return String(item.name || item.itemId || item.itemType || item.type || '');
}

// Select a real hotbar slot before a mechanism action.  Falls back to the first
// occupied slot when the server item id is not descriptive.
function selectWeapon(ctx) {
  if (!Array.isArray(ctx.hotbar) || typeof ctx.selectHeldSlot !== 'function') return false;
  let slot = ctx.hotbar.findIndex(item => /sword|axe|bow|trident|pickaxe|shovel|hoe|snowball|egg/i.test(itemLabel(item)));
  if (slot < 0) slot = ctx.hotbar.findIndex(Boolean);
  if (slot < 0) return false;
  if (slot === ctx.heldSlot) return true;
  return ctx.selectHeldSlot(slot) === true;
}

function walkPattern(ctx, profile, mechanism) {
  const base = ctx.origin || ctx.position;
  const extent = profile.kind === 'bingo-walk' ? 8 : 40;
  const phaseStep = (ctx.step || 0) % (extent * 2);
  const stride = profile.stride || 0.08;
  ctx.position.x = base.x + (phaseStep < extent ? phaseStep : extent * 2 - phaseStep) * stride;
  packets.position(ctx.client, ctx.position, profile.grounded === true);
  ctx.record('actionTypes', profile.kind === 'bingo-walk' ? 'move-ground' : 'move');
  recordMechanism(ctx, mechanism || profile.mechanism);
}

function stepToward(ctx, location, profile, speed = 0.2) {
  const dx = location.x - ctx.position.x;
  const dz = location.z - ctx.position.z;
  const length = Math.hypot(dx, dz) || 1;
  const nextX = ctx.position.x + (dx / length) * speed;
  const nextZ = ctx.position.z + (dz / length) * speed;
  const yaw = Math.atan2(-dx, dz) * 180 / Math.PI;
  ctx.position.x = nextX;
  ctx.position.z = nextZ;
  ctx.position.yaw = yaw;
  packets.positionLook(ctx.client, {
    x: nextX, y: ctx.position.y, z: nextZ, yaw, pitch: ctx.position.pitch || 0,
  }, true);
  ctx.record('actionTypes', 'move');
  recordMechanism(ctx, profile.mechanism);
}

// ---------------------------------------------------------------------------
// Per-game progress behaviors.  Each strategy uses server-observed entities,
// blocks, inventory and windows instead of firing every action blindly.
// ---------------------------------------------------------------------------

function runner(ctx, profile) {
  // Start along the course's spawn facing. A local detour can carry the runner
  // around a wall, then the next decision tries the original heading again.
  const pos = ctx.position;
  const heading = ((ctx.origin?.yaw ?? pos.yaw) + 90) * Math.PI / 180;
  const way = ctx.walkingHeading(heading, ctx.index % 2 ? -1 : 1);
  if (way) {
    const stride = 0.27;
    pos.yaw = way.angle * 180 / Math.PI - 90;
    packets.positionLook(ctx.client, { ...pos, x: pos.x + Math.cos(way.angle) * stride,
      z: pos.z + Math.sin(way.angle) * stride }, true);
    ctx.record('actionTypes', 'move');
    recordMechanism(ctx, profile.mechanism);
  }
  if (profile.actions.includes('sprint') && !ctx.memory.sprinting) {
    doSprint(ctx);
    ctx.memory.sprinting = true;
  }
  if (profile.actions.includes('jump') && (way?.jump || !profile.jumpEvery || (ctx.step || 0) % profile.jumpEvery === 0))
    doJump(ctx);
  if (way && profile.actions.includes('look')) ctx.record('actionTypes', 'look');
  if (profile.actions.includes('swing')
    && (ctx.step || 0) % (profile.jumpEvery || 20) === 0) doSwing(ctx, profile.mechanism);
  return 1;
}

function laserFighter(ctx, profile) {
  const target = ctx.nearestEntity(20, ['player']);
  const location = locationOf(ctx, target);
  if (location) aimAt(ctx, location);
  doSwing(ctx, profile.mechanism);
  if (profile.actions.includes('use-item') && (ctx.step || 0) % 2 === 0) doUse(ctx, profile.mechanism);
  return 1;
}

function playSkyIsland(ctx, profile) {
    const target = ctx.nearestEntity(16, ['player']);
    const location = locationOf(ctx, target);
    if (target != null && location && distanceTo(ctx, location) <= 4.5) {
      selectWeapon(ctx);
      doAttack(ctx, target, 'resource-combat');
    } else if (location) {
      selectWeapon(ctx);
      stepToward(ctx, location, profile, 0.25);
    } else {
      walkPattern(ctx, profile);
    }
    if ((ctx.step || 0) % 6 === 0) doUse(ctx, 'resource-combat');
    return 1;
  }

const GAME_BEHAVIORS = {
  iamnotarobot(ctx, profile) {
    if (!ctx.allowWorldMutation) return 0;
    const action = ctx.pickaxe.workJoint(ctx.position, ctx.index, ctx.tick);
    if (!action) return 0;
    ctx.record('actionTypes', action);
    if (action === 'block-dig') recordMechanism(ctx, profile.mechanism);
    return 1;
  },
  bingo(ctx, profile) {
    // Teammates can be in reach for an entire round. Keep exploring between interactions.
    if (ctx.step % 2) {
      walkPattern(ctx, profile);
    } else if (ctx.step % 8 === 0) {
      doUse(ctx, profile.mechanism);
    } else {
      const entity = ctx.nearestEntity(4.5);
      const block = ctx.allowWorldMutation && (nearestObservedBlock(ctx) || blockTarget(ctx));
      if (entity != null && inReach(ctx, entity)) {
        doInteract(ctx, entity, profile.mechanism);
      } else if (block && distanceTo(ctx, block) <= 4.5) {
        packets.dig(ctx.client, block, ctx.nextSequence());
        ctx.record('actionTypes', 'block-dig');
        recordMechanism(ctx, profile.mechanism);
      } else {
        walkPattern(ctx, profile);
      }
    }
    return 1;
  },

  tntrun(ctx, profile) { return runner(ctx, profile); },
  tgttos(ctx, profile) { return runner(ctx, profile); },
  parkourwarrior(ctx, profile) { return runner(ctx, profile); },
  hotycodydusky: playHotyCodyDusky,
  acerace(ctx, profile) { return runner(ctx, profile); },
  riptide(ctx, profile) { return runner(ctx, profile); },

  parkourtag(ctx, profile) {
    const kit = ctx.hotbar[0]?.name;
    if (kit !== 'feather' && kit !== 'ender_eye') return 0;
    const chaser = kit === 'feather';
    let opponent = null, closest = 48;
    for (const e of ctx.entities.values()) {
      if (e.type !== 'player' || e.hand !== (chaser ? 'ender_eye' : 'feather')) continue;
      const d = distanceTo(ctx, e);
      if (d < closest) { closest = d; opponent = e; }
    }
    if (opponent && chaser && closest <= 2.9 && ctx.tick >= (ctx.memory.tagReady ?? 0)) {
      doAttack(ctx, opponent.entityId, 'tag-chase');
      ctx.memory.tagReady = ctx.tick + 8;
    } else if (opponent) {
      const destination = chaser ? opponent : { x: 2 * ctx.position.x - opponent.x,
        z: 2 * ctx.position.z - opponent.z };
      stepToward(ctx, destination, profile, chaser ? 0.33 : 0.25);
    } else runner(ctx, profile);
    if (ctx.tick >= (ctx.memory.toolReady ?? 0)) {
      if (ctx.heldSlot !== 0) ctx.selectHeldSlot(0);
      doUse(ctx, profile.mechanism);
      ctx.memory.toolReady = ctx.tick + 200;
    }
    return 1;
  },

  battlebox(ctx, profile) {
    const target = ctx.nearestEntity(24, ['player']);
    const location = locationOf(ctx, target);
    if (target != null && location && distanceTo(ctx, location) <= 4.5) {
      selectWeapon(ctx);
      doAttack(ctx, target, 'weapon-combat');
      if ((ctx.step || 0) % 3 === 0) doUse(ctx, 'weapon-combat');
      return 1;
    }
    // Keep the kit equipped while closing the distance.
    selectWeapon(ctx);
    if (location) {
      aimAt(ctx, location);
      stepToward(ctx, location, profile, 0.28);
    } else {
      lookAround(ctx, profile, 'weapon-combat');
    }
    if (profile.actions.includes('sprint')) doSprint(ctx);
    if (profile.actions.includes('jump') && profile.jumpEvery && (ctx.step || 0) % profile.jumpEvery === 0)
      doJump(ctx);
    return 1;
  },

  lasershowdown(ctx, profile) { return laserFighter(ctx, profile); },
  laserbox(ctx, profile) { return laserFighter(ctx, profile); },

  skywars: playSkyIsland,
  skyblockle: playSkyIsland,

  dragoneggcarnival(ctx, profile) {
    // The mirror spawns are outside tracking range of the central End fight.
    // Move towards the island before choosing a visible objective.
    const pearl = ctx.hotbar?.findIndex(item => item?.name === 'ender_pearl') ?? -1;
    if (pearl >= 0 && Math.hypot(ctx.position.x, ctx.position.z) > 65) {
      if (ctx.tick - (ctx.memory.thrownAt ?? -Infinity) < 100) return 0;
      ctx.selectHeldSlot(pearl);
      aimAt(ctx, { x: 0, y: ctx.position.y + 70, z: 0 });
      doUse(ctx, profile.mechanism);
      ctx.memory.thrownAt = ctx.tick;
      return 1;
    }
    const bow = ctx.hotbar?.findIndex(item => item?.name === 'bow') ?? -1;
    const objective = ctx.nearestEntity(85, ['end_crystal']) ?? ctx.nearestEntity(85, ['ender_dragon']);
    const target = objective ?? ctx.nearestEntity(24, ['item', 'interaction']);
    const location = locationOf(ctx, target);
    if (location && objective != null && bow >= 0) {
      if (ctx.heldSlot !== bow) ctx.selectHeldSlot(bow);
      aimAt(ctx, location);
      if (ctx.memory.drawnAt == null) {
        doUse(ctx, profile.mechanism);
        ctx.memory.drawnAt = ctx.tick;
      } else if (ctx.tick - ctx.memory.drawnAt >= 20) {
        packets.releaseItem(ctx.client, ctx.nextSequence());
        ctx.memory.drawnAt = null;
      }
    } else if (target != null && location && distanceTo(ctx, location) <= 4.5) {
      doInteract(ctx, target, 'egg-objective');
    } else if (location) {
      stepToward(ctx, location, profile, 0.3);
    } else {
      walkPattern(ctx, profile);
    }
    return 1;
  },

  buildmart(ctx, profile) {
    const target = nearestObservedBlock(ctx) || blockTarget(ctx);
    if (ctx.allowWorldMutation && target) {
      // Alternate harvesting the observed material block and placing at the plot.
      if ((ctx.step || 0) % 2 === 0) {
        packets.dig(ctx.client, target, ctx.nextSequence());
        ctx.record('actionTypes', 'block-dig');
      } else {
        packets.place(ctx.client, target, ctx.nextSequence());
        ctx.record('actionTypes', 'block-place');
      }
      recordMechanism(ctx, 'collect-place-submit');
      return 1;
    }
    walkPattern(ctx, profile);
    if (profile.actions.includes('look') && (ctx.step || 0) % 4 === 0) lookAround(ctx, profile, null);
    return 1;
  },

  dodgebolt(ctx, profile) {
    const bow = ctx.hotbar.findIndex(stack => stack?.name === 'bow');
    if (bow < 0) return 0;
    // Both teams face the other half at spawn. Preserve that bearing while
    // chasing tokens, even when a correction subsequently rotates the player.
    const yaw = ctx.memory.spawnYaw ??= ctx.origin?.yaw ?? ctx.position.yaw;
    const angle = yaw * Math.PI / 180;
    const forward = e => (e.z - ctx.position.z) * Math.cos(angle) - (e.x - ctx.position.x) * Math.sin(angle);
    const players = [...ctx.entities.values()].filter(e => e.type === 'player' && !e.dead
      && e.entityId !== ctx.entityId && Math.abs(e.y - ctx.position.y) < 3 && distanceTo(ctx, e) <= 64);
    if (!Object.values(ctx.inventory).some(stack => stack?.name === 'arrow')) {
      ctx.memory.drawnAt = null;
      let arrow = null, closest = 32;
      for (const e of ctx.entities.values()) {
        if (e.type !== 'item' || e.displayItem !== 'arrow') continue;
        const d = distanceTo(ctx, e);
        if (d < closest) { closest = d; arrow = e; }
      }
      // Leave the pickup lane clear if another player is already closer.
      if (arrow && players.some(p => Math.hypot(p.x - arrow.x, p.z - arrow.z) + 0.25 < closest)) return 0;
      if (arrow) stepToward(ctx, arrow, profile);
      return arrow ? 1 : 0;
    }
    const location = players.length
      ? players.filter(p => forward(p) > 1).sort((a, b) => forward(b) - forward(a))[0]
      : locationOf(ctx, ctx.nearestEntity(64, ['player']));
    if (!location) return 0;
    aimAt(ctx, location);
    if (ctx.heldSlot !== bow) ctx.selectHeldSlot(bow);
    if (ctx.memory.drawnAt == null) {
      doUse(ctx, profile.mechanism);
      ctx.memory.drawnAt = ctx.tick;
    } else if (ctx.tick - ctx.memory.drawnAt >= 20) {
      packets.releaseItem(ctx.client, ctx.nextSequence());
      ctx.memory.drawnAt = null;
    }
    return 1;
  },

  'frostbite-conquest'(ctx) {
    const supply = ctx.hotbar[0]?.name;
    if (ctx.memory.drawingSupply !== supply || ctx.inventory?.[5]?.name === 'ice') {
      ctx.memory.drawnAt = null;
      ctx.memory.drawingSupply = supply;
    }
    if (ctx.inventory?.[5]?.name === 'ice') return 0;
    const visible = [...ctx.entities.values()];
    const closest = predicate => visible.filter(predicate)
      .sort((a, b) => distanceTo(ctx, a) - distanceTo(ctx, b))[0];
    const open = e => e.type === 'text_display' && /^(最外圈 [1-8]|内圈 [1-4]|中央)\s/.test(e.text || '');
    const core = visible.find(e => open(e) && e.text.startsWith('中央'));
    const point = (ctx.index % 4 !== 0 && core) || closest(open);
    const loot = closest(e => e.type === 'item_display' && e.displayItem === 'gold_block');
    const ally = closest(e => e.type === 'player' && e.helmet === 'ice'
      && e.legColor != null && e.legColor === ctx.legColor);
    const enemy = closest(e => (e.type === 'player' || e.type === 'mannequin') && e.helmet === 'leather_helmet'
      && e.legColor != null && e.legColor !== ctx.legColor);
    const runner = ctx.index % 4 === 0;
    const target = ally && distanceTo(ctx, ally) < 10 ? ally
      : enemy && distanceTo(ctx, enemy) < 8 ? enemy : runner && loot && !supply && distanceTo(ctx, loot) < 32 ? loot : point;
    const allyRange = supply === 'echo_shard' ? 16 : supply === 'crossbow' ? 24 : 32;
    const rescueShot = ally && distanceTo(ctx, ally) <= allyRange && ['crossbow', 'echo_shard'].includes(supply);
    if (supply && (['glow_ink_sac', 'sugar', 'ender_chest'].includes(supply) || (supply === 'snowball' && enemy && distanceTo(ctx, enemy) <= 18) || (supply === 'blaze_rod' && enemy && distanceTo(ctx,enemy) < 9) || (supply === 'armor_stand' && enemy && distanceTo(ctx, enemy) < 10)
      || (supply === 'bow' && enemy && distanceTo(ctx, enemy) <= 32) || rescueShot)) {
      ctx.selectHeldSlot(0);
      if (rescueShot || enemy) aimAt(ctx, rescueShot ? ally : enemy);
      const useSupply = () => {
        const ranged = supply === 'bow' || supply === 'crossbow';
        if (ranged && ctx.memory.drawnAt != null) {
          if (ctx.tick - ctx.memory.drawnAt < (supply === 'crossbow' ? 30 : 14)) return;
          packets.releaseItem(ctx.client, ctx.nextSequence());
          if (supply === 'crossbow') doUse(ctx, 'team-item');
          ctx.memory.drawnAt = null;
        } else {
          doUse(ctx,'team-item');
          if (ranged) ctx.memory.drawnAt = ctx.tick;
        }
      };
      if (ctx.afterMove) ctx.afterMove(useSupply);
      else useSupply();
      return 1;
    }
    if ((target === ally || target === enemy) && target && distanceTo(ctx,target) <= 2.9) {
      if (ctx.heldSlot !== 0) ctx.selectHeldSlot(0);
      aimAt(ctx,target);
      const strike = () => doAttack(ctx,target.entityId,target === ally ? 'team-rescue' : 'freeze-cycle');
      if (ctx.afterMove) ctx.afterMove(strike,target);
      else strike();
      return 1;
    }
    if (target) {
      const goal = { x: target.x, y: target.y - (target === point ? 3.8 : target === loot ? 1 : 0), z: target.z };
      if (Math.hypot(goal.x - ctx.position.x, goal.z - ctx.position.z) > (target === loot ? 0.8 : 2)) {
        const way = ctx.navigate(goal, 'conquest-' + target.entityId);
        if (way) {
          const yaw = way.angle * 180 / Math.PI - 90;
          packets.positionLook(ctx.client, { ...ctx.position, yaw, x: ctx.position.x + 0.26 * Math.cos(way.angle),
            z: ctx.position.z + 0.26 * Math.sin(way.angle) }, true);
          if (way.jump) packets.input(ctx.client, { forward: true, jump: true });
          ctx.record('actionTypes', 'move');
          recordMechanism(ctx, target === loot ? 'supply-run' : target === ally ? 'team-rescue' : 'capture-point');
          return 1;
        }
      }
    }
    return 0;
  },

  'frostbite-showdown'(ctx, profile) {
    const target = ctx.nearestEntity(16, ['player']);
    const location = locationOf(ctx, target);
    if (location) aimAt(ctx, location);
    else lookAround(ctx, profile, null);
    doUse(ctx, 'freeze-cycle');
    return 1;
  },

  craftingfeast(ctx, profile) {
    let guest = null, distance = 32;
    for (const entity of ctx.entities.values()) {
      if (entity.type === 'player' || !/点餐.+\d+\s*s$/.test(entity.customName || '')) continue;
      const d = distanceTo(ctx, entity);
      if (d < distance) { guest = entity; distance = d; }
    }
    if (!guest) walkPattern(ctx, profile);
    else if (distance > 3) stepToward(ctx, guest, profile);
    else if (ctx.tick >= (ctx.memory.orderReady ?? 0)) {
      aimAt(ctx, guest);
      doInteract(ctx, guest.entityId, profile.mechanism);
      ctx.memory.orderReady = ctx.tick + 10;
    }
    return 1;
  },

  sulfursoccer(ctx, profile) {
    // The keeper gets three direction controls. Choose once per penalty,
    // otherwise two deterministic teams can block the centre indefinitely.
    const panes = ctx.hotbar?.slice(0, 3);
    if (panes?.length === 3 && panes.every(p => /^(lime|gray)_stained_glass_pane$/.test(p?.name))) {
      ctx.memory.keeperLane ??= (ctx.index + Math.floor(ctx.tick / 20)) % 3;
      if (ctx.heldSlot !== ctx.memory.keeperLane) ctx.selectHeldSlot(ctx.memory.keeperLane);
      return 1;
    }
    ctx.memory.keeperLane = null;
    const target = ctx.nearestEntity(6, profile.targetEntityTypes);
    const location = locationOf(ctx, target);
    if (target != null && location && distanceTo(ctx, location) <= 4.5) {
      doAttack(ctx, target, 'kick-pearl-score');
      if ((ctx.step || 0) % 4 === 0) doUse(ctx, 'kick-pearl-score');
    } else if (location && ctx.hotbar?.some(item => item?.name === 'ender_pearl')) {
      stepToward(ctx, location, profile, 0.3);
    } else if (ctx.hotbar?.some(item => item?.name === 'ender_pearl')) {
      // Only regulation supplies a pearl. Waiting penalty takers are anchored
      // off the pitch and every attempted step would cause a server setback.
      walkPattern(ctx, profile);
      if ((ctx.step || 0) % 6 === 0) doUse(ctx, 'kick-pearl-score');
    } else return 0;
    return 1;
  },
};

// ---------------------------------------------------------------------------
// Low-level action emitter used by the non-progress phases (voting, preparation
// kit selection and block interaction) and as a legacy fallback.
// ---------------------------------------------------------------------------

function emitAction(action, profile, ctx) {
  const type = typeof action === 'string' ? action : action.type;
  const every = Number.isInteger(action?.every) ? action.every : ACTION_INTERVALS[type] || 20;
  if (ctx.step % every !== 0) return 0;
  const emitted = () => { ctx.record('actionTypes', type); return 1; };
  const mechanism = typeof action === 'object' && action.mechanism ? action.mechanism : profile.mechanism;
  const point = ctx.position;
  switch (type) {
    case 'look':
      packets.look(ctx.client, point.yaw + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 3), point.pitch);
      recordMechanism(ctx, mechanism);
      return emitted();
    case 'sprint':
      if (ctx.entityId == null) return 0;
      packets.sprint(ctx.client, ctx.entityId, true);
      recordMechanism(ctx, 'sprint');
      return emitted();
    case 'jump':
      packets.input(ctx.client, { forward: true, sprint: profile.sprint === true, jump: true });
      recordMechanism(ctx, 'jump');
      return emitted();
    case 'swing':
      packets.swing(ctx.client, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    case 'use-item':
      packets.useItem(ctx.client, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    case 'attack': {
      const target = ctx.nearestEntity(6, profile.targetEntityTypes);
      if (target != null) packets.attack(ctx.client, target);
      else packets.swing(ctx.client, ctx.nextSequence());
      recordMechanism(ctx, `${mechanism}${target != null ? '' : '-search'}`);
      return emitted();
    }
    case 'entity-interact': {
      const target = ctx.nearestEntity(6, profile.targetEntityTypes);
      if (target == null) return 0;
      packets.useEntity(ctx.client, target, ctx.entityLocation?.(target));
      recordMechanism(ctx, mechanism);
      return emitted();
    }
    case 'block-dig': {
      if (!ctx.allowWorldMutation) return 0;
      const target = blockTarget(ctx);
      if (!target) return 0;
      packets.dig(ctx.client, target, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    }
    case 'block-place': {
      if (!ctx.allowWorldMutation) return 0;
      const target = blockTarget(ctx);
      if (!target) return 0;
      packets.place(ctx.client, target, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    }
    case 'block-interact': {
      const target = blockTarget(ctx);
      if (!target) return 0;
      packets.interactBlock(ctx.client, target, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    }
    case 'submit': {
      if (ctx.window && packets.clickWindow(ctx.client, ctx.window, Number.isInteger(ctx.submitSlot) ? ctx.submitSlot : 0)) {
        recordMechanism(ctx, mechanism);
        return emitted();
      }
      const target = ctx.nearestEntity(6);
      if (target != null) {
        packets.useEntity(ctx.client, target, ctx.entityLocation?.(target));
        recordMechanism(ctx, mechanism);
        return emitted();
      }
      return 0;
    }
    case 'menu-select':
      if (!ctx.window || ctx.menuSent) return 0;
      if (packets.clickWindow(ctx.client, ctx.window, Number.isInteger(ctx.menuSlot) ? ctx.menuSlot : 0)) {
        ctx.menuSent = true;
        recordMechanism(ctx, 'menu-select');
        return emitted();
      }
      return 0;
    default:
      return 0;
  }
}

function runProfileTick(profile, ctx) {
  const phase = ctx.phase || 'WAITING';
  const step = ctx.step;
  const point = ctx.position;
  if (!point || phase === 'END') return 0;
  if (phase === 'VOTING') {
    if (phaseAllows(profile, phase, 'vote-window') && ctx.window && !ctx.voteSent
      && packets.clickWindow(ctx.client, ctx.window, Number.isInteger(ctx.voteSlot) ? ctx.voteSlot : 0)) {
      ctx.voteSent = true;
      recordMechanism(ctx, 'vote-click');
      return 1;
    }
    if (phaseAllows(profile, phase, 'look') && step % 10 === 0)
      packets.look(ctx.client, point.yaw + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 3), point.pitch);
    return phaseAllows(profile, phase, 'look') && step % 10 === 0 ? 1 : 0;
  }
  if (phase === 'WAITING' || phase === 'PREPARATION' || phase === 'COUNTDOWN') {
    if (phase === 'PREPARATION' && phaseAllows(profile, phase, 'menu-select')) {
      const selected = emitAction('menu-select', profile, ctx);
      if (selected) return selected;
    }
    if (phase === 'PREPARATION' && phaseAllows(profile, phase, 'block-interact')) {
      const interacted = emitAction('block-interact', profile, ctx);
      if (interacted) return interacted;
    }
    if (phaseAllows(profile, phase, 'look') && step % 20 === 0) {
      packets.look(ctx.client, point.yaw + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 2), point.pitch);
      return 1;
    }
    return 0;
  }
  // PROGRESS: defer to the game-specific strategy.  A profile without one keeps
  // the legacy data-driven loop so external scripts remain compatible.
  if (profile.kind === 'observe') return 0;
  const behavior = GAME_BEHAVIORS[profile.game];
  if (behavior) return behavior(ctx, profile);
  let count = 0;
  const extent = profile.kind === 'bingo-walk' ? 8 : 40;
  if (profile.kind === 'walk' || profile.kind === 'bingo-walk') {
    const phaseStep = step % (extent * 2);
    const stride = profile.stride || 0.05;
    point.x = ctx.origin.x + (phaseStep < extent ? phaseStep : extent * 2 - phaseStep) * stride;
    packets.position(ctx.client, point, profile.grounded === true);
    ctx.record('actionTypes', profile.kind === 'bingo-walk' ? 'move-ground' : 'move');
    recordMechanism(ctx, profile.mechanism);
    count += 1;
  } else if (profile.kind === 'look' && !profile.actions?.includes('look') && step % 4 === 0) {
    point.yaw += (ctx.index % 2 === 0 ? 1 : -1) * (step % 8) * (profile.yawStep || 3);
    packets.look(ctx.client, point.yaw, point.pitch);
    ctx.record('actionTypes', 'look');
    count += 1;
  }
  const actions = profile.actions || [];
  for (const action of actions) {
    const configured = typeof action === 'object' ? action : { type: action };
    if (configured.type === 'move' || configured.type === 'move-ground'
      || !phaseAllows(profile, phase, configured.type)) continue;
    const effective = configured.type === 'jump' && profile.jumpEvery > 0
      ? { ...configured, every: profile.jumpEvery }
      : configured;
    count += emitAction(effective, profile, ctx);
  }
  if (!actions.length && profile.interaction) {
    const legacy = profile.interaction === 'combat' ? 'attack'
      : profile.interaction === 'entity' ? 'entity-interact'
        : profile.interaction === 'build' ? 'block-place' : profile.interaction;
    count += emitAction(legacy, profile, ctx);
  }
  return count;
}

module.exports = { GAME_PROFILES, announcedGame, actionProfile, supportedGameProfiles, runProfileTick };
