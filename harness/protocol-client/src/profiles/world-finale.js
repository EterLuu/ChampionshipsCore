const { Vec3 } = require('vec3');
const packets = require('../packets');
const { nearbyBlock } = require('./nearby-block');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const {
  distanceTo,
  planarDistance,
  locationOf,
  aimAt,
  selectSlot,
  findHotbar,
  selectBestMelee,
  selectFood,
  safeMeleeAttack,
  moveToward,
  bridgeStep,
  selectFocusTarget,
} = require('../squad/tactics');

function walkLinear(ctx, profile, mechanism, grounded = false) {
  const base = ctx.origin || ctx.position;
  const extent = profile.kind === 'bingo-walk' ? 8 : 40;
  const phaseStep = (ctx.step || 0) % (extent * 2);
  const stride = profile.stride || 0.08;
  ctx.position.x = base.x + (phaseStep < extent ? phaseStep : extent * 2 - phaseStep) * stride;
  packets.position(ctx.client, ctx.position, grounded);
  ctx.record('actionTypes', grounded ? 'move-ground' : 'move');
  ctx.record('mechanismPackets', mechanism || profile.mechanism);
}

// ---------------------------------------------------------------------------
// 19. Dragon Egg Carnival: Slot-4 infinite concrete bridging (NO void-pearl
//     suicide from x=+-100!), EnderCrystal bow shots, melee perched dragon,
//     contest enemies, harvest DRAGON_EGG / pearl into END_GATEWAY.
// ---------------------------------------------------------------------------

