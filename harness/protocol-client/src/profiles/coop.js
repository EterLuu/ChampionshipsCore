const { Vec3 } = require('vec3');
const packets = require('../packets');
const { visibleFace } = require('../mining');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const { readyJoint, grayTargets } = require('./verification-joint');
const {
  distanceTo,
  aimAt,
  selectSlot,
  findHotbar,
  safeWindowClick,
  moveToward,
} = require('../squad/tactics');

// ---------------------------------------------------------------------------
// 16. I Am Not A Robot: Full 5-stage state machine without SuiteObserver!
//     Stage 0 ENTRY -> Stage 1 WAREHOUSE (chest clues via SquadBlackboard +
//     WAREHOUSE_PICK + 4 barrels) -> Stage 2 SLIDER (partner opposite-wall
//     BlockDisplay X relay via SquadBlackboard + TRIPWIRE_HOOK submit) ->
//     Stage 3 JOINT (carve GRAY_CONCRETE + repair + RED_CONCRETE piston button)
//     -> Stage 4 SPRINT (z >= 100).
// ---------------------------------------------------------------------------

function robotLaneOrigin(pos) {
  return new Vec3(Math.round(pos.x / 256) * 256, 80, 0);
}

function playRobotEntry(ctx, lane) {
  // Stage 0 ENTRY: advance along +Z toward z = -8 finish pad on personal skyway lane.
  const feet = ctx.client.player.pos;
  const relX = feet.x - lane.x;
  const slot = Math.max(0, Math.min(3, Math.round((relX + 6) / 10)));
  const laneCenterX = lane.x - 6 + 10 * slot + 0.5;
  const goal = { x: laneCenterX, y: feet.y, z: Math.min(lane.z - 8, feet.z + 10) };
  moveToward(ctx, goal, 'robot-entry', 'joint-excavation', { stride: 0.27, sprint: true });
  return 1;
}

