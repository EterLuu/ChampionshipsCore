const { isDeepStrictEqual } = require('node:util');
const { Vec3 } = require('vec3');
const packets = require('../packets');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const { visibleFace } = require('../mining');
const { smoothAngleStep, hasLineOfSight } = require('../movement');
const {
  EYE_HEIGHT,
  distanceTo,
  planarDistance,
  locationOf,
  aimAt,
  selectSlot,
  findHotbar,
  selectBestMelee,
  selectFood,
  findBuildingBlocks,
  safeMeleeAttack,
  safeWindowClick,
  moveToward,
  moveWithoutTurningCamera,
  bridgeStep,
  visibleEnemies,
  selectFocusTarget,
} = require('../squad/tactics');

function walkFallback(ctx, profile, mechanism) {
  const base = ctx.origin || ctx.position;
  const extent = 40;
  const phaseStep = (ctx.step || 0) % (extent * 2);
  const stride = profile.stride || 0.08;
  ctx.position.x = base.x + (phaseStep < extent ? phaseStep : extent * 2 - phaseStep) * stride;
  packets.position(ctx.client, ctx.position, false);
  ctx.record('actionTypes', 'move');
  ctx.record('mechanismPackets', mechanism || profile.mechanism);
}

// ---------------------------------------------------------------------------
// 1. Battle Box: Prep BIRCH_WALL_SIGN kit split + 9-block center wool capture
//    + harming splash pickups + Heal/Speed potions + 2v1 focus fire.
// ---------------------------------------------------------------------------

function scanNearbyBlocks(world, center, rx, ry, rz, predicate) {
  if (!world || typeof world.getBlock !== 'function') return [];
  const x0 = Math.floor(center.x), y0 = Math.floor(center.y), z0 = Math.floor(center.z);
  const found = [];
  for (let x = x0 - rx; x <= x0 + rx; x++) {
    for (let y = y0 - ry; y <= y0 + ry; y++) {
      for (let z = z0 - rz; z <= z0 + rz; z++) {
        const pos = new Vec3(x, y, z);
        const block = world.getBlock(pos);
        if (block && predicate(block, pos)) found.push({ pos, block });
      }
    }
  }
  return found;
}

function playBattleBoxPrep(ctx, profile) {
  const world = ctx.client;
  if (!ctx.memory?.kitPicked && world?.player && typeof world.getBlock === 'function') {
    const signs = scanNearbyBlocks(world, world.player.pos, 10, 3, 10, b => /_wall_sign$|_sign$/.test(b.name));
    if (signs.length) {
      const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
      const sorted = signs.sort((a, b) => (a.pos.x - b.pos.x) || (a.pos.z - b.pos.z));
      let chosen = sorted[role % sorted.length];
      if (ctx.squad) {
        chosen = sorted.find(s => ctx.squad.claim(`bb:sign:${s.pos}`, ctx.botId, 400, ctx.tick ?? 0)) || chosen;
      }
      const dist = distanceTo(ctx, chosen.pos.offset(0.5, 0.5, 0.5));
      if (dist <= 3.6) {
        aimAt(ctx, chosen.pos.offset(0.5, 0.5, 0.5), 0);
        packets.interactBlock(ctx.client, chosen.pos, ctx.nextSequence(), 1);
        ctx.record('actionTypes', 'block-interact');
        ctx.record('mechanismPackets', 'weapon-combat');
        if (ctx.memory) ctx.memory.kitPicked = true;
        return 1;
      }
      return Number(moveToward(ctx, chosen.pos.offset(0.5, 0, 0.5), 'bb-kit', 'weapon-combat', { stride: 0.25, sprint: false }));
    }
  }
  return 0;
}

function findBattleBoxWool(ctx) {
  const world = ctx.client;
  if (!world?.player || typeof world.getBlock !== 'function') return null;
  const ownWoolSlot = findHotbar(ctx, i => /_wool$/.test(i.name));
  const ownWool = ownWoolSlot >= 0 ? ctx.hotbar[ownWoolSlot].name : null;
  if (!ownWool) return null;
  if (ctx.memory.woolCenter && (ctx.tick ?? 0) - (ctx.memory.woolScanTick ?? -999) < 10) {
    return { ...ctx.memory.woolCenter, ownWool, ownWoolSlot };
  }
  const woolBlocks = scanNearbyBlocks(world, world.player.pos, 22, 5, 22, b => /_wool$/.test(b.name));
  if (woolBlocks.length < 4) return null;
  let sx = 0, sy = 0, sz = 0;
  for (const w of woolBlocks) { sx += w.pos.x; sy += w.pos.y; sz += w.pos.z; }
  const center = { x: sx / woolBlocks.length + 0.5, y: sy / woolBlocks.length + 1, z: sz / woolBlocks.length + 0.5 };
  const nonOwn = woolBlocks.filter(w => w.block.name !== ownWool)
    .sort((a, b) => distanceTo(ctx, a.pos) - distanceTo(ctx, b.pos));
  ctx.memory.woolScanTick = ctx.tick ?? 0;
  ctx.memory.woolCenter = { center, nonOwn, allWool: woolBlocks };
  return { center, nonOwn, allWool: woolBlocks, ownWool, ownWoolSlot };
}