function playDragonEggCarnival(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const world = ctx.client;

  const attempt = ctx.memory.gatewayAttempt;
  if (attempt) {
    // Compare adjacent samples so a small correction followed by ordinary
    // walking cannot later be mistaken for a gateway teleport.
    const teleported = ctx.teleportSerial !== attempt.serial && distanceTo(ctx, attempt.from) >= 3;
    attempt.from = { ...ctx.position };
    attempt.serial = ctx.teleportSerial;
    if (tick - attempt.tick >= 100) ctx.memory.gatewayAttempt = null;
    else if (teleported || world.worldName !== attempt.world) {
      ctx.memory.gatewayDone = true;
      ctx.memory.gatewayAttempt = null;
    }
  }

  // Eat cooked chicken when hungry.
  if ((ctx.food ?? 20) <= 14 && selectFood(ctx)) {
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
    return 1;
  }

  // From mirror spawn (x = +-100), bridge toward main End island (0, 62, 0) with slot-4
  // infinite team concrete instead of pearling into the void! Only pearl once <= 48m from island edge.
  const radialDist = Math.hypot(ctx.position.x, ctx.position.z);
  const concreteSlot = findHotbar(ctx, i => /_concrete$/.test(i.name));
  const pearlSlot = findHotbar(ctx, i => i.name === 'ender_pearl');
  if (radialDist > 62) {
    if (concreteSlot >= 0 && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK) && world?.player) {
      selectSlot(ctx, concreteSlot);
      return Number(bridgeStep(ctx, { x: 0, y: ctx.position.y, z: 0 }, 0, profile.mechanism));
    }
    if (pearlSlot >= 0 && radialDist <= 78 && tick - (ctx.memory.thrownAt ?? -Infinity) >= 100) {
      selectSlot(ctx, pearlSlot);
      aimAt(ctx, { x: 0, y: ctx.position.y + 38, z: 0 });
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.thrownAt = tick;
      return 1;
    }
  }

  if (pearlSlot >= 0 && world?.player && world.getBlock && !ctx.memory.gatewayDone
      && !ctx.memory.gatewayAttempt && tick - (ctx.memory.thrownAt ?? -Infinity) >= 100) {
    const gateway = nearbyBlock(ctx, 'end_gateway', 10, -3, 5);
    if (gateway && selectSlot(ctx, pearlSlot)) {
      if (!aimAt(ctx, gateway.offset(0.5, 0.5, 0.5), 0)) return 1;
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.thrownAt = tick;
      ctx.memory.gatewayAttempt = { tick, serial: ctx.teleportSerial, world: world.worldName, from: { ...ctx.position } };
      return 1;
    }
  }

  // Shoot EnderCrystals first (team enchant + pearl rewards), then EnderDragon!
  const bow = findHotbar(ctx, i => i.name === 'bow');
  const crystal = ctx.nearestEntity?.(85, ['end_crystal']);
  const dragon = ctx.nearestEntity?.(85, ['ender_dragon']);
  const objective = crystal ?? dragon;
  const objLoc = locationOf(ctx, objective);

  // Vanilla perched EnderDragon near (0, y, 0) deflects arrows: melee it instead!
  if (dragon != null && crystal == null && objLoc && Math.hypot(objLoc.x, objLoc.z) < 8 && distanceTo(ctx, objLoc) <= 5.5) {
    selectBestMelee(ctx);
    if (safeMeleeAttack(ctx, dragon, profile.mechanism, { reach: 4.5, height: 1.5 })) return 1;
    return Number(moveToward(ctx, objLoc, 'dec-melee-dragon', profile.mechanism, { stride: 0.28, sprint: true }));
  }

  if (objLoc && objective != null && bow >= 0) {
    if (ctx.heldSlot !== bow) selectSlot(ctx, bow);
    const d = distanceTo(ctx, objLoc);
    aimAt(ctx, objLoc, 1.2 + 0.0018 * d * d);
    if (ctx.memory.drawnAt == null) {
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      ctx.memory.drawnAt = tick;
    } else if (tick - ctx.memory.drawnAt >= 20) {
      packets.releaseItem(ctx.client, ctx.nextSequence());
      ctx.memory.drawnAt = null;
    }
    return 1;
  }

  // Contest nearby enemy player in melee range.
  const enemy = selectFocusTarget(ctx, 14, 'dragoneggcarnival');
  if (enemy && distanceTo(ctx, enemy) <= 3.0) {
    selectBestMelee(ctx);
    if (safeMeleeAttack(ctx, enemy, profile.mechanism, { reach: 3.0 })) return 1;
  }

  const target = ctx.nearestEntity?.(24, ['item', 'interaction']);
  const location = locationOf(ctx, target);
  if (target != null && location && distanceTo(ctx, location) <= 4.5) {
    packets.useEntity(ctx.client, target, { x: 0, y: 0.5, z: 0 });
    ctx.record('actionTypes', 'entity-interact');
    ctx.record('mechanismPackets', 'egg-objective');
  } else if (location) {
    return Number(moveToward(ctx, location, 'dec-item', profile.mechanism, { stride: 0.28, sprint: true }));
  } else if (enemy) {
    return Number(moveToward(ctx, enemy, 'dec-pvp', profile.mechanism, { stride: 0.28, sprint: true }));
  } else {
    walkLinear(ctx, profile, profile.mechanism);
  }
  return 1;
}

// ---------------------------------------------------------------------------
// 20. Sulfur Soccer: 4-role squad (Striker/Wings/Goalkeeper), align BEHIND
//     SulfurCube toward enemy goal (ZERO own-goals!), select slot 8 before
//     throwing ENDER_PEARL inside pitch bounds, Penalty Shootout aim-open
//     + open-lane selection avoiding visible GLASS_PANE keeper barriers.
// ---------------------------------------------------------------------------