function playRobotWarehouse(ctx, lane) {
  const world = ctx.client;
  const feet = world.player.pos;
  const tick = ctx.tick ?? 0;
  const relX = feet.x - lane.x;
  const isReader = relX < -3 || relX > 21;

  // Console reader (Slot 0 at x=-8, Slot 3 at x=26): read clue chest at (chestX, 2, 5)
  // and publish 4 clues (slots 10, 12, 14, 16) onto SquadBlackboard.
  if (isReader) {
    const chestPos = lane.offset(relX < 0 ? -8 : 26, 2, 5);
    if (ctx.window?.items) {
      const clueSlots = [10, 12, 14, 16];
      const extracted = clueSlots.map(s => ctx.window.items[s]);
      const isCountChest = extracted.every(s => !s || s.name === 'white_concrete');
      extracted.forEach((stack, i) => {
        if (!stack) return;
        ctx.squad?.publishCallout('robot:warehouse',
          isCountChest ? `count:${i}` : `mat:${i}`,
          isCountChest ? stack.itemCount : stack.name,
          ctx.botId, tick, 6000);
      });
      packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
      ctx.closeWindow?.();
      ctx.memory.warehouseRead = true;
      return 1;
    }
    if (!ctx.memory.warehouseRead) {
      if (distanceTo(ctx, chestPos.offset(0.5, 0.5, 0.5)) <= 3.8) {
        const face = visibleFace(world, feet.offset(0, 1.62, 0), chestPos, 4.2);
        if (face) {
          aimAt(ctx, face.point, 0);
          packets.interactBlock(ctx.client, chestPos, ctx.nextSequence(), face.face);
          ctx.record('actionTypes', 'block-interact');
          ctx.record('mechanismPackets', 'joint-excavation');
          return 1;
        }
      }
      moveToward(ctx, chestPos.offset(0.5, 0, 0.5), 'robot-wh-chest', 'joint-excavation', { stride: 0.25, sprint: false });
      return 1;
    }
    return 0;
  }

  // Miners (Slots 1 & 2): combine clues from SquadBlackboard, mine shelves with WAREHOUSE_PICK,
  // and deposit exact counts into barrels at (15 - 4*i, 1, 12).
  if (!ctx.squad) return 0;
  for (let i = 0; i < 4; i++) {
    const mat = ctx.squad.getCallout('robot:warehouse', `mat:${i}`, tick);
    const count = ctx.squad.getCallout('robot:warehouse', `count:${i}`, tick);
    const done = ctx.squad.getCallout('robot:warehouse', `done:${i}`, tick);
    if (!mat || !count || done) continue;
    if (!ctx.squad.claim(`robot:wh:digit:${i}`, ctx.botId, 160, tick)) continue;

    const have = Object.values(ctx.inventory || {})
      .filter(s => s?.name === mat)
      .reduce((n, s) => n + (s.itemCount || 0), 0);

    const barrelPos = lane.offset(15 - 4 * i, 1, 12);
    if (have >= count) {
      if (ctx.window?.items) {
        const top = ctx.window.items.length - 36;
        let invSlot = -1;
        for (let s = 9; s <= 44; s++) {
          if (ctx.inventory[s]?.name === mat) { invSlot = s; break; }
        }
        if (invSlot >= 0 && safeWindowClick(ctx, top + (invSlot - 9), 0, 1)) {
          ctx.squad.publishCallout('robot:warehouse', `done:${i}`, true, ctx.botId, tick, 6000);
          packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
          ctx.closeWindow?.();
          return 1;
        }
        return 1;
      }
      if (distanceTo(ctx, barrelPos.offset(0.5, 0.5, 0.5)) <= 3.8) {
        const face = visibleFace(world, feet.offset(0, 1.62, 0), barrelPos, 4.2);
        if (face) {
          aimAt(ctx, face.point, 0);
          packets.interactBlock(ctx.client, barrelPos, ctx.nextSequence(), face.face);
          ctx.record('actionTypes', 'block-interact');
          return 1;
        }
      }
      moveToward(ctx, barrelPos.offset(0.5, 0, 0.5), `robot-wh-barrel-${i}`, 'joint-excavation', { stride: 0.25, sprint: false });
      return 1;
    }

    // Locate shelf block matching `mat` at y=1,3, z=-1,1,7,9, x=-1..19.
    let shelf = null;
    for (const z of [-1, 1, 7, 9]) {
      for (const y of [1, 3]) {
        for (let x = -1; x <= 19; x++) {
          const p = lane.offset(x, y, z);
          if (world.getBlock(p)?.name === mat) { shelf = p; break; }
        }
        if (shelf) break;
      }
      if (shelf) break;
    }
    if (shelf) {
      if (ctx.pickaxe?.start(shelf, 'WAREHOUSE', lane)) {
        const act = ctx.pickaxe.tick(ctx.position);
        if (act) {
          ctx.record('actionTypes', act);
          if (act === 'block-dig') ctx.record('mechanismPackets', 'joint-excavation');
          return 1;
        }
      }
      moveToward(ctx, shelf.offset(0.5, 0, 0.5), `robot-wh-mine-${mat}`, 'joint-excavation', { stride: 0.25, sprint: false });
      return 1;
    }
  }
  return 0;
}

function playRobotSlider(ctx, lane) {
  const tick = ctx.tick ?? 0;
  const feet = ctx.client.player.pos;

  // 1. Observe opposite-wall puzzle notch BlockDisplays (hidden from their own holder, visible to us!)
  //    and publish their X coordinate onto SquadBlackboard so our partner can align cleanly!
  if (ctx.squad) {
    for (const e of ctx.entities?.values() || []) {
      if (e.type !== 'block_display') continue;
      // Publish observed display X grouped by z-band (north vs south wall).
      const wall = e.z - lane.z < 30 ? 'north' : 'south';
      ctx.squad.publishCallout('robot:slider', `notch:${wall}`, e.x, ctx.botId, tick, 60);
    }
  }

  // 2. If holding TRIPWIRE_HOOK (SLIDER_HANDLE), slide along X to partner-reported notch X and right-click!
  const hookSlot = findHotbar(ctx, i => i.name === 'tripwire_hook');
  if (hookSlot >= 0) {
    selectSlot(ctx, hookSlot);
    const myWall = (feet.z - lane.z) < 30 ? 'north' : 'south';
    const targetX = ctx.squad?.getCallout('robot:slider', `notch:${myWall}`, tick);
    if (Number.isFinite(targetX)) {
      const dx = targetX - feet.x;
      if (Math.abs(dx) <= 0.35 && tick >= (ctx.memory.sliderSubmitReady ?? 0)) {
        packets.useItem(ctx.client, ctx.nextSequence(), 0, { x: ctx.position.yaw, y: ctx.position.pitch });
        ctx.record('actionTypes', 'use-item');
        ctx.record('mechanismPackets', 'joint-excavation');
        ctx.memory.sliderSubmitReady = tick + 45;
        return 1;
      }
      moveToward(ctx, { x: targetX, y: feet.y, z: feet.z }, 'robot-slide', 'joint-excavation', { stride: 0.16, sprint: false });
      return 1;
    }
  }
  return 0;
}