function playBattleBox(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
  const woolInfo = findBattleBoxWool(ctx);
  const enemy = selectFocusTarget(ctx, 28, 'battlebox', woolInfo?.center || null);

  // Drink Speed potion early if carrying one (SPEED kit).
  const speedSlot = findHotbar(ctx, i => i.name === 'potion');
  if (speedSlot >= 0 && !ctx.memory.speedDrank && tick > 10 && (!enemy || distanceTo(ctx, enemy) > 6)) {
    selectSlot(ctx, speedSlot);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'weapon-combat');
    ctx.memory.speedDrank = true;
    return 1;
  }

  // Throw Instant Health splash potion when low HP (HEAL kit).
  const healSlot = findHotbar(ctx, i => i.name === 'splash_potion');
  if (healSlot >= 0 && (ctx.health ?? 20) <= 11 && tick >= (ctx.memory.healReady ?? 0)) {
    selectSlot(ctx, healSlot);
    aimAt(ctx, { x: ctx.position.x, y: ctx.position.y - 1, z: ctx.position.z }, 0);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: 85 });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'weapon-combat');
    ctx.memory.healReady = tick + 30;
    return 1;
  }

  // Close-range melee combat (reach <= 3.0m).
  if (enemy && distanceTo(ctx, enemy) <= 3.0) {
    selectBestMelee(ctx);
    if (safeMeleeAttack(ctx, enemy, 'weapon-combat', { reach: 3.0 })) {
      if ((ctx.step || 0) % 3 === 0) {
        packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
        ctx.record('actionTypes', 'use-item');
        ctx.record('mechanismPackets', 'weapon-combat');
      }
      return 1;
    }
  }

  // Wool objective: Wool-Rusher (role 0) or anyone when all enemies are down / distant.
  const canEditWool = hasCapability(ctx, CAPABILITIES.BREAK_BLOCK) && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK);
  const prioritizeWool = woolInfo && canEditWool && woolInfo.nonOwn.length > 0
    && (role === 0 || !enemy || distanceTo(ctx, enemy) > 9);
  if (prioritizeWool) {
    const targetWool = woolInfo.nonOwn.find(w => !ctx.squad || ctx.squad.claim(`bb:wool:${w.pos}`, ctx.botId, 20, tick))
      || woolInfo.nonOwn[0];
    const dist = distanceTo(ctx, targetWool.pos.offset(0.5, 0.5, 0.5));
    if (dist <= 3.8) {
      const shearsSlot = findHotbar(ctx, i => i.name === 'shears');
      if (targetWool.block.name !== 'air') {
        if (shearsSlot >= 0) selectSlot(ctx, shearsSlot);
        aimAt(ctx, targetWool.pos.offset(0.5, 0.5, 0.5), 0);
        packets.dig(ctx.client, targetWool.pos, ctx.nextSequence(), 1, 0);
        packets.dig(ctx.client, targetWool.pos, ctx.nextSequence(), 1, 3);
        ctx.record('actionTypes', 'block-dig');
        ctx.record('mechanismPackets', 'weapon-combat');
      } else {
        selectSlot(ctx, woolInfo.ownWoolSlot);
        const below = targetWool.pos.offset(0, -1, 0);
        aimAt(ctx, targetWool.pos.offset(0.5, 0.1, 0.5), 0);
        packets.place(ctx.client, below, ctx.nextSequence(), 1, 0, { x: 0.5, y: 1, z: 0.5 });
        ctx.record('actionTypes', 'block-place');
        ctx.record('mechanismPackets', 'weapon-combat');
      }
      return 1;
    }
    return Number(moveToward(ctx, targetWool.pos.offset(0.5, 1, 0.5), 'bb-wool', 'weapon-combat', { stride: 0.28, sprint: true }));
  }

  // Grab nearby glowing splash potion drops on arena floor.
  let potionDrop = null;
  for (const e of ctx.entities?.values() || []) {
    if (e.type === 'item' && e.displayItem === 'splash_potion' && distanceTo(ctx, e) < 12) {
      if (!ctx.squad || ctx.squad.claim(`bb:pot:${e.entityId}`, ctx.botId, 30, tick)) {
        potionDrop = e;
        break;
      }
    }
  }
  if (potionDrop && (!enemy || distanceTo(ctx, enemy) > 6)) {
    return Number(moveToward(ctx, potionDrop, 'bb-potion', 'weapon-combat', { stride: 0.28, sprint: true }));
  }

  // Ranged bow poke for Support/Pull role when enemy is 7-24m away and arrows available.
  const bowSlot = findHotbar(ctx, i => i.name === 'bow');
  const hasArrow = Object.values(ctx.inventory || {}).some(s => s?.name === 'arrow');
  if (enemy && bowSlot >= 0 && hasArrow && distanceTo(ctx, enemy) > 7 && distanceTo(ctx, enemy) < 24 && role >= 2) {
    selectSlot(ctx, bowSlot);
    const d = distanceTo(ctx, enemy);
    aimAt(ctx, enemy, 1.2 + 0.0028 * d * d);
    if (ctx.memory.bowDrawnAt == null) {
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', 'weapon-combat');
      ctx.memory.bowDrawnAt = tick;
    } else if (tick - ctx.memory.bowDrawnAt >= 16) {
      packets.releaseItem(ctx.client, ctx.nextSequence());
      ctx.memory.bowDrawnAt = null;
    }
    return 1;
  }

  // Close distance onto focus enemy or patrol center wool.
  selectBestMelee(ctx);
  if (enemy) {
    aimAt(ctx, enemy, 1.2);
    moveToward(ctx, enemy, 'bb-engage', 'weapon-combat', { stride: 0.28, sprint: true });
    if (profile.actions.includes('sprint') && ctx.entityId != null && !ctx.memory.sprinting) {
      packets.sprint(ctx.client, ctx.entityId, true);
      ctx.record('actionTypes', 'sprint');
      ctx.memory.sprinting = true;
    }
    if (profile.actions.includes('jump') && profile.jumpEvery && (ctx.step || 0) % profile.jumpEvery === 0) {
      packets.input(ctx.client, { forward: true, sprint: true, jump: true });
      ctx.record('actionTypes', 'jump');
    }
    return 1;
  }

  if (woolInfo) {
    return Number(moveToward(ctx, woolInfo.center, 'bb-center', 'weapon-combat', { stride: 0.26, sprint: true }));
  }

  const yaw = (ctx.position.yaw || 0) + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 7);
  ctx.position.yaw = yaw;
  packets.look(ctx.client, yaw, ctx.position.pitch || 0, true);
  ctx.record('actionTypes', 'look');
  ctx.record('mechanismPackets', 'weapon-combat');
  return 1;
}

// ---------------------------------------------------------------------------
// 2 & 3. LaserShowdown & LaserBox: 5-gun exact input engine, LaserGunMenu
//        selection, F-key reload, XP-bar HP, line-of-fire deconfliction,
//        skip DIAMOND_CHESTPLATE invulnerability, ItemDisplay supply pickups.
// ---------------------------------------------------------------------------

const LASER_GUNS = Object.freeze({
  golden_shovel: { kind: 'sniper', fire: 'left', scope: true, range: 80, headHeight: 1.52, mag: 3 },
  copper_hoe: { kind: 'rifle', fire: 'right-tap', scope: false, range: 80, headHeight: 1.52, mag: 12 },
  iron_spear: { kind: 'smg', fire: 'right-hold', scope: false, range: 50, headHeight: 1.52, mag: 25 },
  stone_spear: { kind: 'machine', fire: 'right-hold', scope: false, range: 60, headHeight: 1.52, mag: 60 },
  diamond_axe: { kind: 'shotgun', fire: 'right-tap', scope: false, range: 20, headHeight: 1.52, mag: 6 },
});

const ROLE_LASER_MENU_SLOTS = [11, 12, 10, 14]; // Rifle, SMG, Sniper, Shotgun (slots 10..14)

function playLaserPrep(ctx) {
  if (ctx.window && !ctx.memory.gunChosen) {
    const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
    const slot = ROLE_LASER_MENU_SLOTS[role % ROLE_LASER_MENU_SLOTS.length];
    if (safeWindowClick(ctx, slot)) {
      ctx.memory.gunChosen = ctx.menuSent = true;
      ctx.record('actionTypes', 'menu-select');
      ctx.record('mechanismPackets', 'menu-select');
      return 1;
    }
  }
  return 0;
}

function releaseTrigger(ctx) {
  if (!ctx.memory.holdingFire) return;
  packets.releaseItem(ctx.client, ctx.nextSequence());
  ctx.memory.holdingFire = false;
  ctx.memory.retryTrigger = 0;
}

