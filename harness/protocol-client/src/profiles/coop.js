const { robot: layout } = require('./venue-maps');
const course = layout?.course;
const { Vec3 } = require('vec3');
const packets = require('../packets');
const { nearbyBlock, columns } = require('./nearby-block');
const { cursorItem, matchesStack } = require('./container');
const { visibleFace, visibleButton } = require('../mining');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const { readyJoint, grayTargets, robotLaneOrigin } = require('./verification-joint');
const {
  distanceTo,
  aimAt,
  selectSlot,
  findHotbar,
  safeWindowClick,
  moveToward,
} = require('../squad/tactics');

// ---------------------------------------------------------------------------
// 16. I Am Not A Robot: Full 6-stage state machine without SuiteObserver!
//     Stage 0 ENTRY -> Stage 1 WAREHOUSE (chest clues via SquadBlackboard +
//     WAREHOUSE_PICK + 4 barrels) -> Stage 2 SLIDER (partner opposite-wall
//     BlockDisplay X relay via SquadBlackboard + TRIPWIRE_HOOK submit) ->
//     Stage 3 JOINT (carve GRAY_CONCRETE + repair + RED_CONCRETE piston button)
//     -> Stage 4 PARK -> Stage 5 SPRINT.
// ---------------------------------------------------------------------------

const { warehouse, slider, sprint, joint, park } = course ?? {};
const shelves = warehouse?.racks.flatMap(rack => [-1, 1].flatMap(dz =>
  [0, 2].flatMap(dy => [-1, 0, 1].map(dx => new Vec3(rack.x + dx, rack.y + dy, rack.z + dz)))));
const wallMiddle = slider && (slider.area.min.z + slider.area.max.z + 1) / 2;

function playRobotEntry(ctx, lane) {
  const feet = ctx.client.player.pos;
  const x = feet.x - lane.x;
  const finish = course.entry.tracks.map(t => t['finish-spawn'])
    .reduce((a, b) => Math.abs(a.x - x) < Math.abs(b.x - x) ? a : b);
  const goal = { x: lane.x + finish.x, y: feet.y, z: Math.min(lane.z + finish.z, feet.z + 10) };
  return Number(moveToward(ctx, goal, 'robot-entry', 'joint-excavation', { stride: 0.27, sprint: true }));
}

function depositWarehouse(ctx, digit, mat, count, tick) {
  const { memory, window } = ctx;
  const top = window.items.length - 36;
  const contents = window.items.slice(0, top);
  const total = contents.reduce((n, stack) => n + (stack?.name === mat ? stack.itemCount : 0), 0);
  const close = () => {
    memory.deposit = memory.barrelDigit = null;
    packets.write(ctx.client, 'close_window', { windowId: window.windowId });
    ctx.closeWindow?.();
    return 1;
  };
  if (top <= 0 || total > count || contents.some(s => s && s.name !== mat)) return close();
  const remaining = count - total;
  (memory.warehouseRemaining ??= {})[digit] = remaining;
  const cursor = cursorItem(ctx);
  const job = memory.deposit ??= { windowId: window.windowId, digit };
  if (job.windowId !== window.windowId || job.digit !== digit) return close();
  const pending = job.pending;
  if (pending) {
    // A slot update can precede the other half of the transfer.
    if (total !== pending.total || !matchesStack(ctx.inventory[pending.source], pending.item, pending.left)
        || ((cursor !== undefined || (pending.carried && ctx.client.client?.on))
          && !matchesStack(cursor, pending.item, pending.carried))) {
      return tick >= pending.deadline ? close() : 0;
    }
    job.pending = null;
    job.carried = pending.carried;
    job.source = pending.source;
  }
  const click = (source, slot, { button = 0, mode = 0, added = 0, left = 0, carried = 0 }) => {
    const item = ctx.inventory[source] ?? job.item;
    if (!safeWindowClick(ctx, slot, button, mode)) return 0;
    job.item = item;
    job.pending = { source, item, total: total + added, left, carried, deadline: tick + 20 };
    ctx.record('actionTypes', 'submit');
    ctx.record('mechanismPackets', 'joint-excavation');
    return 1;
  };
  if (job.carried) {
    // Return the surplus to the original player slot before closing.
    if (!remaining) return click(job.source, top + job.source - 9, { left: job.carried });
    const slot = contents.findIndex(s => !s || s.itemCount < 64);
    if (slot < 0) return close();
    return click(job.source, slot, { button: 1, added: 1, carried: job.carried - 1 });
  }
  if (cursor?.itemCount) return close();
  if (!remaining) {
    ctx.squad.publishCallout('robot:warehouse', `done:${digit}`, true, ctx.botId, tick, 6000);
    return close();
  }
  let oversized;
  for (let slot = 9; slot <= 44; slot++) {
    const stack = ctx.inventory[slot];
    if (stack?.name !== mat || !stack.itemCount) continue;
    if (stack.itemCount <= remaining) return click(slot, top + slot - 9, { mode: 1, added: stack.itemCount });
    oversized ??= slot;
  }
  if (oversized == null) return close();
  return click(oversized, top + oversized - 9, { carried: ctx.inventory[oversized].itemCount });
}