function playSulfurSoccer(ctx, profile) {
  const tick = ctx.tick ?? 0;

  // 1. Penalty Goalkeeper: 3 stained glass pane lane controls in slots 0..2.
  const panes = ctx.hotbar?.slice(0, 3);
  if (panes?.length === 3 && panes.every(p => /^(lime|gray)_stained_glass_pane$/.test(p?.name))) {
    ctx.memory.keeperLane ??= ((ctx.index ?? 0) + Math.floor(tick / 20)) % 3;
    return Number(ctx.heldSlot !== ctx.memory.keeperLane && selectSlot(ctx, ctx.memory.keeperLane));
  }
  ctx.memory.keeperLane = null;

  // Remember attack direction from kickoff spawn yaw (faces enemy goal!).
  const attackYaw = ctx.memory.attackYaw ??= ctx.origin?.yaw ?? ctx.position.yaw;
  const attackRad = attackYaw * Math.PI / 180;
  const goalDirX = -Math.sin(attackRad);
  const goalDirZ = Math.cos(attackRad);

  const pearlSlot = findHotbar(ctx, item => item?.name === 'ender_pearl');
  const inRegulation = pearlSlot >= 0;
  const target = ctx.nearestEntity?.(inRegulation ? 48 : 6, profile.targetEntityTypes);
  const location = locationOf(ctx, target);

  // 2. Penalty Shooter (!inRegulation): wait off pitch when out of range; when within 4.5m of cube,
  //    aim below eye height into an open lane (avoiding GLASS_PANE keeper blocks) to lift cube!
  if (!inRegulation) {
    if (target != null && location && distanceTo(ctx, location) <= 4.5) {
      // Check for visible GLASS_PANE barrier blocks in front of the goal if terrain is loaded.
      let aimTarget = { x: location.x, y: location.y, z: location.z };
      const world = ctx.client;
      if (world?.player && typeof world.getBlock === 'function') {
        const perpX = -goalDirZ, perpZ = goalDirX;
        for (const laneOffset of [-2, 0, 2]) {
          const check = new Vec3(
            Math.floor(location.x + goalDirX * 8 + perpX * laneOffset),
            Math.floor(location.y + 1),
            Math.floor(location.z + goalDirZ * 8 + perpZ * laneOffset),
          );
          if (world.getBlock(check)?.name !== 'glass_pane') {
            aimTarget = { x: location.x + perpX * laneOffset * 0.15, y: location.y, z: location.z + perpZ * laneOffset * 0.15 };
            break;
          }
        }
      }
      const liftHeight = 0.35 + 0.18 * ((ctx.index ?? 0) % 4);
      aimAt(ctx, aimTarget, liftHeight);
      packets.attack(ctx.client, target);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'kick-pearl-score');
      if (!ctx.competitionMode && (ctx.step || 0) % 4 === 0) {
        packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
        ctx.record('actionTypes', 'use-item');
        ctx.record('mechanismPackets', 'kick-pearl-score');
      }
      return 1;
    }
    return 0;
  }

  // 3. Regulation 4-role squad coordination:
  //    Role 3 = Goalkeeper/Sweeper (stays between own goal and ball), Roles 0-2 = Striker + Wings.
  const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);

  if (target != null && location) {
    const dist = distanceTo(ctx, location);
    // Vector from us to ball vs attack direction: dot > 0 means we are BEHIND the ball facing enemy goal!
    const toBallX = location.x - ctx.position.x;
    const toBallZ = location.z - ctx.position.z;
    const behindBall = (toBallX * goalDirX + toBallZ * goalDirZ) >= -0.2;

    if (dist <= 4.5 && (behindBall || !ctx.competitionMode)) {
      // Aim through the cube slightly toward the enemy goal and strike!
      aimAt(ctx, { x: location.x + goalDirX * 0.6, y: location.y, z: location.z + goalDirZ * 0.6 }, 0.65);
      packets.attack(ctx.client, target);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'kick-pearl-score');
      if ((ctx.step || 0) % 4 === 0 && (!ctx.competitionMode || tick >= (ctx.memory.pearlReady ?? 0))) {
        selectSlot(ctx, pearlSlot);
        packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: 12 });
        ctx.record('actionTypes', 'use-item');
        ctx.record('mechanismPackets', 'kick-pearl-score');
        ctx.memory.pearlReady = tick + 160;
      }
      return 1;
    }

    // Never kick the ball backward into our own goal! Reposition 1.8m BEHIND the ball first!
    if (dist <= 4.5 && !behindBall) {
      const behindGoal = {
        x: location.x - goalDirX * 2.2 + (role % 2 ? 1.2 : -1.2) * (-goalDirZ),
        y: location.y,
        z: location.z - goalDirZ * 2.2 + (role % 2 ? 1.2 : -1.2) * goalDirX,
      };
      return Number(moveToward(ctx, behindGoal, 'soccer-reposition', 'kick-pearl-score', { stride: 0.3, sprint: true }));
    }

    // Role 3 Goalkeeper defends backfield when ball is far upfield.
    if (role === 3 && ctx.origin && dist > 16 && ctx.competitionMode) {
      const defend = {
        x: ctx.origin.x + goalDirX * 4,
        y: ctx.position.y,
        z: ctx.origin.z + goalDirZ * 4,
      };
      return Number(moveToward(ctx, defend, 'soccer-gk', 'kick-pearl-score', { stride: 0.26, sprint: false }));
    }

    // Long-range pearl intercept in live competition mode (select slot 8, low pitch inside field).
    if (ctx.competitionMode && ctx.client?.player && dist > 14 && dist < 34 && role === 0 && tick >= (ctx.memory.pearlReady ?? 0)) {
      selectSlot(ctx, pearlSlot);
      aimAt(ctx, { x: location.x - goalDirX * 2.0, y: location.y + 1.5, z: location.z - goalDirZ * 2.0 }, 0.5);
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: Math.max(-15, ctx.position.pitch) });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', 'kick-pearl-score');
      ctx.memory.pearlReady = tick + 165;
      return 1;
    }

    const approachPoint = ctx.competitionMode
      ? {
        x: location.x - goalDirX * 1.6 + (role === 1 ? -2.0 : role === 2 ? 2.0 : 0) * (-goalDirZ),
        y: location.y,
        z: location.z - goalDirZ * 1.6 + (role === 1 ? -2.0 : role === 2 ? 2.0 : 0) * goalDirX,
      }
      : location;
    return Number(moveToward(ctx, approachPoint, 'soccer-chase', 'kick-pearl-score', { stride: 0.3, sprint: true }));
  }

  walkLinear(ctx, profile, 'kick-pearl-score');
  if ((ctx.step || 0) % 6 === 0 && (!ctx.competitionMode || tick >= (ctx.memory.pearlReady ?? 0))) {
    selectSlot(ctx, pearlSlot);
    packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: 10 });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', 'kick-pearl-score');
    ctx.memory.pearlReady = tick + 165;
  }
  return 1;
}