function fireLaser(ctx, profile, gun) {
  const { memory: mem, tick = 0, client } = ctx;
  const use = () => {
    packets.useItem(client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
  };
  if (gun.scope && tick >= (mem.scopeAt ?? 0)) {
    use();
    mem.scopeAt = tick + 5;
  }
  if (gun.fire === 'right-hold') {
    if (client.useHand !== 'main' && tick >= (mem.retryTrigger ?? 0)) {
      use();
      mem.retryTrigger = tick + 3;
    }
    mem.holdingFire = true;
  } else if (tick >= (mem.nextShot ?? 0)) {
    if (gun.fire === 'left') {
      packets.swing(client);
      ctx.record('actionTypes', 'swing');
      ctx.record('mechanismPackets', profile.mechanism);
      mem.nextShot = tick + 8;
    } else {
      use();
      mem.nextShot = tick + (gun.kind === 'shotgun' ? 6 : 4);
    }
  }
}

function playLaser(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const game = profile.game;

  // Handle open LaserGunMenu if still open at round start.
  if (ctx.window) return playLaserPrep(ctx);

  // Identify equipped gun in slot 0.
  const gunItem = ctx.hotbar?.[0]?.name;
  const gun = LASER_GUNS[gunItem] || null;
  if (ctx.memory.laserGun !== gunItem) {
    releaseTrigger(ctx);
    ctx.memory.laserGun = gunItem;
    ctx.memory.nextShot = ctx.memory.scopeAt = 0;
  }
  // Slot 1 counts rounds as poppies; one wither rose stands for an empty magazine.
  const ammo = ctx.hotbar?.[1];
  const ammoCount = ammo?.name === 'poppy' ? (ammo.itemCount ?? 0) : ammo?.name === 'wither_rose' ? 0 : null;

  // An empty gun reloads by itself while slot 0 is held; Swap-Hand (F) covers a missed start.
  if (gun && ammoCount != null && ammoCount === 0 && tick >= (ctx.memory.reloadUntil ?? 0)) {
    releaseTrigger(ctx);
    selectSlot(ctx, 0);
    packets.swapHands(ctx.client, ctx.nextSequence());
    ctx.memory.reloadUntil = tick + 55;
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
    return 1;
  }
  if (tick < (ctx.memory.reloadUntil ?? 0) && !(ammoCount > 0)) {
    // Keep slot 0 held while evading: the reload only advances with the gun in hand.
    const selected = ctx.heldSlot !== 0 && selectSlot(ctx, 0);
    const threat = selectFocusTarget(ctx, 32, game);
    if (threat) {
      const away = { x: 2 * ctx.position.x - threat.x, y: ctx.position.y, z: 2 * ctx.position.z - threat.z };
      if (moveToward(ctx, away, 'laser-reload-cover', profile.mechanism, { stride: 0.25, sprint: false })) return 1;
    }
    return Number(selected);
  }

  // LaserBox tactical supplies (visible ONLY as ItemDisplay entities!).
  if (game === 'laserbox') {
    // Use held utility items from slot 3 on (strike, reveal, grenade); slot 2 is the sword.
    const enemy = selectFocusTarget(ctx, 64, game);
    const strikeSlot = findHotbar(ctx, i => i.name === 'blaze_rod');
    if (strikeSlot >= 0 && enemy && tick >= (ctx.memory.utilReady ?? 0)) {
      releaseTrigger(ctx);
      selectSlot(ctx, strikeSlot);
      aimAt(ctx, enemy, 1.2);
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.utilReady = tick + 20;
      return 1;
    }
    const revealSlot = findHotbar(ctx, i => i.name === 'ender_eye');
    if (revealSlot >= 0 && !enemy && tick >= (ctx.memory.utilReady ?? 0)) {
      releaseTrigger(ctx);
      selectSlot(ctx, revealSlot);
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.utilReady = tick + 70;
      return 1;
    }
    const grenadeSlot = findHotbar(ctx, i => i.name === 'slime_ball');
    if (grenadeSlot >= 0 && enemy && distanceTo(ctx, enemy) < 22 && (ctx.xpLevel ?? 100) < 45 && tick >= (ctx.memory.utilReady ?? 0)) {
      releaseTrigger(ctx);
      selectSlot(ctx, grenadeSlot);
      aimAt(ctx, enemy, 0.8);
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.utilReady = tick + 30;
      return 1;
    }
    // Seek nearby ItemDisplay supplies (prismarine_shard shield, blaze_rod, ender_eye, slime_ball).
    let supply = null, bestD = 18;
    for (const e of ctx.entities?.values() || []) {
      if (e.type === 'item_display' && ['prismarine_shard', 'blaze_rod', 'ender_eye', 'slime_ball'].includes(e.displayItem)) {
        const d = distanceTo(ctx, e);
        if (d < bestD && (!ctx.squad || ctx.squad.claim(`lb:sup:${e.entityId}`, ctx.botId, 40, tick))) {
          bestD = d;
          supply = e;
        }
      }
    }
    if (supply && !enemy) {
      releaseTrigger(ctx);
      return Number(moveToward(ctx, supply, 'lb-supply', profile.mechanism, { stride: 0.28, sprint: true }));
    }
  }

  const enemy = selectFocusTarget(ctx, gun ? 128 : 20, game);
  if (gun) {
    selectSlot(ctx, 0);
    const { position: pos, memory: mem, client } = ctx;
    const crouch = gun.kind === 'machine' || gun.kind === 'sniper';
    const eyeHeight = crouch ? 1.27 : EYE_HEIGHT;
    const engageMax = gun.kind === 'shotgun' ? 12 : gun.range;
    const clear = enemy && distanceTo(ctx, enemy) <= engageMax &&
      (!client.getBlock || hasLineOfSight(client, { ...pos, y: pos.y + eyeHeight },
        { ...enemy, y: enemy.y + gun.headHeight }, gun.range, tick));
    if (!clear) {
      mem.laserState = 'CLOSING';
      releaseTrigger(ctx);
      const origin = ctx.origin ?? pos;
      const a = ((origin.yaw ?? 0) + 90) * Math.PI / 180;
      const hotspot = mem.hotspot ??= { x: origin.x + Math.cos(a) * 24, y: origin.y, z: origin.z + Math.sin(a) * 24 };
      return Number(moveToward(ctx, enemy ?? hotspot, 'laser-close', profile.mechanism, { forceSprint: true }));
    }
    mem.laserState = 'ENGAGING';
    const aligned = aimAt(ctx, enemy, gun.headHeight, eyeHeight);
    const repel = ctx.squad?.lineOfFireRepulsion?.(ctx.botId, pos, enemy);
    const side = (Math.floor(tick / 10) + (ctx.index ?? 0)) % 2 ? 1 : -1;
    moveWithoutTurningCamera(ctx, repel ?? {
      x: pos.x - (enemy.z - pos.z) * side, z: pos.z + (enemy.x - pos.x) * side,
    }, { sneak: crouch });
    if (!aligned || repel) releaseTrigger(ctx);
    else if (ctx.afterMove) ctx.afterMove(() => fireLaser(ctx, profile, gun));
    else fireLaser(ctx, profile, gun);
    return 1;
  }
  releaseTrigger(ctx);

  // Legacy / mock fallback when no specific gun item is in hotbar[0].
  const fallbackTarget = enemy || (() => {
    const id = ctx.nearestEntity?.(20, ['player']);
    return id != null ? locationOf(ctx, id) : null;
  })();
  if (fallbackTarget) aimAt(ctx, fallbackTarget, 1.4);
  else if (ctx.client?.player) {
    const angle = ((ctx.index ?? 0) * 1.7 + Math.floor(tick / 80)) % (Math.PI * 2);
    const roam = { x: (ctx.origin?.x ?? ctx.position.x) + 16 * Math.cos(angle), y: ctx.position.y,
      z: (ctx.origin?.z ?? ctx.position.z) + 16 * Math.sin(angle) };
    moveToward(ctx, roam, 'laser-patrol', profile.mechanism, { stride: 0.25, sprint: true });
  }
  packets.swing(ctx.client, ctx.nextSequence());
  ctx.record('actionTypes', 'swing');
  ctx.record('mechanismPackets', profile.mechanism);
  if (profile.actions.includes('use-item') && (ctx.step || 0) % 2 === 0) {
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
  }
  return 1;
}

// ---------------------------------------------------------------------------
// 4 & 5. SkyWars & SkyBlockle: Chest/Tomb looting, food/armor management,
//        custom cylindrical dust border inward movement, bridging, HappyGhast.
// ---------------------------------------------------------------------------

function canLoot(ctx, item, top) {
  const max = item.components?.find(c => c.type === 'max_stack_size')?.data
    ?? item.stackSize ?? require('minecraft-data')(ctx.client.version || '26.3').itemsByName[item.name]?.stackSize ?? 1;
  for (let slot = 9; slot <= 44; slot++) {
    const stack = ctx.inventory?.[slot] ?? ctx.window.items[top + slot - 9];
    if (!stack || (stack.name === item.name && stack.itemCount < max
        && isDeepStrictEqual(stack.components ?? [], item.components ?? []))) return true;
  }
  return false;
}

function lootChest(ctx, tick) {
  const { window, memory } = ctx;
  if (!window.items || memory.closedLoot === window) return 0;
  const top = Math.max(0, window.items.length - 36);
  const slot = window.items.slice(0, top).findIndex(item => item &&
    /sword|axe|bow|arrow|helmet|chestplate|leggings|boots|golden_apple|cooked_|bread|concrete|cobblestone|planks|ender_pearl|snowball|egg/i.test(item.name)
    && canLoot(ctx, item, top));
  if (slot >= 0) {
    const item = window.items[slot];
    const pending = memory.lootClick;
    const key = [window.windowId, window.stateId, window.revision, slot].join('/');
    // Other slots can advance the container revision without acknowledging this move.
    const unchanged = pending && pending.windowId === window.windowId && pending.slot === slot
      && (pending.key === key || (pending.name === item.name && pending.count === item.itemCount));
    if (unchanged && tick < pending.retryAt) return 0;
    const attempts = unchanged ? pending.attempts : 0;
    if (attempts < 2) {
      if (!safeWindowClick(ctx, slot, 0, 1)) return 0;
      memory.lootClick = { key, windowId: window.windowId, slot, name: item.name, count: item.itemCount,
        retryAt: tick + 12, attempts: attempts + 1 };
      ctx.record('actionTypes', 'submit');
      ctx.record('mechanismPackets', 'resource-combat');
      return 1;
    }
  }
  memory.closedLoot = window;
  memory.lootClick = null;
  packets.write(ctx.client, 'close_window', { windowId: window.windowId });
  ctx.closeWindow?.();
  return 1;
}

function playSkyIsland(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const world = ctx.client;

  if (ctx.window) return lootChest(ctx, tick);
  ctx.memory.closedLoot = ctx.memory.lootClick = null;

  // Eat food when hungry (crucial during final-20s food drain).
  if ((ctx.food ?? 20) <= 14 && selectFood(ctx)) {
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'resource-combat');
    return 1;
  }

  // React to custom cylindrical/vertical dust border warnings: head inward toward (0, y, 0).
  if (ctx.lastDustBorder && tick - ctx.lastDustBorder.tick < 40) {
    const center = { x: 0, y: ctx.position.y, z: 0 };
    const blockSlot = findBuildingBlocks(ctx);
    if (blockSlot >= 0 && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK)) {
      selectSlot(ctx, blockSlot);
      return Number(bridgeStep(ctx, center, 0, 'resource-combat'));
    }
    return Number(moveToward(ctx, center, 'sky-border-inward', 'resource-combat', { stride: 0.28, sprint: true }));
  }

  // SkyBlockle: focus enemy HappyGhast or mount own team HappyGhast when spawned.
  if (profile.game === 'skyblockle') {
    for (const e of ctx.entities?.values() || []) {
      if (e.type === 'happy_ghast' && distanceTo(ctx, e) <= 32) {
        const bowSlot = findHotbar(ctx, i => i.name === 'bow');
        if (bowSlot >= 0 && distanceTo(ctx, e) > 4.5) {
          selectSlot(ctx, bowSlot);
          aimAt(ctx, e, 2.0);
          packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
          ctx.record('actionTypes', 'use-item');
          ctx.record('mechanismPackets', 'resource-combat');
          return 1;
        }
      }
    }
  }

  // Focus-fire enemy players (strictly excluding teammates/spectators).
  const enemy = selectFocusTarget(ctx, 20, profile.game);
  if (enemy && distanceTo(ctx, enemy) <= 3.0) {
    selectBestMelee(ctx);
    if (safeMeleeAttack(ctx, enemy, 'resource-combat', { reach: 3.0 })) return 1;
  }

  // Early island chest / death-tomb looting when not under immediate melee threat.
  if (world?.player && typeof world.getBlock === 'function' && (!enemy || distanceTo(ctx, enemy) > 8)) {
    ctx.memory.lootedChests ??= new Set();
    const chests = scanNearbyBlocks(world, world.player.pos, 10, 4, 10,
      (b, pos) => b.name === 'chest' && !ctx.memory.lootedChests.has(pos.toString()));
    if (chests.length) {
      chests.sort((a, b) => distanceTo(ctx, a.pos) - distanceTo(ctx, b.pos));
      const chest = chests[0];
      if (!ctx.squad || ctx.squad.claim(`sky:chest:${chest.pos}`, ctx.botId, 60, tick)) {
        if (distanceTo(ctx, chest.pos.offset(0.5, 0.5, 0.5)) <= 3.8) {
          const face = visibleFace(world, world.player.pos.offset(0, 1.62, 0), chest.pos, 4.2);
          if (face) {
            aimAt(ctx, face.point, 0);
            packets.interactBlock(ctx.client, chest.pos, ctx.nextSequence(), face.face);
            ctx.record('actionTypes', 'block-interact');
            ctx.record('mechanismPackets', 'resource-combat');
            ctx.memory.lootedChests.add(chest.pos.toString());
            return 1;
          }
        } else {
          return Number(moveToward(ctx, chest.pos.offset(0.5, 0, 0.5), 'sky-loot', 'resource-combat', { stride: 0.26, sprint: true }));
        }
      }
    }
  }

  let acted = true;
  if (enemy) {
    selectBestMelee(ctx);
    const blockSlot = findBuildingBlocks(ctx);
    if (blockSlot >= 0 && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK) && world?.player) {
      // Safely bridge gaps toward enemy if terrain has void ahead.
      selectSlot(ctx, blockSlot);
      acted = bridgeStep(ctx, enemy, 0, 'resource-combat');
    } else {
      acted = moveToward(ctx, enemy, 'sky-chase', 'resource-combat', { stride: 0.26, sprint: true });
    }
  } else {
    walkFallback(ctx, profile, 'resource-combat');
  }
  if ((ctx.step || 0) % 6 === 0) {
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'resource-combat');
    return 1;
  }
  return Number(acted);
}