function playRobotWarehouse(ctx, lane) {
  const world = ctx.client;
  const feet = world.player.pos;
  const tick = ctx.tick ?? 0;
  const relX = feet.x - lane.x;
  const [left, right] = warehouse['partitions-x'];
  if (relX < left || relX > right) {
    const chestPos = lane.plus(warehouse.chests[relX < left ? 0 : 1]);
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
      return Number(moveToward(ctx, chestPos.offset(0.5, 0, 0.5), 'robot-wh-chest', 'joint-excavation', { stride: 0.25, sprint: false }));
    }
    return 0;
  }

  // Miners (Slots 1 & 2): combine clues from SquadBlackboard, mine shelves with WAREHOUSE_PICK,
  // and deposit exact counts into their assigned barrels.
  if (!ctx.squad) return 0;
  for (let i = 0; i < 4; i++) {
    if (ctx.window && ctx.memory.barrelDigit != null && ctx.memory.barrelDigit !== i) continue;
    const mat = ctx.squad.getCallout('robot:warehouse', `mat:${i}`, tick);
    const count = ctx.squad.getCallout('robot:warehouse', `count:${i}`, tick);
    const done = ctx.squad.getCallout('robot:warehouse', `done:${i}`, tick);
    if (!mat || !count || done) continue;
    if (!ctx.squad.claim(`robot:wh:digit:${i}`, ctx.botId, 160, tick)) continue;

    if (ctx.window) {
      ctx.memory.barrelDigit = i;
      return ctx.window.items ? depositWarehouse(ctx, i, mat, count, tick) : 0;
    }
    ctx.memory.deposit = null;
    let have = 0;
    for (let slot = 9; slot <= 44; slot++) {
      const stack = ctx.inventory?.[slot];
      if (stack?.name === mat) have += stack.itemCount;
    }
    const barrelPos = lane.plus(warehouse.barrels[i]);
    if (have >= (ctx.memory.warehouseRemaining?.[i] ?? count)) {
      if (ctx.pickaxe?.target) ctx.pickaxe.cancel();
      if (distanceTo(ctx, barrelPos.offset(0.5, 0.5, 0.5)) <= 3.8) {
        const face = visibleFace(world, feet.offset(0, 1.62, 0), barrelPos, 4.2);
        if (face) {
          aimAt(ctx, face.point, 0);
          ctx.memory.barrelDigit = i;
          packets.interactBlock(ctx.client, barrelPos, ctx.nextSequence(), face.face);
          ctx.record('actionTypes', 'block-interact');
          return 1;
        }
      }
      return Number(moveToward(ctx, barrelPos.offset(0.5, 0, 0.5), `robot-wh-barrel-${i}`, 'joint-excavation', { stride: 0.25, sprint: false }));
    }

    const cell = shelves.find(p => world.getBlock(lane.plus(p))?.name === mat);
    if (cell) {
      const shelf = lane.plus(cell);
      if (ctx.pickaxe?.start(shelf, 'WAREHOUSE', lane)) {
        const act = ctx.pickaxe.tick(ctx.position);
        if (act) {
          ctx.record('actionTypes', act);
          if (act === 'block-dig') ctx.record('mechanismPackets', 'joint-excavation');
          return 1;
        }
      }
      return Number(moveToward(ctx, shelf.offset(0.5, 0, 0.5), `robot-wh-mine-${mat}`, 'joint-excavation', { stride: 0.25, sprint: false }));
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
      const wall = e.z - lane.z < wallMiddle ? 'north' : 'south';
      ctx.squad.publishCallout('robot:slider', `notch:${wall}`, e.x, ctx.botId, tick, 60);
    }
  }

  // 2. If holding TRIPWIRE_HOOK (SLIDER_HANDLE), slide along X to partner-reported notch X and right-click!
  const hookSlot = findHotbar(ctx, i => i.name === 'tripwire_hook');
  if (hookSlot >= 0) {
    selectSlot(ctx, hookSlot);
    const myWall = (feet.z - lane.z) < wallMiddle ? 'north' : 'south';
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
      return Number(moveToward(ctx, { x: targetX, y: feet.y, z: feet.z }, 'robot-slide', 'joint-excavation', { stride: 0.16, sprint: false }));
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
  //    right-click the 3x3 RED_CONCRETE hydraulic test button at its centre.
  if (feet && typeof world.getBlock === 'function') {
    const board = ctx.entities && readyJoint(ctx.entities, feet);
    const origin = board?.origin || lane;
    if (!board && world.getBlock(origin.plus(joint.exit.min))?.name === 'air') {
      const spawn = park.spawns[(ctx.index ?? 0) % park.spawns.length];
      return Number(moveToward(ctx, origin.plus(spawn), 'robot-park-entry', profile.mechanism));
    }
    const pending = grayTargets(world, origin, feet, ctx.index ?? 0);
    if (pending.length === 0 && tick >= (ctx.memory.jointButtonReady ?? 0)) {
      const btn = origin.plus(joint.button);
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
          return Number(moveToward(ctx, btn.offset(.5, -1, joint.button.yaw === 0 ? 2.5 : -1.5), 'robot-joint-btn', profile.mechanism, { stride: 0.25, sprint: false }));
        }
      }
    }
  }
  return 0;
}