function playRobotJoint(ctx, profile, lane) {
  const world = ctx.client;
  const feet = world?.player?.pos;
  const tick = ctx.tick ?? 0;

  // 1. Excavate overlapping gray_concrete using existing VerificationPickaxe.
  const action = ctx.pickaxe?.workJoint(ctx.position, ctx.index, tick);
  if (action) {
    ctx.record('actionTypes', action);
    if (action === 'block-dig') ctx.record('mechanismPackets', profile.mechanism);
    return 1;
  }

  // 2. Once all overlapping gray blocks are excavated (pending === 0), walk to and
  //    right-click the 3x3 RED_CONCRETE hydraulic test button at (8..10, 1..3, 55)!
  if (feet && typeof world.getBlock === 'function') {
    const board = readyJoint(ctx.entities, feet);
    const origin = board?.origin || lane;
    const pending = grayTargets(world, origin, feet, ctx.index ?? 0);
    if (pending.length === 0 && tick >= (ctx.memory.jointButtonReady ?? 0)) {
      const btn = origin.offset(9, 2, 55);
      if (world.getBlock(btn)?.name === 'red_concrete') {
        if (!ctx.squad || ctx.squad.claim(`robot:joint-btn:${board?.round || 'r'}`, ctx.botId, 40, tick)) {
          if (distanceTo(ctx, btn.offset(0.5, 0.5, 0.5)) <= 4.2) {
            const face = visibleFace(world, feet.offset(0, 1.62, 0), btn, 4.5);
            if (face) {
              aimAt(ctx, face.point, 0);
              packets.interactBlock(ctx.client, btn, ctx.nextSequence(), face.face);
              ctx.record('actionTypes', 'block-interact');
              ctx.record('mechanismPackets', profile.mechanism);
              ctx.memory.jointButtonReady = tick + 60;
              return 1;
            }
          }
          moveToward(ctx, origin.offset(9.5, 1, 53.5), 'robot-joint-btn', profile.mechanism, { stride: 0.25, sprint: false });
          return 1;
        }
      }
    }
  }
  return 0;
}

function playIAmNotARobot(ctx, profile) {
  if (!hasCapability(ctx, CAPABILITIES.BREAK_BLOCK)) return 0;
  // Always honor active JointPlaza excavation first (works for both live stage 3 and synthetic scenario tests).
  const jointAction = ctx.pickaxe?.workJoint(ctx.position, ctx.index, ctx.tick);
  if (jointAction) {
    ctx.record('actionTypes', jointAction);
    if (jointAction === 'block-dig') ctx.record('mechanismPackets', profile.mechanism);
    return 1;
  }
  const world = ctx.client;
  const feet = world?.player?.pos;
  if (!feet) return 0;

  const lane = robotLaneOrigin(feet);
  const relZ = feet.z - lane.z;

  // Stage 4 SPRINT: dash across finish line at z >= 100.
  if (relZ >= 82 && relZ < 105) {
    moveToward(ctx, lane.offset(9.5, 1, 104), 'robot-sprint', profile.mechanism, { stride: 0.3, sprint: true });
    return 1;
  }
  // Stage 3 JOINT button press once all gray blocks are cleared: z in [39, 82).
  if (relZ >= 39 && relZ < 82) {
    return playRobotJoint(ctx, profile, lane);
  }
  // Stage 2 SLIDER: z in [16, 39).
  if (relZ >= 16 && relZ < 39) {
    return playRobotSlider(ctx, lane);
  }
  // Stage 1 WAREHOUSE: z in [-5, 16).
  if (relZ >= -5 && relZ < 16) {
    return playRobotWarehouse(ctx, lane);
  }
  // Stage 0 ENTRY: z < -5.
  return playRobotEntry(ctx, lane);
}