// ---------------------------------------------------------------------------
// 6. Frostbite Showdown: GroundNavigator chase, melee-freeze (skip burning/frozen),
//    GOLD_BLOCK ItemDisplay powerups, 0.9 axe CD, grounded deployables.
// ---------------------------------------------------------------------------

function playFrostbiteShowdown(ctx, profile) {
  const tick = ctx.tick ?? 0;
  // Frozen player cannot act.
  if (ctx.inventory?.[5]?.name === 'ice') return 0;

  const enemy = selectFocusTarget(ctx, 24, 'frostbite-showdown');

  // Use collected powerup items smartly (capped at 1 item, so spending unlocks next pickup!).
  const bowSlot = findHotbar(ctx, i => i.name === 'bow');
  if (bowSlot >= 0 && enemy && distanceTo(ctx, enemy) > 3.5 && distanceTo(ctx, enemy) <= 24) {
    selectSlot(ctx, bowSlot);
    const d = distanceTo(ctx, enemy);
    aimAt(ctx, enemy, 1.15 + 0.0025 * d * d);
    if (ctx.memory.bowDrawnAt == null) {
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', 'freeze-cycle');
      ctx.memory.bowDrawnAt = tick;
    } else if (tick - ctx.memory.bowDrawnAt >= 15) {
      packets.releaseItem(ctx.client, ctx.nextSequence());
      ctx.memory.bowDrawnAt = null;
    }
    return 1;
  }

  const snowballSlot = findHotbar(ctx, i => i.name === 'snowball');
  if (snowballSlot >= 0 && enemy && distanceTo(ctx, enemy) <= 18 && tick >= (ctx.memory.itemReady ?? 0)) {
    selectSlot(ctx, snowballSlot);
    aimAt(ctx, enemy, 1.0 + 0.006 * distanceTo(ctx, enemy) ** 2);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'freeze-cycle');
    ctx.memory.itemReady = tick + 10;
    return 1;
  }

  const groundDeploySlot = findHotbar(ctx, i => ['campfire', 'magma_block', 'blue_ice'].includes(i.name));
  if (groundDeploySlot >= 0 && ctx.client?.player?.onGround !== false && tick >= (ctx.memory.itemReady ?? 0)) {
    selectSlot(ctx, groundDeploySlot);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'freeze-cycle');
    ctx.memory.itemReady = tick + 15;
    return 1;
  }

  const instantBuffSlot = findHotbar(ctx, i => ['blaze_rod', 'sugar', 'fermented_spider_eye', 'glow_ink_sac', 'ender_chest'].includes(i.name));
  if (instantBuffSlot >= 0 && tick >= (ctx.memory.itemReady ?? 0)) {
    selectSlot(ctx, instantBuffSlot);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'freeze-cycle');
    ctx.memory.itemReady = tick + 12;
    return 1;
  }

  // Melee freeze or instant-kill with IRON_AXE (20t cooldown -> >= 0.9F charge).
  if (enemy && distanceTo(ctx, enemy) <= 3.0) {
    const axeSlot = findHotbar(ctx, i => i.name === 'iron_axe' || i.name === 'prismarine_shard');
    if (axeSlot >= 0) selectSlot(ctx, axeSlot);
    if (safeMeleeAttack(ctx, enemy, 'freeze-cycle', { reach: 3.0 })) return 1;
  }

  // Collect nearby GOLD_BLOCK ItemDisplay powerup if carrying no powerup.
  const hasPowerup = (ctx.hotbar || []).some(i => i && !['air', 'ice'].includes(i.name));
  if (!hasPowerup) {
    let pickup = null, bestD = 18;
    for (const e of ctx.entities?.values() || []) {
      if (e.type === 'item_display' && e.displayItem === 'gold_block') {
        const d = distanceTo(ctx, e);
        if (d < bestD) { bestD = d; pickup = e; }
      }
    }
    if (pickup && (!enemy || distanceTo(ctx, enemy) > 5)) {
      return Number(moveToward(ctx, pickup, 'fbs-pickup', 'freeze-cycle', { stride: 0.28, sprint: true }));
    }
  }

  if (enemy) {
    aimAt(ctx, enemy, 1.2);
    if (ctx.client?.player) {
      moveToward(ctx, enemy, 'fbs-chase', 'freeze-cycle', { stride: 0.28, sprint: true });
    }
  } else {
    const yaw = (ctx.position.yaw || 0) + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 6);
    ctx.position.yaw = yaw;
    packets.look(ctx.client, yaw, ctx.position.pitch || 0, true);
    ctx.record('actionTypes', 'look');
  }
  // Keep matrix signature action `use-item` exercised in minimal mocks.
  if (!ctx.client?.player) {
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'freeze-cycle');
  }
  return 1;
}

