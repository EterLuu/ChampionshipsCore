const packets = require('../packets');

const SITE_NAMES = '(?:北岸油井 [ABC]|蒸汽锅炉 [ABC]|冰川船坞 [ABC]|极地港镇 [ABC]'
  + '|破冰船左舷核心|破冰船右舷核心|外环据点 [1-8]|内环据点 [1-4]|中央核心'
  + '|最外圈 [1-8]|内圈 [1-4]|中央)';
const OPEN_SITE_RE = new RegExp('^' + SITE_NAMES + '\\s');
const PREVIEW_SITE_RE = new RegExp('^▶\\s+' + SITE_NAMES + '(?:\\s|$)');
const CORE_SITE_RE = /^(?:破冰船左舷核心|破冰船右舷核心|中央核心|中央)\s/;

const EYE_HEIGHT = 1.62;

function distanceTo(ctx, loc) {
  return Math.hypot(
    loc.x - ctx.position.x,
    (loc.y ?? ctx.position.y) - ctx.position.y,
    loc.z - ctx.position.z,
  );
}

function planarDistance(a, b) {
  return Math.hypot(a.x - b.x, a.z - b.z);
}

function sameHalf(ctx, entity) {
  const ox = ctx.origin?.x ?? 0;
  if (Math.abs(ox) <= 40) return true;
  return Math.abs(entity.x) > 14 && Math.sign(entity.x) === Math.sign(ox);
}

function findSlot(ctx, itemName) {
  if (!Array.isArray(ctx.hotbar)) return -1;
  for (const slot of [0, 1]) {
    if (ctx.hotbar[slot]?.name === itemName) return slot;
  }
  return -1;
}

function selectSlot(ctx, slot) {
  if (!Number.isInteger(slot) || slot < 0) return false;
  if (ctx.heldSlot === slot) return true;
  return ctx.selectHeldSlot?.(slot) === true;
}

function isChargedCrossbow(stack) {
  const comp = stack?.components?.find(c => c.type === 'charged_projectiles');
  if (!comp) return false;
  if (Array.isArray(comp.data)) return comp.data.length > 0;
  if (Array.isArray(comp.data?.projectiles)) return comp.data.projectiles.length > 0;
  return Boolean(comp.data);
}

function aimAtPoint(ctx, target, heightOffset = EYE_HEIGHT) {
  const dx = target.x - ctx.position.x;
  const dz = target.z - ctx.position.z;
  const dy = (target.y ?? ctx.position.y) + heightOffset - (ctx.position.y + EYE_HEIGHT);
  const yaw = Math.atan2(-dx, dz) * 180 / Math.PI;
  const pitch = Math.max(-90, Math.min(90, -Math.atan2(dy, Math.hypot(dx, dz)) * 180 / Math.PI));
  ctx.position.yaw = yaw;
  ctx.position.pitch = pitch;
  packets.look(ctx.client, yaw, pitch, true);
  ctx.record('actionTypes', 'look');
}

function emitUseItem(ctx, mechanism) {
  packets.useItem(ctx.client, ctx.nextSequence(), 0, {
    x: ctx.position.yaw,
    y: ctx.position.pitch,
  });
  ctx.record('actionTypes', 'use-item');
  ctx.record('mechanismPackets', mechanism);
}

function runAfterMove(ctx, fn, target) {
  if (typeof ctx.afterMove === 'function') ctx.afterMove(fn, target);
  else fn();
}

function canPlaceSpawnfire(ctx, sites) {
  const pos = ctx.position;
  const origin = ctx.origin || pos;
  if (pos.y < 66 && Math.hypot(origin.x, origin.z) > 80) return false;
  if (planarDistance(pos, origin) < 12) return false;
  // Keep off Polarbreaker Harbor canal bridges and Icebreaker boarding gangways.
  if (Math.hypot(origin.x, origin.z) > 80) {
    if (Math.abs(pos.z) <= 9) return false;
    if (Math.abs(pos.x) <= 64 && Math.abs(pos.z) >= 14 && Math.abs(pos.z) <= 24) return false;
  }
  let nearObjective = sites.length === 0;
  for (const site of sites) {
    const d = planarDistance(pos, site);
    const minExclusion = (CORE_SITE_RE.test(site.text || '') ? 6 : 5) + 6.5;
    if (d < minExclusion) return false;
    if (d <= 36) nearObjective = true;
  }
  return nearObjective;
}