// ---------------------------------------------------------------------------
// 17. Build Mart: 7x7x7 blueprint diff + TextDisplay material checklist +
//     consolidated SquadBlackboard Hub shopping list + NETHER_PORTAL transit
//     + Base flight / Hub Elytra + exact tool harvest + bottom-up placement
//     + submit button (double-click Golden ONLY when diff === 0).
// ---------------------------------------------------------------------------

function selectHarvestTool(ctx, blockName) {
  const name = String(blockName || '').toLowerCase();
  if (/leaves|wool|vine|cobweb|carpet/.test(name)) {
    const s = findHotbar(ctx, i => i.name === 'shears');
    if (s >= 0) return selectSlot(ctx, s);
  }
  if (/wood|log|planks|slab|stairs|fence|door|trapdoor|barrel|chest|bookshelf/.test(name) && !/stone|brick|quartz|copper|iron|prismarine/.test(name)) {
    const s = findHotbar(ctx, i => i.name.endsWith('_axe'));
    if (s >= 0) return selectSlot(ctx, s);
  }
  if (/dirt|grass|sand|gravel|clay|snow|soul_|mud|concrete_powder/.test(name)) {
    const s = findHotbar(ctx, i => i.name.endsWith('_shovel'));
    if (s >= 0) return selectSlot(ctx, s);
  }
  // Prefer Silk Touch pickaxe (slot 1) over Fortune (slot 0) for glass/stone/ice/ore.
  const pickSlot = /glass|ice|stone$|deepslate$|ore$|bookshelf/.test(name) ? 1 : 0;
  if (ctx.hotbar?.[pickSlot]?.name?.endsWith('_pickaxe')) return selectSlot(ctx, pickSlot);
  const anyPick = findHotbar(ctx, i => i.name.endsWith('_pickaxe'));
  return anyPick >= 0 ? selectSlot(ctx, anyPick) : false;
}

function findNearbyPortal(world, center, radius = 24) {
  if (!world || typeof world.getBlock !== 'function') return null;
  const x0 = Math.floor(center.x), y0 = Math.floor(center.y), z0 = Math.floor(center.z);
  for (let r = 1; r <= radius; r += 2) {
    for (let dx = -r; dx <= r; dx += 2) {
      for (let dz = -r; dz <= r; dz += 2) {
        for (let dy = -2; dy <= 3; dy++) {
          const pos = new Vec3(x0 + dx, y0 + dy, z0 + dz);
          if (world.getBlock(pos)?.name === 'nether_portal') return pos;
        }
      }
    }
  }
  return null;
}

function parseMaterialChecklist(entities, nearPos) {
  const needs = new Map();
  for (const e of entities?.values() || []) {
    if (e.type !== 'text_display' || !e.text) continue;
    if (nearPos && Math.hypot(e.x - nearPos.x, e.z - nearPos.z) > 12) continue;
    for (const line of String(e.text).split('\n')) {
      const m = line.match(/([a-z0-9_]+)\s*[×x:]\s*(\d+)/i);
      if (m) needs.set(m[1].toLowerCase(), (needs.get(m[1].toLowerCase()) || 0) + Number(m[2]));
    }
  }
  return needs;
}