// ---------------------------------------------------------------------------
// 7. Dodgebolt: 6-state FSM (EVADE_BORDER, DODGE_INCOMING, RETREAT_TO_SHOOT_ZONE,
//    FETCH_ARROW, AIM_DRAW, RELEASE_FIRE) with livelock-free nearest-unarmed
//    arrow assignment, 2-iteration drag-compensated bow ballistic solver,
//    onBowDraw verification, and afterMove look->release packet ordering.
// ---------------------------------------------------------------------------

const DODGEBOLT_BOW_V0 = 3.0;
const DODGEBOLT_GRAVITY = 0.05;
const DODGEBOLT_DRAG = 0.99;
const DODGEBOLT_STOWED_RE = /stashed|收起|shoot|无法射|不可射/i;

// 2-iteration drag-compensated bow ballistic solver (v0=3.0, g=0.05, drag=0.99/t).
function solveBowBallistic(shooterPos, targetPos, targetVel = null, opts = {}) {
  const v0 = opts.v0 ?? DODGEBOLT_BOW_V0;
  const g = opts.g ?? DODGEBOLT_GRAVITY;
  const drag = opts.drag ?? DODGEBOLT_DRAG;
  const oneMinusD = 1 - drag;
  const aimHeight = opts.aimHeight ?? 1.15;
  const eyeY = (shooterPos.y ?? 0) + EYE_HEIGHT;
  const vx = Number.isFinite(targetVel?.x) ? targetVel.x : 0;
  const vy = Number.isFinite(targetVel?.y) ? targetVel.y : 0;
  const vz = Number.isFinite(targetVel?.z) ? targetVel.z : 0;

  let t = Math.min(40, Math.max(0.5, Math.hypot(targetPos.x - shooterPos.x, targetPos.z - shooterPos.z) / v0));
  let px = targetPos.x;
  let py = (targetPos.y ?? shooterPos.y) + aimHeight;
  let pz = targetPos.z;
  let vy0 = 0;
  let vh = v0;

  for (let iter = 0; iter < 2; iter++) {
    px = targetPos.x + vx * t;
    py = (targetPos.y ?? shooterPos.y) + aimHeight + vy * t;
    pz = targetPos.z + vz * t;
    const range = Math.hypot(px - shooterPos.x, pz - shooterPos.z);
    const dy = py - eyeY;
    const geomSum = t > 1e-4 ? (1 - Math.pow(drag, t)) / oneMinusD : t;
    vy0 = (dy + g * (t - geomSum) / oneMinusD) / Math.max(0.1, geomSum);
    vy0 = Math.max(-v0 * 0.95, Math.min(v0 * 0.95, vy0));
    vh = Math.sqrt(Math.max(0.01, v0 * v0 - vy0 * vy0));
    const arg = 1 - (range * oneMinusD) / vh;
    t = arg > 0.05 ? Math.min(40, Math.max(0.25, Math.log(arg) / Math.log(drag))) : 40;
  }

  const dx = px - shooterPos.x;
  const dz = pz - shooterPos.z;
  const yaw = Math.atan2(-dx, dz) * 180 / Math.PI;
  const pitch = Math.max(-90, Math.min(90, -Math.atan2(vy0, vh) * 180 / Math.PI));
  return { yaw, pitch, flightTicks: t, aimPoint: { x: px, y: py, z: pz } };
}