function nextPatrolGoal(ctx) {
  const pos = ctx.position;
  const origin = ctx.origin || pos;
  const memory = ctx.memory;
  if (Math.hypot(origin.x, origin.z) > 80) {
    const sx = Math.sign(origin.x) || 1;
    const sz = Math.sign(origin.z) || 1;
    const waypoints = [
      { x: sx * 98, y: 70, z: sz * 60 },
      { x: sx * 70, y: 70, z: sz * 18 },
      { x: sx * 98, y: 70, z: -sz * 60 },
      { x: sx * 124, y: 70, z: sz * 92 },
    ];
    let idx = (memory.patrolIdx ?? (ctx.index % 2 === 0 ? 0 : 3)) % waypoints.length;
    if (planarDistance(pos, waypoints[idx]) <= 6) {
      idx = (idx + 1) % waypoints.length;
      memory.patrolIdx = idx;
    }
    return { ...waypoints[idx], mode: 'conquest-patrol-' + idx };
  }
  const side = ctx.index % 2 ? -1 : 1;
  const bearing = ((origin.yaw ?? pos.yaw) + 90) * Math.PI / 180
    + ((memory.roamTurns || 0) * 1.4 + (ctx.index % 4) * 0.45) * side;
  return {
    x: origin.x + 22 * Math.cos(bearing),
    y: pos.y,
    z: origin.z + 22 * Math.sin(bearing),
    mode: 'conquest-roam',
  };
}

function scanEntities(ctx) {
  const openSites = [];
  const previewSites = [];
  const tacticalCrates = [];
  const regularCrates = [];
  const frozenAllies = [];
  const activeAllies = [];
  const activeEnemies = [];
  const frozenEnemies = [];
  const snowmen = [];
  const fireLabels = [];
  const interactions = [];
  const skipLoot = ctx.memory.skipLoot;
  const checkedTactical = ctx.memory.checkedTactical;

  for (const e of ctx.entities.values()) {
    if (e.entityId === ctx.entityId || e.dead || ![e.x, e.y, e.z].every(Number.isFinite)) continue;
    if (!sameHalf(ctx, e)) continue;
    if (e.type === 'text_display') {
      const text = e.text || '';
      if (OPEN_SITE_RE.test(text)) openSites.push(e);
      else if (PREVIEW_SITE_RE.test(text)) previewSites.push(e);
      else if (text.includes('🔥')) fireLabels.push(e);
    } else if (e.type === 'item_display') {
      if ((skipLoot?.get(e.entityId) ?? 0) > ctx.tick) continue;
      if (e.displayItem === 'beacon') tacticalCrates.push(e);
      else if (e.displayItem === 'gold_block') regularCrates.push(e);
    } else if (e.type === 'player' || e.type === 'mannequin') {
      if (e.legColor == null || ctx.legColor == null) continue;
      if (e.legColor === ctx.legColor) {
        if (e.type === 'player' && e.helmet === 'ice') frozenAllies.push(e);
        else if (e.type === 'player' && e.helmet === 'leather_helmet') activeAllies.push(e);
      } else if (e.helmet === 'leather_helmet') {
        activeEnemies.push(e);
      } else if (e.helmet === 'ice') {
        frozenEnemies.push(e);
      }
    } else if (e.type === 'snow_golem') {
      if ((checkedTactical?.get(e.entityId)?.until ?? 0) <= ctx.tick) snowmen.push(e);
    } else if (e.type === 'interaction') {
      if ((checkedTactical?.get(e.entityId)?.until ?? 0) <= ctx.tick) interactions.push(e);
    }
  }

  const spawnfires = interactions.filter(hb => fireLabels.some(lbl =>
    Math.hypot(lbl.x - hb.x, lbl.z - hb.z) <= 0.75 && lbl.y - hb.y >= 0.8 && lbl.y - hb.y <= 2.0));

  const byDist = (a, b) => distanceTo(ctx, a) - distanceTo(ctx, b);
  openSites.sort(byDist);
  previewSites.sort(byDist);
  tacticalCrates.sort(byDist);
  regularCrates.sort(byDist);
  frozenAllies.sort(byDist);
  activeAllies.sort(byDist);
  activeEnemies.sort(byDist);
  frozenEnemies.sort(byDist);
  snowmen.sort(byDist);
  spawnfires.sort(byDist);

  return {
    openSites,
    previewSites,
    tacticalCrates,
    regularCrates,
    frozenAllies,
    activeAllies,
    activeEnemies,
    frozenEnemies,
    tacticalTargets: [...snowmen, ...spawnfires].sort(byDist),
  };
}