// ---------------------------------------------------------------------------
// 21. Bingo: Right-click OFFHAND FILLED_MAP (hand: 1) to open BingoCardMenu,
//     parse card tasks & partition 4 non-overlapping tasks on SquadBlackboard,
//     execute survival resource gathering/mining/crafting/mob hunting.
// ---------------------------------------------------------------------------

function parseBingoCard(window) {
  const items = Array.isArray(window?.items) ? window.items : [];
  const topSize = Math.max(0, items.length - 36);
  const tasks = [];
  for (let slot = 0; slot < topSize; slot++) {
    const stack = items[slot];
    if (!stack || !stack.name || /stained_glass_pane|barrier/.test(stack.name)) continue;
    if (stack.name === 'lime_stained_glass_pane' || stack.name === 'emerald_block') continue;
    tasks.push({ slot, item: stack.name });
  }
  return tasks;
}

function playBingo(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const world = ctx.client;

  // 1. If BingoCardMenu is open, parse tasks into SquadBlackboard and close cleanly.
  if (ctx.window?.items) {
    const tasks = parseBingoCard(ctx.window);
    if (tasks.length) {
      ctx.memory.bingoTasks = tasks;
      ctx.memory.cardReadAt = tick;
      tasks.forEach(t => ctx.squad?.publishCallout('bingo:card', `slot:${t.slot}`, t.item, ctx.botId, tick, 6000));
    }
    packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
    ctx.closeWindow?.();
    return 1;
  }

  // 2. Open OFFHAND (hand: 1) FILLED_MAP card periodically to read tasks!
  const hasOffhandMap = ctx.inventory?.[45]?.name === 'filled_map';
  if (hasOffhandMap && world?.player && (!ctx.memory.cardReadAt || tick - ctx.memory.cardReadAt > 400)) {
    packets.useItem(ctx.client, ctx.nextSequence(), 1, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
    ctx.memory.cardReadAt = tick;
    return 1;
  }

  // 3. Real survival task execution when live chunks are loaded & world mutation allowed.
  if (world?.player && typeof world.getBlock === 'function' && hasCapability(ctx, CAPABILITIES.BREAK_BLOCK)) {
    // Claim an uncompleted task from card on SquadBlackboard (4-way partition!).
    const tasks = ctx.memory.bingoTasks || [];
    const claimedTask = tasks.find(t => {
      const owned = Object.values(ctx.inventory || {}).some(s => s?.name === t.item);
      if (owned) return false;
      return !ctx.squad || ctx.squad.claim(`bingo:task:${t.slot}`, ctx.botId, 400, tick);
    });
    const wantedItem = claimedTask?.item || null;

    // Scan nearby blocks for target material or universal wood/stone/ore progression.
    const targetBlocks = wantedItem
      ? new Set([wantedItem, 'oak_log', 'birch_log', 'spruce_log', 'coal_ore', 'iron_ore', 'copper_ore', 'sand', 'clay', 'gravel'])
      : new Set(['oak_log', 'birch_log', 'spruce_log', 'coal_ore', 'iron_ore', 'copper_ore']);
    const x0 = Math.floor(world.player.pos.x), y0 = Math.floor(world.player.pos.y), z0 = Math.floor(world.player.pos.z);
    for (let dx = -6; dx <= 6; dx += 2) {
      for (let dz = -6; dz <= 6; dz += 2) {
        for (let dy = 0; dy <= 2; dy++) {
          const pos = new Vec3(x0 + dx, y0 + dy, z0 + dz);
          const b = world.getBlock(pos);
          if (b && targetBlocks.has(b.name)) {
            if (distanceTo(ctx, pos.offset(0.5, 0.5, 0.5)) <= 3.8) {
              const toolSlot = findHotbar(ctx, i => /_axe$|_pickaxe$|_shovel$/.test(i.name));
              if (toolSlot >= 0) selectSlot(ctx, toolSlot);
              aimAt(ctx, pos.offset(0.5, 0.5, 0.5), 0);
              packets.dig(ctx.client, pos, ctx.nextSequence(), 1, 0);
              packets.dig(ctx.client, pos, ctx.nextSequence(), 1, 3);
              ctx.record('actionTypes', 'block-dig');
              ctx.record('mechanismPackets', profile.mechanism);
              return 1;
            }
            return Number(moveToward(ctx, pos.offset(0.5, 0, 0.5), `bingo-gather-${b.name}`, profile.mechanism, { stride: 0.26, sprint: true }));
          }
        }
      }
    }
  }

  // Fallback preserving existing profiles.test.js Bingo exploration contract.
  if (ctx.step % 2) {
    walkLinear(ctx, profile, profile.mechanism, true);
  } else if (ctx.step % 8 === 0) {
    packets.useItem(ctx.client, ctx.nextSequence(), hasOffhandMap ? 1 : 0, { x: ctx.position.yaw, y: ctx.position.pitch });
    ctx.record('actionTypes', 'use-item');
    ctx.record('mechanismPackets', profile.mechanism);
  } else {
    const entity = ctx.nearestEntity?.(4.5);
    const block = hasCapability(ctx, CAPABILITIES.BREAK_BLOCK) && (ctx.targetBlock || ctx.recentBlocks?.[0]);
    if (entity != null && locationOf(ctx, entity) && distanceTo(ctx, locationOf(ctx, entity)) <= 4.5) {
      packets.useEntity(ctx.client, entity, { x: 0, y: 0.5, z: 0 });
      ctx.record('actionTypes', 'entity-interact');
      ctx.record('mechanismPackets', profile.mechanism);
    } else if (block && distanceTo(ctx, block) <= 4.5) {
      packets.dig(ctx.client, block, ctx.nextSequence());
      ctx.record('actionTypes', 'block-dig');
      ctx.record('mechanismPackets', profile.mechanism);
    } else {
      walkLinear(ctx, profile, profile.mechanism, true);
    }
  }
  return 1;
}

// ---------------------------------------------------------------------------
// 22. MineHunt: Respect 30s Hunter BLINDNESS freeze (zero movement setbacks!),
//     detect Runner vs Hunter, cycle lodestone COMPASS & pursue Stronghold
//     chat coordinates or evade hunters.
// ---------------------------------------------------------------------------

function extractStrongholdCoords(recentChat) {
  for (let i = (recentChat?.length || 0) - 1; i >= 0; i--) {
    const text = String(recentChat[i] || '');
    if (!/stronghold|要塞/i.test(text)) continue;
    const m = text.match(/(-?\d+)\s*[,，\s]\s*(-?\d+)(?:\s*[,，\s]\s*(-?\d+))?/);
    if (m) return { x: Number(m[1]), y: m[3] ? Number(m[2]) : 64, z: Number(m[3] || m[2]) };
  }
  return null;
}

function playMineHunt(ctx, profile) {
  const tick = ctx.tick ?? 0;

  // Respect hunter 30s freeze (movementFrozen or actionbar "Release in" / "释放").
  if (ctx.movementFrozen === true || /Release in|猎人释放|距离出发/i.test(ctx.lastActionBar || '')) {
    return 0;
  }

  // Detect Hunter (has tracking compass) vs Runner.
  const compassSlot = findHotbar(ctx, item => item?.name === 'compass');
  const isHunter = compassSlot >= 0;

  if (isHunter) {
    // Share Stronghold chat coordinates across hunter squad.
    const stronghold = extractStrongholdCoords(ctx.recentChat);
    if (stronghold) ctx.squad?.publishCallout('minehunt:stronghold', 'pos', stronghold, ctx.botId, tick, 6000);

    // Melee attack enemy runner in reach.
    const enemy = selectFocusTarget(ctx, 24, 'minehunt');
    if (enemy && distanceTo(ctx, enemy) <= 3.0) {
      selectBestMelee(ctx);
      if (safeMeleeAttack(ctx, enemy, profile.mechanism, { reach: 3.0 })) return 1;
    }

    // Cycle tracking compass periodically (matches profiles.test.js expectation on step % 4 === 0).
    if (ctx.step % 4 === 0 && (compassSlot === ctx.heldSlot || selectSlot(ctx, compassSlot))) {
      packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
      ctx.record('actionTypes', 'use-item');
      ctx.record('mechanismPackets', profile.mechanism);
      return 1;
    }

    if (enemy) {
      return Number(moveToward(ctx, enemy, 'mh-chase', profile.mechanism, { stride: 0.28, sprint: true }));
    }
    const targetSh = stronghold || ctx.squad?.getCallout('minehunt:stronghold', 'pos', tick);
    if (targetSh && ctx.client?.player) {
      return Number(moveToward(ctx, targetSh, 'mh-stronghold', profile.mechanism, { stride: 0.28, sprint: true }));
    }
  } else {
    // Runner: flee nearby hunters and gather survival resources.
    const threat = selectFocusTarget(ctx, 20, 'minehunt');
    if (threat && ctx.client?.player) {
      const away = { x: 2 * ctx.position.x - threat.x, y: ctx.position.y, z: 2 * ctx.position.z - threat.z };
      return Number(moveToward(ctx, away, 'mh-flee', profile.mechanism, { stride: 0.28, sprint: true }));
    }
  }

  walkLinear(ctx, profile, profile.mechanism);
  return 1;
}

module.exports = {
  playDragonEggCarnival,
  playSulfurSoccer,
  playBingo,
  parseBingoCard,
  playMineHunt,
  extractStrongholdCoords,
};