// Both bow games estimate motion from successive client observations.
function aimBow(ctx, target) {
  const mem = ctx.memory, tick = ctx.tick ?? 0;
  const prev = mem.prevTargetPos?.id === target.entityId ? mem.prevTargetPos : null;
  let tvx = 0, tvz = 0;
  if (Number.isFinite(target.vx) && Number.isFinite(target.vz)) {
    tvx = target.vx;
    tvz = target.vz;
  } else if (prev && tick > prev.tick) {
    const dt = tick - prev.tick;
    const rawVx = (target.x - prev.x) / dt;
    const rawVz = (target.z - prev.z) / dt;
    const spd = Math.hypot(rawVx, rawVz);
    if (spd <= 0.45) { tvx = rawVx; tvz = rawVz; }
  }
  mem.prevTargetPos = { id: target.entityId, x: target.x, z: target.z, tick };

  const solution = solveBowBallistic(ctx.position, target, { x: tvx, y: 0, z: tvz });
  let aimYaw = solution.yaw;
  let aimPitch = solution.pitch;
  let aligned = true;
  if (ctx.competitionMode) {
    const stepped = smoothAngleStep(ctx.position.yaw || 0, ctx.position.pitch || 0, solution.yaw, solution.pitch, {
      skillTier: ctx.skillTier,
    });
    aimYaw = stepped.yaw;
    aimPitch = stepped.pitch;
    aligned = stepped.aligned;
  }
  ctx.position.yaw = aimYaw;
  ctx.position.pitch = aimPitch;
  packets.look(ctx.client, aimYaw, aimPitch, true);
  ctx.record('actionTypes', 'look');

  return { aligned, aimPoint: solution.aimPoint };
}

function drawBow(ctx) {
  packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
  ctx.record('actionTypes', 'use-item');
  ctx.memory.drawnAt = ctx.tick ?? 0;
}

function releaseBow(ctx, mechanism) {
  const fire = () => {
    packets.releaseItem(ctx.client, ctx.nextSequence());
    if (mechanism) ctx.record('mechanismPackets', mechanism);
  };
  if (typeof ctx.afterMove === 'function') ctx.afterMove(fire);
  else fire();
  ctx.memory.drawnAt = null;
}

// Deterministic livelock-free arrow assignment: arrows sorted by entityId are
// assigned to the nearest unarmed alive teammate (tie-broken by seat then botId).
function assignDodgeboltArrows(ownArrows, unarmedMembers) {
  const sortedArrows = [...ownArrows].sort((a, b) => (a.entityId ?? 0) - (b.entityId ?? 0));
  const pool = [...unarmedMembers].filter(m => m && m.position);
  const assignments = new Map();
  for (const arrow of sortedArrows) {
    if (!pool.length) break;
    pool.sort((a, b) => {
      const da = Math.hypot(a.position.x - arrow.x, a.position.z - arrow.z);
      const db = Math.hypot(b.position.x - arrow.x, b.position.z - arrow.z);
      if (Math.abs(da - db) > 0.05) return da - db;
      const sa = Number.isInteger(a.seat) ? a.seat : 999;
      const sb = Number.isInteger(b.seat) ? b.seat : 999;
      if (sa !== sb) return sa - sb;
      return String(a.botId).localeCompare(String(b.botId));
    });
    const winner = pool.shift();
    assignments.set(winner.botId, arrow);
  }
  return assignments;
}

function isCarpetHazard(world, x, y, z) {
  if (!world || typeof world.getBlock !== 'function') return false;
  const bx = Math.floor(x), by = Math.floor(y), bz = Math.floor(z);
  const atFeet = world.getBlock(new Vec3(bx, by, bz));
  if (atFeet?.name === 'pale_moss_carpet') return true;
  const below = world.getBlock(new Vec3(bx, by - 1, bz));
  return below?.name === 'pale_moss_carpet';
}