function playBuildMart(ctx, profile) {
  const tick = ctx.tick ?? 0;
  const world = ctx.client;
  const canMutate = hasCapability(ctx, CAPABILITIES.BREAK_BLOCK) && hasCapability(ctx, CAPABILITIES.PLACE_BLOCK);

  // Full live-world BuildMart loop when real chunks + build kit (diamond_pickaxe) are loaded.
  if (canMutate && world?.player && typeof world.getBlock === 'function' && findHotbar(ctx, i => i.name === 'diamond_pickaxe') >= 0) {
    const feet = world.player.pos;
    const inBase = world.flying === true || ctx.memory.inBase === true;
    const role = ctx.squad ? ctx.squad.activeRoleIndex(ctx.botId).role : ((ctx.index ?? 0) % 4);

    // Publish parsed material checklist near base submit buttons to SquadBlackboard.
    if (inBase) {
      const checklist = parseMaterialChecklist(ctx.entities, feet);
      for (const [mat, qty] of checklist) {
        const have = Object.values(ctx.inventory || {})
          .filter(s => s?.name === mat)
          .reduce((n, s) => n + (s.itemCount || 0), 0);
        if (have < qty) {
          ctx.squad?.publishCallout('buildmart:shop', mat, qty - have, ctx.botId, tick, 400);
        }
      }
    }

    // Hub Floater (role 3) or builder needing materials: transit NETHER_PORTAL to Hub and harvest needed blocks.
    const shopping = ctx.squad ? ctx.squad.getCallouts('buildmart:shop', tick) : new Map();
    if (role === 3 && shopping.size > 0 && inBase) {
      const portal = findNearbyPortal(world, feet, 24);
      if (portal) {
        moveToward(ctx, portal.offset(0.5, 0, 0.5), 'bm-portal-hub', 'collect-place-submit', { stride: 0.28, sprint: true });
        return 1;
      }
    }

    // In Hub (!inBase): harvest any matching block from consolidated shopping list, then return via portal.
    if (!inBase && shopping.size > 0) {
      const wantedNames = new Set(shopping.keys());
      const x0 = Math.floor(feet.x), y0 = Math.floor(feet.y), z0 = Math.floor(feet.z);
      for (let dx = -12; dx <= 12; dx++) {
        for (let dz = -12; dz <= 12; dz++) {
          for (let dy = -1; dy <= 3; dy++) {
            const pos = new Vec3(x0 + dx, y0 + dy, z0 + dz);
            const b = world.getBlock(pos);
            if (b && wantedNames.has(b.name)) {
              if (distanceTo(ctx, pos.offset(0.5, 0.5, 0.5)) <= 4.0) {
                selectHarvestTool(ctx, b.name);
                const face = visibleFace(world, feet.offset(0, 1.62, 0), pos, 4.2);
                if (face) {
                  aimAt(ctx, face.point, 0);
                  packets.dig(ctx.client, pos, ctx.nextSequence(), face.face, 0);
                  packets.dig(ctx.client, pos, ctx.nextSequence(), face.face, 3);
                  ctx.record('actionTypes', 'block-dig');
                  ctx.record('mechanismPackets', 'collect-place-submit');
                  return 1;
                }
              }
              moveToward(ctx, pos.offset(0.5, 0, 0.5), `bm-mine-${b.name}`, 'collect-place-submit', { stride: 0.28, sprint: true });
              return 1;
            }
          }
        }
      }
    }
  }

  // Fallback for synthetic / block_change-only test fixtures (preserves exact profiles.test.js contract).
  const blocks = Array.isArray(ctx.recentBlocks) ? ctx.recentBlocks : [];
  let target = null, bestDistance = Infinity;
  for (const b of blocks) {
    if (![b.x, b.y, b.z].every(Number.isFinite)) continue;
    const d = distanceTo(ctx, b);
    if (d <= 4.5 && d < bestDistance) { target = b; bestDistance = d; }
  }
  if (!target && ctx.targetBlock && [ctx.targetBlock.x, ctx.targetBlock.y, ctx.targetBlock.z].every(Number.isInteger)) {
    target = ctx.targetBlock;
  }
  if (canMutate && target) {
    if ((ctx.step || 0) % 2 === 0) {
      packets.dig(ctx.client, target, ctx.nextSequence());
      ctx.record('actionTypes', 'block-dig');
    } else {
      packets.place(ctx.client, target, ctx.nextSequence());
      ctx.record('actionTypes', 'block-place');
    }
    ctx.record('mechanismPackets', 'collect-place-submit');
    return 1;
  }

  const base = ctx.origin || ctx.position;
  const phaseStep = (ctx.step || 0) % 80;
  ctx.position.x = base.x + (phaseStep < 40 ? phaseStep : 80 - phaseStep) * (profile.stride || 0.06);
  packets.position(ctx.client, ctx.position, false);
  ctx.record('actionTypes', 'move');
  ctx.record('mechanismPackets', 'collect-place-submit');
  if (profile.actions.includes('look') && (ctx.step || 0) % 4 === 0) {
    const yaw = (ctx.position.yaw || 0) + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 3);
    ctx.position.yaw = yaw;
    packets.look(ctx.client, yaw, ctx.position.pitch || 0, true);
    ctx.record('actionTypes', 'look');
  }
  return 1;
}

module.exports = {
  playIAmNotARobot,
  playBuildMart,
  robotLaneOrigin,
  selectHarvestTool,
};