function stepToGoal(ctx, profile, goal, mode, mechanism, stride = 0.28, allowSprint = true) {
  const { position: pos, memory, tick } = ctx;
  const way = ctx.navigate(goal, mode);
  if (!way) {
    if (memory.idleMode !== mode) {
      memory.idleMode = mode;
      memory.idleSince = tick;
    } else if (tick - memory.idleSince >= 14) {
      if (goal.entityId != null && goal.type === 'item_display') {
        memory.skipLoot.set(goal.entityId, tick + 90);
      } else {
        memory.patrolIdx = ((memory.patrolIdx ?? 0) + 1) % 4;
        memory.roamTurns = (memory.roamTurns || 0) + 1;
      }
      memory.idleSince = tick;
    }
    return 0;
  }
  memory.idleMode = null;
  const yaw = way.angle * 180 / Math.PI - 90;
  pos.yaw = yaw;
  packets.positionLook(ctx.client, {
    ...pos,
    yaw,
    x: pos.x + stride * Math.cos(way.angle),
    z: pos.z + stride * Math.sin(way.angle),
  }, true);
  ctx.record('actionTypes', 'move');
  if (allowSprint && profile?.actions?.includes('sprint') && ctx.entityId != null) {
    const sprint = way.sprint !== false;
    packets.sprint(ctx.client, ctx.entityId, sprint);
    if (sprint && !memory.sprinting) ctx.record('actionTypes', 'sprint');
    memory.sprinting = sprint;
    if (way.jump && profile.actions.includes('jump')) {
      packets.input(ctx.client, { forward: true, sprint, jump: true });
      ctx.record('actionTypes', 'jump');
    }
  } else if (way.jump) {
    packets.input(ctx.client, { forward: true, jump: true });
  }
  ctx.record('mechanismPackets', mechanism);
  return 1;
}