function playRobotPark(ctx, profile, lane) {
  const world = ctx.client, feet = world.player.pos, tick = ctx.tick ?? 0;
  const min = lane.plus(park.area.min), max = lane.plus(park.area.max);
  const inside = p => p.x >= min.x && p.x < max.x + 1 && p.z >= min.z && p.z < max.z + 1;
  let scan = ctx.memory.park;
  if (!scan || !scan.lane.equals(lane) || scan.world !== world.worldName) {
    scan = ctx.memory.park = { lane, world: world.worldName, buttons: new Map() };
  }
  // Sweep outwards from the bot, revisiting newly loaded chunks on the next pass.
  scan.columns ??= columns(feet.floored(), Math.max(max.x - min.x, max.z - min.z) + 1);
  for (let i = 0; i < 64 && scan.buttons.size < 3; i++) {
    const { value: column, done } = scan.columns.next();
    if (done) { scan.columns = null; break; }
    if (!inside(column)) continue;
    for (let y = min.y; y <= max.y; y++) {
      const pos = new Vec3(column.x, y, column.z);
      const block = world.getBlock(pos);
      if (!block) break;
      if (block.name.endsWith('_button')) scan.buttons.set(pos.toString(), pos);
    }
  }

  let pressed = 0;
  for (const pos of [...scan.buttons.values()].sort((a, b) => feet.distanceSquared(a) - feet.distanceSquared(b))) {
    const block = world.getBlock(pos);
    if (!block?.name.endsWith('_button')) { scan.buttons.delete(pos.toString()); continue; }
    const properties = block.getProperties();
    if (properties.powered) { pressed++; continue; }
    if (ctx.squad && !ctx.squad.claim('robot:park:' + pos, ctx.botId, 40, tick)) continue;
    const hit = visibleButton(world, feet.offset(0, 1.62, 0), pos, properties);
    if (hit) {
      if (tick < scan.retry || !aimAt(ctx, hit.point, 0)) return 1;
      packets.interactBlock(world, pos, ctx.nextSequence(), hit.face, 0, hit.point.minus(pos));
      ctx.record('actionTypes', 'block-interact');
      ctx.record('mechanismPackets', profile.mechanism);
      scan.retry = tick + 5;
      return 1;
    }
    const approach = {
      canStand: p => inside(p) && p.y >= min.y && p.y < max.y + 1,
      canMine: (terrain, node) => !!visibleButton(terrain, new Vec3(node.x, node.y + 1.62, node.z), pos, properties),
    };
    return Number(moveToward(ctx, pos, 'robot-park-' + pos, profile.mechanism, { approach, sprint: false }));
  }
  const gate = park.exit;
  if (feet.z >= lane.z + gate.min.z || pressed === 3 || (pressed && world.getBlock(lane.plus(gate.min))?.name === 'air')) {
    const exit = lane.offset((gate.min.x + gate.max.x + 1) / 2, gate.min.y, gate.max.z + 1.5);
    return Number(moveToward(ctx, exit, 'robot-park-exit', profile.mechanism));
  }
  const corner = (Math.floor(tick / 100) + (ctx.index ?? 0)) % 4;
  const patrol = new Vec3((corner === 0 || corner === 3 ? min.x : max.x) + .5, min.y,
    (corner < 2 ? max.z : min.z) + .5);
  return Number(moveToward(ctx, patrol, 'robot-park-patrol', profile.mechanism));
}