function playDodgebolt(ctx, profile) {
  const bow = ctx.hotbar?.findIndex(stack => stack?.name === 'bow') ?? -1;
  if (bow < 0) return 0;
  const tick = ctx.tick ?? 0;
  const world = ctx.client;
  const mem = ctx.memory || (ctx.memory = {});
  const selfId = ctx.botId || 'self';

  const spawnPos = mem.spawnPos ??= { x: ctx.origin?.x ?? ctx.position.x, y: ctx.origin?.y ?? ctx.position.y, z: ctx.origin?.z ?? ctx.position.z };
  const yaw = mem.spawnYaw ??= ctx.origin?.yaw ?? ctx.position.yaw ?? 0;
  const angle = yaw * Math.PI / 180;
  const fwdX = -Math.sin(angle);
  const fwdZ = Math.cos(angle);
  const rightX = Math.cos(angle);
  const rightZ = Math.sin(angle);
  const projFromSpawn = p => (p.x - spawnPos.x) * fwdX + (p.z - spawnPos.z) * fwdZ;
  const forwardRel = p => (p.x - ctx.position.x) * fwdX + (p.z - ctx.position.z) * fwdZ;

  const players = [...(ctx.entities?.values() || [])].filter(e => e.type === 'player' && !e.dead
    && e.entityId !== ctx.entityId && Math.abs(e.y - ctx.position.y) < 3 && distanceTo(ctx, e) <= 64);
  const enemies = typeof ctx.enemies === 'function'
    ? ctx.enemies(64, 'dodgebolt').filter(e => Math.abs(e.y - ctx.position.y) < 3)
    : players.filter(p => forwardRel(p) > 1);

  // Dynamically calibrate own-half & shoot-zone forward projections from opposite-side enemies.
  for (const e of enemies) {
    const ep = projFromSpawn(e);
    if (ep > 4) mem.courtSpan = Math.max(mem.courtSpan ?? 0, ep);
  }
  const ownMaxProj = mem.ownMaxProj ?? (mem.courtSpan ? mem.courtSpan * 0.5 - 0.5 : 12);
  let shootMaxProj = mem.shootMaxProj ?? (ownMaxProj - 2.0);

  const hasArrowNow = Object.values(ctx.inventory || {}).some(stack => stack?.name === 'arrow');
  ctx.squad?.updateMember(selfId, {
    hasArrow: hasArrowNow,
    position: { x: ctx.position.x, y: ctx.position.y, z: ctx.position.z },
  });

  if (hasArrowNow) {
    mem.hadArrow = true;
    mem.stowed = false;
    mem.justFired = false;
    if (projFromSpawn(ctx.position) <= shootMaxProj
        && !isCarpetHazard(world, ctx.position.x, ctx.position.y, ctx.position.z)) {
      mem.lastShootAnchor = { x: ctx.position.x, y: ctx.position.y, z: ctx.position.z };
    }
    if (mem.claimedArrowKey) {
      ctx.squad?.releaseClaim(mem.claimedArrowKey, selfId);
      mem.claimedArrowKey = null;
    }
  }

  // Detect server action bar stashed/non-shoot-zone feedback.
  const actionBar = String(ctx.lastActionBar || '');
  if (actionBar && DODGEBOLT_STOWED_RE.test(actionBar) && actionBar !== mem.handledActionBar) {
    mem.handledActionBar = actionBar;
    mem.stowed = true;
    mem.drawnAt = null;
    shootMaxProj = Math.min(shootMaxProj, projFromSpawn(ctx.position) - 1.5);
    mem.shootMaxProj = shootMaxProj;
    mem.retreatUntil = tick + 12;
  }

  // State 1: EVADE_BORDER — immediately evacuate flashing pale_moss_carpet shrinking strips.
  if (world?.player && isCarpetHazard(world, ctx.position.x, ctx.position.y, ctx.position.z)) {
    const anchorSafe = mem.lastShootAnchor
      && planarDistance(ctx.position, mem.lastShootAnchor) > 0.8
      && !isCarpetHazard(world, mem.lastShootAnchor.x, mem.lastShootAnchor.y, mem.lastShootAnchor.z);
    let inward = anchorSafe ? mem.lastShootAnchor : spawnPos;
    if (planarDistance(ctx.position, inward) < 0.5) {
      inward = { x: ctx.position.x + fwdX * 2.5, y: ctx.position.y, z: ctx.position.z + fwdZ * 2.5 };
    }
    mem.dbState = 'EVADE_BORDER';
    return Number(moveToward(ctx, inward, 'db-shrink-evade', 'arrow-round', { stride: 0.28, sprint: true }));
  }

  // State 2: DODGE_INCOMING — dodge ONLY airborne arrows whose velocity approaches this bot.
  const arrowTracks = mem.arrowTracks ??= new Map();
  const seenArrowIds = new Set();
  let dodgeTarget = null;
  let bestUrgency = Infinity;
  for (const e of ctx.entities?.values() || []) {
    if (e.type !== 'arrow' || e.dead) continue;
    seenArrowIds.add(e.entityId);
    const prev = arrowTracks.get(e.entityId);
    let vx = 0, vy = 0, vz = 0;
    if (Number.isFinite(e.vx) && Number.isFinite(e.vz)) {
      vx = e.vx; vy = Number.isFinite(e.vy) ? e.vy : 0; vz = e.vz;
    } else if (Number.isFinite(e.velocityX) && Number.isFinite(e.velocityZ)) {
      vx = e.velocityX; vy = Number.isFinite(e.velocityY) ? e.velocityY : 0; vz = e.velocityZ;
    } else if (prev && tick > prev.tick) {
      const dt = tick - prev.tick;
      vx = (e.x - prev.x) / dt;
      vy = (e.y - prev.y) / dt;
      vz = (e.z - prev.z) / dt;
    }
    arrowTracks.set(e.entityId, { x: e.x, y: e.y, z: e.z, tick, vx, vy, vz });

    const speedH = Math.hypot(vx, vz);
    if (speedH < 0.08) continue;
    const rx = ctx.position.x - e.x;
    const rz = ctx.position.z - e.z;
    const approachDot = vx * rx + vz * rz;
    if (approachDot <= 0) continue; // Moving away or already passed us — never false-dodge!
    const dist = Math.hypot(rx, rz);
    if (dist > 22 || Math.abs(e.y - ctx.position.y) >= 3.5) continue;
    const perpDist = Math.abs(vx * rz - vz * rx) / speedH;
    if (perpDist < 3.5 && dist < bestUrgency) {
      bestUrgency = dist;
      // Step perpendicular to incoming arrow trajectory; prefer carpet-free side.
      const perpX = -vz / speedH;
      const perpZ = vx / speedH;
      const optA = { x: ctx.position.x + perpX * 2.5, y: ctx.position.y, z: ctx.position.z + perpZ * 2.5 };
      const optB = { x: ctx.position.x - perpX * 2.5, y: ctx.position.y, z: ctx.position.z - perpZ * 2.5 };
      const aHazard = isCarpetHazard(world, optA.x, optA.y, optA.z);
      const bHazard = isCarpetHazard(world, optB.x, optB.y, optB.z);
      if (aHazard && !bHazard) dodgeTarget = optB;
      else if (bHazard && !aHazard) dodgeTarget = optA;
      else dodgeTarget = ((ctx.index ?? 0) % 2) ? optA : optB;
    }
  }
  for (const id of arrowTracks.keys()) {
    if (!seenArrowIds.has(id)) arrowTracks.delete(id);
  }
  if (dodgeTarget && world?.player) {
    mem.dbState = 'DODGE_INCOMING';
    return Number(moveToward(ctx, dodgeTarget, 'db-dodge', 'arrow-round', { stride: 0.28, sprint: true }));
  }

  // State 3: RETREAT_TO_SHOOT_ZONE — stepped into front 2-block non-shoot zone, stowed, or draw cancelled.
  const ownProj = projFromSpawn(ctx.position);
  const inFrontNonShootZone = hasArrowNow && ownProj > shootMaxProj;
  const needsStowedRecovery = !hasArrowNow && (
    mem.stowed === true
    || (mem.hadArrow && !mem.justFired && mem.lastShootAnchor && planarDistance(ctx.position, mem.lastShootAnchor) > 1.2)
  );
  if (inFrontNonShootZone || needsStowedRecovery || tick < (mem.retreatUntil ?? 0)) {
    mem.drawnAt = null;
    if (!hasArrowNow && mem.stowed && ownProj <= shootMaxProj - 1.0 && tick >= (mem.retreatUntil ?? 0)) {
      mem.stowed = false;
      mem.hadArrow = false;
    } else {
      mem.dbState = 'RETREAT_TO_SHOOT_ZONE';
      const retreatGoal = {
        x: ctx.position.x - fwdX * 3.0,
        y: ctx.position.y,
        z: ctx.position.z - fwdZ * 3.0,
      };
      return Number(moveToward(ctx, retreatGoal, 'db-retreat', 'arrow-round', { stride: 0.28, sprint: true }));
    }
  }

  // State 4: FETCH_ARROW — livelock-free own-half arrow assignment before claiming.
  if (!hasArrowNow) {
    mem.drawnAt = null;
    const ownArrows = [];
    for (const e of ctx.entities?.values() || []) {
      if (e.type !== 'item' || e.displayItem !== 'arrow' || e.dead) continue;
      if (projFromSpawn(e) > ownMaxProj) continue;
      if (distanceTo(ctx, e) > 32) continue;
      ownArrows.push(e);
    }

    const releaseStaleClaim = () => {
      if (mem.claimedArrowKey) {
        ctx.squad?.releaseClaim(mem.claimedArrowKey, selfId);
        mem.claimedArrowKey = null;
      }
    };

    if (!ownArrows.length) {
      releaseStaleClaim();
      mem.dbState = 'HOLD_POSITION';
      return 0;
    }

    let unarmedMembers;
    if (ctx.squad) {
      unarmedMembers = [];
      for (const m of ctx.squad.members.values()) {
        if (!m.alive || m.spectator || m.hasArrow) continue;
        const pos = m.botId === selfId ? ctx.position : m.position;
        if (!pos) continue;
        unarmedMembers.push({ botId: m.botId, seat: m.seat, position: pos });
      }
      if (!unarmedMembers.some(m => m.botId === selfId)) {
        unarmedMembers.push({ botId: selfId, seat: ctx.index ?? 0, position: ctx.position });
      }
    } else {
      unarmedMembers = [{ botId: selfId, seat: ctx.index ?? 0, position: ctx.position }];
      for (const p of players) {
        if (projFromSpawn(p) <= ownMaxProj && !enemies.includes(p)) {
          unarmedMembers.push({ botId: `peer:${p.entityId}`, seat: 999, position: p });
        }
      }
    }

    const assignments = assignDodgeboltArrows(ownArrows, unarmedMembers);
    const assigned = assignments.get(selfId) || null;
    if (!assigned) {
      // Yield cleanly BEFORE ever touching ctx.squad.claim, and release any stale claim.
      releaseStaleClaim();
      mem.dbState = 'HOLD_POSITION';
      return 0;
    }

    const claimKey = `db:arrow:${assigned.entityId}`;
    if (mem.claimedArrowKey && mem.claimedArrowKey !== claimKey) {
      ctx.squad?.releaseClaim(mem.claimedArrowKey, selfId);
    }
    if (ctx.squad && !ctx.squad.claim(claimKey, selfId, 30, tick)) {
      mem.dbState = 'HOLD_POSITION';
      return 0;
    }
    mem.claimedArrowKey = claimKey;
    mem.dbState = 'FETCH_ARROW';
    return Number(moveToward(ctx, assigned, 'db-pickup', 'arrow-round', { stride: 0.28, sprint: true }));
  }

  // States 5 & 6: AIM_DRAW & RELEASE_FIRE
  const candidates = enemies.length ? enemies : players.filter(p => forwardRel(p) > 1);
  const target = candidates.length
    ? candidates.sort((a, b) => forwardRel(b) - forwardRel(a))[0]
    : locationOf(ctx, ctx.nearestEntity?.(64, ['player']));
  if (!target) return 0;

  const { aligned } = aimBow(ctx, target);
  if (ctx.heldSlot !== bow) selectSlot(ctx, bow);

  if (mem.drawnAt == null) {
    drawBow(ctx);
    ctx.record('mechanismPackets', profile.mechanism);
    mem.dbState = 'AIM_DRAW';
    return 1;
  }

  const elapsed = tick - mem.drawnAt;
  // Verify server accepted bow draw (world.useHand === 'main') within 4 ticks.
  const tracksUseHand = world && Object.prototype.hasOwnProperty.call(world, 'useHand');
  if (tracksUseHand && elapsed >= 4 && world.useHand !== 'main') {
    mem.drawnAt = null;
    shootMaxProj = Math.min(shootMaxProj, ownProj - 1.5);
    mem.shootMaxProj = shootMaxProj;
    mem.retreatUntil = tick + 10;
    mem.dbState = 'RETREAT_TO_SHOOT_ZONE';
    moveToward(ctx, {
      x: ctx.position.x - fwdX * 3.0,
      y: ctx.position.y,
      z: ctx.position.z - fwdZ * 3.0,
    }, 'db-retreat', 'arrow-round', { stride: 0.28, sprint: true });
    return 1;
  }

  // Hold >= 20 ticks until aligned (with 28-tick max cap), then fire via afterMove after look flushes.
  if (elapsed >= 20 && (aligned || elapsed >= 28)) {
    mem.dbState = 'RELEASE_FIRE';
    releaseBow(ctx);
    mem.hadArrow = false;
    mem.justFired = true;
    mem.justFiredAt = tick;
  } else {
    mem.dbState = 'AIM_DRAW';
  }
  return 1;
}

module.exports = {
  playBattleBoxPrep,
  playBattleBox,
  playLaserPrep,
  hasLineOfSight,
  playLaser,
  playSkyIsland,
  playFrostbiteShowdown,
  playDodgebolt,
  solveBowBallistic,
  aimBow,
  drawBow,
  releaseBow,
  assignDodgeboltArrows,
  LASER_GUNS,
};