function playFrostbiteConquest(ctx, profile) {
  const memory = ctx.memory;
  const tick = ctx.tick ?? 0;
  memory.toolReady ??= {};
  memory.skipLoot ??= new Map();
  memory.checkedTactical ??= new Map();

  for (const [id, until] of memory.skipLoot) {
    if (until <= tick || !ctx.entities.has(id)) memory.skipLoot.delete(id);
  }
  for (const [id, entry] of memory.checkedTactical) {
    if (entry.until <= tick || !ctx.entities.has(id)) memory.checkedTactical.delete(id);
  }

  // Two-stage freeze: 1.2s FROZEN_SOLID -> 2.8s FROST_CRAWL (with optional SPAWNFIRE_RETURN).
  if (ctx.inventory?.[5]?.name === 'ice') {
    memory.drawnAt = null;
    memory.drawingKey = null;
    memory.drawingSlot = null;
    memory.axeHeldSince = null;
    memory.frozenSince ??= tick;
    const warpSlot = findSlot(ctx, 'magma_cream');
    if (warpSlot >= 0 && tick >= (memory.warpReady ?? 0)) {
      selectSlot(ctx, warpSlot);
      runAfterMove(ctx, () => emitUseItem(ctx, 'team-rescue'));
      memory.warpReady = tick + 8;
      return 1;
    }
    if (tick - memory.frozenSince < 26) return 0;
    const { activeAllies } = scanEntities(ctx);
    const helper = activeAllies[0];
    if (helper && distanceTo(ctx, helper) <= 16 && planarDistance(ctx.position, helper) > 1.6) {
      return stepToGoal(ctx, profile, helper, 'conquest-crawl-' + helper.entityId, 'team-rescue', 0.06, false);
    }
    return 0;
  }
  memory.frozenSince = null;

  if (memory.drawingKey && ctx.hotbar?.[memory.drawingSlot]?.name !== memory.drawingKey) {
    memory.drawnAt = null;
    memory.drawingKey = null;
    memory.drawingSlot = null;
  }

  const axeSlot = findSlot(ctx, 'iron_axe');
  if (axeSlot >= 0 && ctx.heldSlot === axeSlot) memory.axeHeldSince ??= tick;
  else memory.axeHeldSince = null;
  const axeCharged = memory.axeHeldSince != null && tick - memory.axeHeldSince >= 24;

  const {
    openSites,
    previewSites,
    tacticalCrates,
    regularCrates,
    frozenAllies,
    activeEnemies,
    frozenEnemies,
    tacticalTargets,
  } = scanEntities(ctx);

  const ally = frozenAllies.find(a => !ctx.squad || ctx.squad.claim(`fc:rescue:${a.entityId}`, ctx.botId, 25, tick))
    || frozenAllies[0] || null;
  // Prefer enemies inside 14m highlight radius of an open site when available.
  const highlightEnemy = openSites.length
    ? activeEnemies.find(e => openSites.some(s => planarDistance(e, s) <= 14))
    : null;
  const enemy = highlightEnemy || activeEnemies[0] || null;
  const downedEnemy = frozenEnemies[0] || null;
  const sabotage = tacticalTargets[0] || null;

  // Continue and release an active bow / uncharged-crossbow draw.
  if (memory.drawnAt != null && memory.drawingKey != null) {
    selectSlot(ctx, memory.drawingSlot);
    const drawTarget = memory.drawingKey === 'crossbow'
      ? ally
      : (ally && distanceTo(ctx, ally) > 2.9 && distanceTo(ctx, ally) <= 30 ? ally : enemy);
    if (drawTarget) {
      const d = distanceTo(ctx, drawTarget);
      const lead = memory.drawingKey === 'bow' ? 1.15 + 0.0024 * d * d : 1.0;
      aimAtPoint(ctx, drawTarget, lead);
    }
    const chargeTicks = memory.drawingKey === 'crossbow' ? 30 : 14;
    if (tick - memory.drawnAt >= chargeTicks) {
      const key = memory.drawingKey;
      runAfterMove(ctx, () => {
        packets.releaseItem(ctx.client, ctx.nextSequence());
        if (key === 'crossbow') emitUseItem(ctx, 'team-item');
      });
      memory.toolReady[key] = tick + (key === 'bow' ? 25 : 18);
      memory.drawnAt = null;
      memory.drawingKey = null;
      memory.drawingSlot = null;
      return 1;
    }
    return drawTarget ? 1 : 0;
  }

  const onOpenSite = openSites.find(s => {
    const r = CORE_SITE_RE.test(s.text || '') ? 5.6 : 4.6;
    return planarDistance(ctx.position, s) <= r && Math.abs((s.y - 3.6) - ctx.position.y) <= 3.5;
  }) || null;

  const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);
  const coreSite = openSites.find(s => CORE_SITE_RE.test(s.text || '')) || null;
  const vacantSite = openSites.find(s => /\s空闲$/.test(s.text || '')) || null;
  let point = null;
  if (openSites.length > 0) {
    if (role !== 0 && coreSite) point = coreSite;
    else if (role === 0 && openSites.length > 1) point = openSites.find(s => s !== coreSite) || openSites[1];
    else if (vacantSite && distanceTo(ctx, vacantSite) <= distanceTo(ctx, openSites[0]) + 16) point = vacantSite;
    else point = openSites[0];
  } else if (previewSites.length > 0) {
    point = previewSites[0];
  }

  const hasFreeSlot = !ctx.hotbar?.[0] || !ctx.hotbar?.[1];
  const claimCrate = c => !ctx.squad || ctx.squad.claim(`fc:crate:${c.entityId}`, ctx.botId, 40, tick);
  const freeTactical = tacticalCrates.find(claimCrate) || null;
  const freeRegular = regularCrates.find(claimCrate) || null;
  // Allow sneaking over a nearby tactical crate (ICE_PICK / SPAWNFIRE) to swap when slots 0 & 1 are full.
  const wantsTacticalSwap = !hasFreeSlot && freeTactical && distanceTo(ctx, freeTactical) < 5
    && findSlot(ctx, 'iron_axe') < 0 && findSlot(ctx, 'campfire') < 0;
  if (wantsTacticalSwap && typeof ctx.client?.holdSneak === 'function') ctx.client.holdSneak();
  const tacticalLoot = (hasFreeSlot || wantsTacticalSwap) && freeTactical
    && distanceTo(ctx, freeTactical) < (role === 0 ? 40 : 24) ? freeTactical : null;
  const regularLoot = hasFreeSlot && freeRegular
    && distanceTo(ctx, freeRegular) < (role === 0 ? 36 : 20) ? freeRegular : null;
  const loot = tacticalLoot || regularLoot;

  // 1. Immediate melee rescue of a frozen teammate in reach.
  if (ally && distanceTo(ctx, ally) <= 2.9) {
    aimAtPoint(ctx, ally, 1.1);
    runAfterMove(ctx, () => {
      packets.attack(ctx.client, ally.entityId);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'team-rescue');
    }, ally);
    return 1;
  }

  // 2. Ranged / tactical kit items across Slot 0 and Slot 1.
  const crossbowSlot = findSlot(ctx, 'crossbow');
  if (crossbowSlot >= 0 && ally && distanceTo(ctx, ally) <= 24
      && tick >= (memory.toolReady.crossbow ?? 0)) {
    selectSlot(ctx, crossbowSlot);
    aimAtPoint(ctx, ally, 1.0);
    if (isChargedCrossbow(ctx.hotbar[crossbowSlot])) {
      runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
      memory.toolReady.crossbow = tick + 18;
    } else {
      runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
      memory.drawnAt = tick;
      memory.drawingKey = 'crossbow';
      memory.drawingSlot = crossbowSlot;
    }
    return 1;
  }

  const snowSlot = findSlot(ctx, 'snow_block');
  if (snowSlot >= 0 && onOpenSite && tick >= (memory.toolReady.snow_block ?? 0)) {
    selectSlot(ctx, snowSlot);
    runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
    memory.toolReady.snow_block = tick + 20;
    return 1;
  }

  const bowSlot = findSlot(ctx, 'bow');
  const bowTarget = ally && distanceTo(ctx, ally) > 2.9 && distanceTo(ctx, ally) <= 30
    ? ally
    : enemy && distanceTo(ctx, enemy) <= 30 ? enemy : null;
  if (bowSlot >= 0 && bowTarget && tick >= (memory.toolReady.bow ?? 0)) {
    const d = distanceTo(ctx, bowTarget);
    selectSlot(ctx, bowSlot);
    aimAtPoint(ctx, bowTarget, 1.15 + 0.0024 * d * d);
    runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
    memory.drawnAt = tick;
    memory.drawingKey = 'bow';
    memory.drawingSlot = bowSlot;
    return 1;
  }

  const snowballSlot = findSlot(ctx, 'snowball');
  if (snowballSlot >= 0 && enemy && distanceTo(ctx, enemy) <= 18
      && tick >= (memory.toolReady.snowball ?? 0)) {
    const d = distanceTo(ctx, enemy);
    selectSlot(ctx, snowballSlot);
    aimAtPoint(ctx, enemy, 0.9 + 0.007 * d * d);
    runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
    memory.toolReady.snowball = tick + 14;
    return 1;
  }

  const avalancheSlot = findSlot(ctx, 'prismarine_crystals');
  if (avalancheSlot >= 0 && enemy && distanceTo(ctx, enemy) <= 18
      && tick >= (memory.toolReady.prismarine_crystals ?? 0)) {
    const d = distanceTo(ctx, enemy);
    selectSlot(ctx, avalancheSlot);
    aimAtPoint(ctx, enemy, 0.55 + 0.006 * d * d);
    runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
    memory.toolReady.prismarine_crystals = tick + 14;
    return 1;
  }

  const campfireSlot = findSlot(ctx, 'campfire');
  if (campfireSlot >= 0 && tick >= (memory.toolReady.campfire ?? 0)
      && canPlaceSpawnfire(ctx, [...openSites, ...previewSites])) {
    selectSlot(ctx, campfireSlot);
    runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
    memory.toolReady.campfire = tick + 36;
    return 1;
  }

  // Legacy 1.0 supply compatibility so older fixtures still function cleanly.
  const legacySlot = Array.isArray(ctx.hotbar)
    ? [0, 1].find(i => ['echo_shard', 'glow_ink_sac', 'sugar', 'ender_chest', 'blaze_rod', 'armor_stand'].includes(ctx.hotbar[i]?.name)) ?? -1
    : -1;
  if (legacySlot >= 0) {
    const legacy = ctx.hotbar[legacySlot].name;
    const legacyOk = ['glow_ink_sac', 'sugar', 'ender_chest'].includes(legacy)
      || (legacy === 'echo_shard' && ally && distanceTo(ctx, ally) <= 16)
      || ((legacy === 'blaze_rod' || legacy === 'armor_stand') && enemy && distanceTo(ctx, enemy) < 9.5);
    if (legacyOk && tick >= (memory.toolReady[legacy] ?? 0)) {
      selectSlot(ctx, legacySlot);
      if (legacy === 'echo_shard' && ally) aimAtPoint(ctx, ally, 1.0);
      else if (enemy) aimAtPoint(ctx, enemy, 1.0);
      runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
      memory.toolReady[legacy] = tick + 18;
      return 1;
    }
  }

  // Keep ICE_PICK selected while closing in so its 1.2s hold-to-charge stays ready.
  if (axeSlot >= 0 && ctx.heldSlot !== axeSlot) selectSlot(ctx, axeSlot);

  // 3. Charged ICE_PICK shatter against a frozen/crawling enemy in reach.
  if (axeCharged && downedEnemy && distanceTo(ctx, downedEnemy) <= 2.9) {
    selectSlot(ctx, axeSlot);
    aimAtPoint(ctx, downedEnemy, 1.0);
    runAfterMove(ctx, () => {
      packets.attack(ctx.client, downedEnemy.entityId);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'freeze-cycle');
    }, downedEnemy);
    memory.axeHeldSince = null;
    memory.meleeReady = tick + 16;
    return 1;
  }

  // 4. Sabotage enemy deployed snowmen & spawnfire hitboxes in reach.
  if (sabotage && distanceTo(ctx, sabotage) <= 2.9) {
    const height = sabotage.type === 'interaction' ? 0.55 : 1.05;
    aimAtPoint(ctx, sabotage, height);
    const prev = memory.checkedTactical.get(sabotage.entityId)?.hits ?? 0;
    const maxHits = sabotage.type === 'interaction' ? 2 : 1;
    memory.checkedTactical.set(sabotage.entityId, {
      hits: prev + 1,
      until: tick + (prev + 1 >= maxHits ? 180 : 12),
    });
    runAfterMove(ctx, () => {
      packets.attack(ctx.client, sabotage.entityId);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'capture-point');
    }, sabotage.type === 'interaction' ? sabotage : undefined);
    return 1;
  }

  // 5. Melee freeze against an active enemy in reach (16-tick melee rhythm).
  if (enemy && distanceTo(ctx, enemy) <= 2.9 && tick >= (memory.meleeReady ?? 0)) {
    if (axeSlot >= 0) selectSlot(ctx, axeSlot);
    else if (ctx.heldSlot !== 0) selectSlot(ctx, 0);
    aimAtPoint(ctx, enemy, 1.15);
    runAfterMove(ctx, () => {
      packets.attack(ctx.client, enemy.entityId);
      ctx.record('actionTypes', 'attack');
      ctx.record('mechanismPackets', 'freeze-cycle');
      memory.meleeReady = tick + 16;
    }, enemy);
    return 1;
  }

  // 6. Choose movement objective and mobility boosts (SPEED / ICE_CLAW).
  const target = ally && distanceTo(ctx, ally) < 14 ? ally
    : axeCharged && downedEnemy && distanceTo(ctx, downedEnemy) < 8 ? downedEnemy
    : sabotage && distanceTo(ctx, sabotage) < 6.5 ? sabotage
    : enemy && distanceTo(ctx, enemy) < (onOpenSite ? 5.5 : 8.5) ? enemy
    : loot ? loot
    : point;

  if (target) {
    const isPoint = target === point;
    const isLoot = target === loot;
    const goal = {
      ...target,
      x: target.x,
      y: isPoint ? target.y - 3.6 : isLoot ? Math.round(target.y - 1.0) : target.y,
      z: target.z,
    };
    const pDist = planarDistance(ctx.position, goal);

    // Mobility tools when rotating over open ground (> 10m).
    const featherSlot = findSlot(ctx, 'feather');
    if (featherSlot >= 0 && pDist > 12 && tick >= (memory.toolReady.feather ?? 0)) {
      selectSlot(ctx, featherSlot);
      runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
      memory.toolReady.feather = tick + 24;
      return 1;
    }

    const clawSlot = findSlot(ctx, 'prismarine_shard');
    if (clawSlot >= 0 && pDist > 9 && tick >= (memory.toolReady.prismarine_shard ?? 0)) {
      const way = ctx.navigate(goal, 'conquest-' + target.entityId);
      if (way && !way.jump) {
        const yaw = way.angle * 180 / Math.PI - 90;
        ctx.position.yaw = yaw;
        ctx.position.pitch = 0;
        packets.look(ctx.client, yaw, 0, true);
        ctx.record('actionTypes', 'look');
        selectSlot(ctx, clawSlot);
        runAfterMove(ctx, () => emitUseItem(ctx, 'team-item'));
        memory.toolReady.prismarine_shard = tick + 18;
        return 1;
      }
    }

    // Active strafe inside an open Hardpoint ring to hold dwell votes while staying mobile.
    if (isPoint && openSites.includes(point) && pDist <= 3.0) {
      const orbitAngle = (ctx.index ?? 0) * (Math.PI / 2) + tick * 0.08;
      const orbitRadius = CORE_SITE_RE.test(point.text || '') ? 2.6 : 2.1;
      const orbitGoal = {
        x: goal.x + orbitRadius * Math.cos(orbitAngle),
        y: goal.y,
        z: goal.z + orbitRadius * Math.sin(orbitAngle),
      };
      if (enemy && distanceTo(ctx, enemy) <= 24) aimAtPoint(ctx, enemy, 1.15);
      return stepToGoal(ctx, profile, orbitGoal, 'conquest-hold-' + point.entityId, 'capture-point', 0.2, false);
    }

    const stopRadius = isLoot ? 0.65 : isPoint ? 2.2 : 1.8;
    if (pDist > stopRadius) {
      const mechanism = isLoot ? 'supply-run'
        : target === ally ? 'team-rescue'
        : (target === enemy || target === downedEnemy) ? 'freeze-cycle'
        : 'capture-point';
      return stepToGoal(ctx, profile, goal, 'conquest-' + target.entityId, mechanism);
    }
  }

  // 7. Large-venue patrol fallback when all Hardpoint TextDisplays are outside entity tracking range.
  const patrol = nextPatrolGoal(ctx);
  return stepToGoal(ctx, profile, patrol, patrol.mode, 'capture-point');
}

module.exports = {
  playFrostbiteConquest,
  OPEN_SITE_RE,
  PREVIEW_SITE_RE,
  CORE_SITE_RE,
};