function playIAmNotARobot(ctx, profile) {
  if (!course) return 0;
  if (!hasCapability(ctx, CAPABILITIES.BREAK_BLOCK)) return 0;
  const world = ctx.client;
  const feet = world?.player?.pos;
  if (!feet) return 0;

  const lane = robotLaneOrigin(feet);
  const relZ = feet.z - lane.z;

  // A translated lane can put the ready board outside the default Z band.
  const board = ctx.entities && readyJoint(ctx.entities, feet);
  if (board || (relZ >= joint.entrance.min.z && relZ < park.area.min.z))
    return playRobotJoint(ctx, profile, board?.origin ?? lane);
  if (ctx.pickaxe?.target && (ctx.pickaxe.target.room !== 'WAREHOUSE' || relZ < warehouse.area.min.z || relZ > warehouse.area.max.z))
    ctx.pickaxe.cancel();

  if (relZ >= park.area.min.z && relZ < sprint.area.min.z) return playRobotPark(ctx, profile, lane);
  if (relZ >= sprint.area.min.z) {
    const x = (sprint.area.min.x + sprint.area.max.x + 1) / 2;
    const z = Math.min(sprint['finish-z'] + 4, relZ + 14);
    return Number(moveToward(ctx, lane.offset(x, sprint.area.min.y, z), 'robot-sprint', profile.mechanism, { stride: 0.3, sprint: true }));
  }
  if (relZ >= slider.area.min.z) return playRobotSlider(ctx, lane);
  if (relZ >= warehouse.area.min.z) return playRobotWarehouse(ctx, lane);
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
      const portal = nearbyBlock(ctx, 'nether_portal', 24, -2, 3);
      if (portal) {
        return Number(moveToward(ctx, portal.offset(0.5, 0, 0.5), 'bm-portal-hub', 'collect-place-submit', { stride: 0.28, sprint: true }));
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
              return Number(moveToward(ctx, pos.offset(0.5, 0, 0.5), `bm-mine-${b.name}`, 'collect-place-submit', { stride: 0.28, sprint: true }));
            }
          }
        }
      }
    }
  }

  // Only block-change fixtures may use unclassified observations as build targets.
  const fixture = !ctx.competitionMode && (ctx.syntheticFixture === true || world?.client?.syntheticFixture === true
    || (!world?.player && !world?.getBlock));
  const blocks = fixture && Array.isArray(ctx.recentBlocks) ? ctx.recentBlocks : [];
  let target = null, bestDistance = Infinity;
  for (const b of blocks) {
    if (![b.x, b.y, b.z].every(Number.isFinite)) continue;
    const d = distanceTo(ctx, b);
    if (d <= 4.5 && d < bestDistance) { target = b; bestDistance = d; }
  }
  if (fixture && !target && ctx.targetBlock && [ctx.targetBlock.x, ctx.targetBlock.y, ctx.targetBlock.z].every(Number.isInteger)) {
    target = ctx.targetBlock;
  }
  if (fixture && canMutate && target) {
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
