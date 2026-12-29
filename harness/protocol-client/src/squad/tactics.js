const { isDeepStrictEqual } = require('node:util');
const { Vec3 } = require('vec3');
const packets = require('../packets');
const { visibleFace, visibleSpecificFace, BlockMining } = require('../mining');
const { CAPABILITIES, hasCapability } = require('./capabilities');
const { smoothAngleStep } = require('../movement');

const EYE_HEIGHT = 1.62;
const SURVIVAL_MELEE_REACH = 3.0;

const WEAPON_COOLDOWNS = Object.freeze({
  sword: 13,
  axe: 20,
  pickaxe: 16,
  shovel: 18,
  trident: 18,
  default: 10,
});

const MELEE_PRIORITY = [
  'netherite_sword', 'diamond_sword', 'iron_sword', 'stone_sword', 'golden_sword', 'wooden_sword',
  'netherite_axe', 'diamond_axe', 'iron_axe', 'stone_axe', 'golden_axe', 'wooden_axe',
];

const FOOD_ITEMS = new Set([
  'enchanted_golden_apple', 'golden_apple', 'golden_carrot', 'cooked_beef', 'cooked_porkchop',
  'cooked_mutton', 'cooked_chicken', 'cooked_salmon', 'cooked_cod', 'bread', 'baked_potato',
  'apple', 'melon_slice', 'carrot', 'sweet_berries', 'pumpkin_pie', 'cookie',
]);

const PLACEABLE_BLOCKS = new Set([
  'white_concrete', 'orange_concrete', 'magenta_concrete', 'light_blue_concrete', 'yellow_concrete',
  'lime_concrete', 'pink_concrete', 'gray_concrete', 'light_gray_concrete', 'cyan_concrete',
  'purple_concrete', 'blue_concrete', 'brown_concrete', 'green_concrete', 'red_concrete', 'black_concrete',
  'cobblestone', 'stone', 'oak_planks', 'spruce_planks', 'birch_planks', 'dirt', 'sandstone',
  'white_wool', 'red_wool', 'blue_wool', 'green_wool', 'yellow_wool', 'lime_wool', 'orange_wool',
  'cyan_wool', 'purple_wool', 'pink_wool', 'black_wool', 'gray_wool', 'light_blue_wool',
  'magenta_wool', 'brown_wool', 'light_gray_wool', 'netherrack', 'end_stone',
]);

function weaponCooldownTicks(itemName, game = '') {
  const g = String(game || '').toLowerCase();
  if (g === 'frostbite-showdown') return /_axe$/i.test(itemName || '') ? 20 : 8;
  if (g === 'frostbite-conquest') return 16;
  if (g === 'hotycodydusky' || g === 'parkourtag') return 8;
  const name = String(itemName || '').toLowerCase();
  if (name.endsWith('_sword')) return WEAPON_COOLDOWNS.sword;
  if (name.endsWith('_axe')) return WEAPON_COOLDOWNS.axe;
  if (name.endsWith('_pickaxe')) return WEAPON_COOLDOWNS.pickaxe;
  if (name.endsWith('_shovel')) return WEAPON_COOLDOWNS.shovel;
  if (name === 'trident') return WEAPON_COOLDOWNS.trident;
  return WEAPON_COOLDOWNS.default;
}

function locationOf(ctx, entityOrId) {
  if (entityOrId && typeof entityOrId === 'object' && [entityOrId.x, entityOrId.y, entityOrId.z].every(Number.isFinite)) {
    return entityOrId;
  }
  if (typeof ctx.entityLocation !== 'function' || !Number.isInteger(entityOrId)) return null;
  const loc = ctx.entityLocation(entityOrId);
  if (!loc || ![loc.x, loc.y, loc.z].every(Number.isFinite)) return null;
  return loc;
}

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

function aimAt(ctx, location, height = EYE_HEIGHT, eyeHeight = EYE_HEIGHT) {
  const dx = location.x - ctx.position.x;
  const dy = (location.y ?? ctx.position.y) + height - (ctx.position.y + eyeHeight);
  const dz = location.z - ctx.position.z;
  const targetYaw = Math.atan2(-dx, dz) * 180 / Math.PI;
  const targetPitch = Math.max(-90, Math.min(90, -Math.atan2(dy, Math.hypot(dx, dz)) * 180 / Math.PI));

  let yaw = targetYaw;
  let pitch = targetPitch;
  let aligned = true;
  if (ctx.competitionMode) {
    const stepped = smoothAngleStep(ctx.position.yaw || 0, ctx.position.pitch || 0, targetYaw, targetPitch, {
      skillTier: ctx.skillTier,
    });
    yaw = stepped.yaw;
    pitch = stepped.pitch;
    aligned = stepped.aligned;
  }
  ctx.position.yaw = yaw;
  ctx.position.pitch = pitch;
  packets.look(ctx.client, yaw, pitch, true);
  ctx.record('actionTypes', 'look');
  return aligned;
}

function selectSlot(ctx, slot) {
  if (!Number.isInteger(slot) || slot < 0 || slot > 8) return false;
  if (slot === ctx.heldSlot) return true;
  if (typeof ctx.selectHeldSlot !== 'function') return false;
  return ctx.selectHeldSlot(slot) === true;
}

function findHotbar(ctx, predicate) {
  if (!Array.isArray(ctx.hotbar)) return -1;
  return ctx.hotbar.findIndex(item => item && predicate(item));
}

function selectBestMelee(ctx) {
  if (!Array.isArray(ctx.hotbar) || typeof ctx.selectHeldSlot !== 'function') return false;
  for (const name of MELEE_PRIORITY) {
    const slot = ctx.hotbar.findIndex(item => item?.name === name);
    if (slot >= 0) return selectSlot(ctx, slot);
  }
  const any = ctx.hotbar.findIndex(item => /sword|axe|trident/i.test(item?.name || ''));
  if (any >= 0) return selectSlot(ctx, any);
  const first = ctx.hotbar.findIndex(Boolean);
  return first >= 0 ? selectSlot(ctx, first) : false;
}

function selectFood(ctx) {
  const slot = findHotbar(ctx, item => FOOD_ITEMS.has(item.name));
  return slot >= 0 && selectSlot(ctx, slot);
}

function findBuildingBlocks(ctx) {
  return findHotbar(ctx, item => PLACEABLE_BLOCKS.has(item.name));
}

// Graceful melee attack: enforces survival melee reach <= 3.0m, 1.9+ cooldown,
// line-of-sight when live ClientMovement terrain is present, and pairs attack + punch.
function safeMeleeAttack(ctx, targetOrId, mechanism, opts = {}) {
  const entityId = typeof targetOrId === 'object' ? targetOrId?.entityId : targetOrId;
  if (!Number.isInteger(entityId)) return false;
  const loc = locationOf(ctx, targetOrId);
  const reach = opts.reach ?? SURVIVAL_MELEE_REACH;
  if (loc && distanceTo(ctx, loc) > reach) return false;

  const held = ctx.hotbar?.[ctx.heldSlot]?.name;
  const cd = opts.cooldownTicks ?? weaponCooldownTicks(held, ctx.game || opts.game);
  const tick = ctx.tick ?? 0;
  if (ctx.memory && tick < (ctx.memory.nextAttackTick ?? 0)) return false;

  const entity = ctx.entities?.get(entityId);
  if (ctx.competitionMode || (opts.recheck && ctx.afterMove)) {
    if (!loc || !entity || typeof ctx.afterMove !== 'function') return false;
    const aligned = aimAt(ctx, loc, opts.height ?? 1.2);
    if (!aligned) return false;
    ctx.afterMove(() => {
      if (opts.recheck && !opts.recheck(entity)) return;
      packets.attack(ctx.client, entityId);
      ctx.record('actionTypes', 'attack');
      if (mechanism) ctx.record('mechanismPackets', mechanism);
    }, entity);
  } else {
    if (loc) aimAt(ctx, loc, opts.height ?? 1.2);
    packets.attack(ctx.client, entityId);
    ctx.record('actionTypes', 'attack');
    if (mechanism) ctx.record('mechanismPackets', mechanism);
  }
  if (ctx.memory) ctx.memory.nextAttackTick = tick + cd;
  return true;
}

// Graceful container/GUI click: stops movement and sprinting before emitting window_click.
function safeWindowClick(ctx, slot, button = 0, mode = 0) {
  if (!ctx.window || !Number.isInteger(slot)) return false;
  if (typeof ctx.client?.prepareWindowClick === 'function' && ctx.competitionMode) {
    ctx.client.prepareWindowClick();
    if (!ctx.client.isSettledForWindow()) return false;
  }
  return Boolean(packets.clickWindow(ctx.client, ctx.window, slot, button, mode));
}

function moveWithoutTurningCamera(ctx, targetPos, opts = {}) {
  const pos = ctx.position;
  const dx = targetPos.x - pos.x, dz = targetPos.z - pos.z;
  const factor = Math.min(1, (opts.stride ?? 0.2) / (Math.hypot(dx, dz) || 1));
  if (opts.sneak) ctx.client.holdSneak?.();
  if (ctx.memory.sprinting && !opts.sprint) {
    packets.sprint(ctx.client, ctx.entityId, false);
    ctx.memory.sprinting = false;
  }
  packets.position(ctx.client, { x: pos.x + dx * factor, y: pos.y, z: pos.z + dz * factor }, true);
  ctx.record('actionTypes', 'move');
}

// Move cleanly through ClientMovement using GroundNavigator with fallback to direct heading.
function moveToward(ctx, goal, mode, mechanism, opts = {}) {
  const stride = opts.stride ?? 0.28;
  const allowSprint = opts.sprint !== false;
  const pos = ctx.position;
  let way = !opts.direct && typeof ctx.navigate === 'function' ? ctx.navigate(goal, mode, opts.parkour ? { parkour: true } : opts.approach) : null;
  if (!way) {
    if (opts.strictNav) return false;
    const dx = goal.x - pos.x, dz = goal.z - pos.z;
    const dist = Math.hypot(dx, dz);
    if (dist < 0.05) return false;
    way = { angle: Math.atan2(dz, dx), jump: false, sprint: allowSprint };
  }
  if (way.coast) return true;
  if (way.sneak) ctx.client.holdSneak?.();
  const yaw = (way.cameraAngle ?? way.angle) * 180 / Math.PI - 90;
  pos.yaw = yaw;
  packets.positionLook(ctx.client, {
    x: pos.x + Math.cos(way.angle) * stride,
    y: pos.y,
    z: pos.z + Math.sin(way.angle) * stride,
    yaw,
    pitch: opts.pitch ?? pos.pitch ?? 0,
  }, true);
  ctx.record('actionTypes', 'move');
  if (opts.parkour) ctx.record('actionTypes', 'look');
  if (ctx.entityId != null && (allowSprint || ctx.memory?.sprinting)) {
    const wantSprint = allowSprint && (opts.forceSprint || way.sprint !== false) && !opts.sneak;
    if (ctx.memory) {
      if (wantSprint !== ctx.memory.sprinting) {
        packets.sprint(ctx.client, ctx.entityId, wantSprint);
        if (wantSprint) ctx.record('actionTypes', 'sprint');
        ctx.memory.sprinting = wantSprint;
      }
    } else if (wantSprint) {
      packets.sprint(ctx.client, ctx.entityId, true);
      ctx.record('actionTypes', 'sprint');
    }
  }
  if (opts.sneak && typeof ctx.client?.holdSneak === 'function') ctx.client.holdSneak();
  if (way.jump) {
    packets.input(ctx.client, { forward: true, sprint: allowSprint && !opts.sneak, jump: true });
    ctx.record('actionTypes', 'jump');
  }
  if (mechanism) ctx.record('mechanismPackets', mechanism);
  return true;
}

// Graceful sneak-edge block placement for bridging (TGTTOS ROAD, SkyIsland, DragonEggCarnival).
function bridgeStep(ctx, targetGoal, hand = 0, mechanism = 'bridge') {
  const world = ctx.client;
  if (!world?.player || typeof world.getBlock !== 'function') return false;
  const tick = ctx.tick ?? 0, mem = ctx.memory;
  const feet = world.player.pos;
  const dx = targetGoal.x - feet.x, dz = targetGoal.z - feet.z;
  const axisX = Math.abs(dx) > Math.abs(dz);
  const ux = axisX ? Math.sign(dx) : 0, uz = axisX ? 0 : Math.sign(dz);
  if (!ux && !uz) return false;
  const floor = new Vec3(Math.floor(feet.x), Math.floor(feet.y + 0.01) - 1, Math.floor(feet.z));
  if (!mem.bridgeSample || tick - mem.bridgeSample.tick >= 20) {
    if (mem.bridgeSample && planarDistance(feet, mem.bridgeSample) < 0.6) {
      mem.bridgeRecoverUntil = tick + 30;
      const side = (ctx.index ?? 0) % 2 ? 2.5 : -2.5;
      mem.bridgeDetour = feet.offset(-uz * side, 0, ux * side);
      mem.bridgeSupport = null;
    }
    mem.bridgeSample = { tick, x: feet.x, z: feet.z };
  }
  if (tick < mem.bridgeRecoverUntil) {
    mem.bridgeSample = null;
    const tool = ctx.hotbar?.[0];
    if (tool?.name?.endsWith('_pickaxe') && hasCapability(ctx, CAPABILITIES.BREAK_BLOCK)) {
      for (const h of [1, 2]) {
        const pos = floor.offset(ux, h, uz), block = world.getBlock(pos);
        if (!/(_concrete|^cobblestone)$/.test(block?.name)) continue;
        const face = visibleFace(world, feet.offset(0, 1.62, 0), pos, 4.2);
        if (!face || !selectSlot(ctx, 0)) continue;
        if (!aimAt(ctx, face.point, 0)) return true;
        const mining = mem.bridgeMining ??= new BlockMining(world, ctx.nextSequence);
        const mine = () => mining.tick(pos, face.face, block.digTime?.(tool.itemId, false, false, false) ?? 500,
          tool.itemId, block.stateId);
        if (ctx.afterMove) ctx.afterMove(mine);
        else mine();
        return true;
      }
    }
    mem.bridgeMining?.cancel();
    if (tick + 15 < mem.bridgeRecoverUntil && moveToward(ctx, mem.bridgeDetour, 'bridge-side', mechanism,
      { parkour: true, strictNav: true })) return true;
    return moveToward(ctx, targetGoal, 'bridge-recover', mechanism, { parkour: true, strictNav: true });
  }
  mem.bridgeMining?.cancel();
  if (world.player.onGround === false) return false;
  // Once overhanging, the cell under the center of the player is already air.
  const solid = p => !!world.getBlock(p)?.shapes?.length;
  let support = mem.bridgeSupport;
  if (support && (!solid(support) || support.y !== floor.y || planarDistance(support.offset(0.5, 0, 0.5), feet) > 1.1))
    support = null;
  if (!support) support = solid(floor) ? floor : floor.offset(-ux, 0, -uz);
  if (!solid(support)) return false;
  const next = support.offset(ux, 0, uz);
  if (solid(next)) {
    mem.bridgeSupport = null;
    if (support.equals(floor)) return moveToward(ctx, targetGoal, 'bridge-walk', mechanism, { sprint: true });
    moveWithoutTurningCamera(ctx, next.offset(0.5, 1, 0.5));
    return true;
  }
  mem.bridgeSupport = support;
  world.holdSneak?.();
  const center = support.offset(0.5, 1, 0.5);
  const overhang = (feet.x - center.x) * ux + (feet.z - center.z) * uz - 0.5;
  if (overhang < 0.06 || overhang > 0.25) {
    moveWithoutTurningCamera(ctx, center.offset(ux * 0.64, 0, uz * 0.64), { stride: 0.12 });
    return true;
  }
  const sideFace = ux ? (ux > 0 ? 5 : 4) : (uz > 0 ? 3 : 2);
  const hit = visibleSpecificFace(world, feet.offset(0, 1.27, 0), support, sideFace, 4.2);
  if (!hit || !aimAt(ctx, hit.point, 0, 1.27) || tick < mem.nextPlaceTick) return true;
  const place = () => {
    const current = world.player.pos;
    const lip = (current.x - center.x) * ux + (current.z - center.z) * uz - 0.5;
    if (lip < 0.06 || lip > 0.25 || !solid(support) || solid(next)) return;
    packets.place(world, support, ctx.nextSequence(), sideFace, hand, hit.point.minus(support));
    mem.nextPlaceTick = tick + 4;
    ctx.record('actionTypes', 'block-place');
    if (mechanism) ctx.record('mechanismPackets', mechanism);
  };
  if (ctx.afterMove) ctx.afterMove(place);
  else place();
  return true;
}

// Vote controller handling Event VoteMenu (/cc vote), DailyBingoVoteMenu, DailyMineHuntMenu.
const BORDER_ITEM_RE = /(?:stained_glass_pane|gray_dye|barrier|arrow|clock|compass|book)$/i;
const BALLOT_PRIMARY_SLOTS = Object.freeze([
  10, 11, 12, 13, 14, 15, 16,
  19, 20, 21, 22, 23, 24, 25,
  28, 29, 30, 31, 32, 33, 34,
]);
const MY_BALLOT_SLOT = 40;
const VOTE_SPREAD_TICKS = 200;
const VOTE_CMD_RETRY_TICKS = 40;
const VOTE_CONFIRM_WAIT_TICKS = 30;
const VOTE_STATES = Object.freeze({
  IDLE: 'IDLE',
  CMD_SENT: 'CMD_SENT',
  WINDOW_OPEN: 'WINDOW_OPEN',
  CLICKED_WAIT_CONFIRM: 'CLICKED_WAIT_CONFIRM',
  CONFIRMED: 'CONFIRMED',
  TIMED_OUT: 'TIMED_OUT',
});

function isBallotConfirmed(window) {
  const slot40 = Array.isArray(window?.items) ? window.items[MY_BALLOT_SLOT] : null;
  if (!slot40 || !slot40.name) return false;
  if (slot40.name === 'writable_book' || slot40.name === 'written_book') return true;
  return slot40.name !== 'paper' && !BORDER_ITEM_RE.test(slot40.name);
}

function isBallotCandidateItem(stack) {
  return Boolean(stack && stack.name && stack.name !== 'paper' && !BORDER_ITEM_RE.test(stack.name));
}

function pickVoteSlot(window, fallbackSlot = 0) {
  const items = Array.isArray(window?.items) ? window.items : null;
  if (!items || items.length === 0) {
    return Number.isInteger(fallbackSlot) ? fallbackSlot : 0;
  }
  const topSize = Math.max(0, items.length - 36);
  const candidates = [];
  if (topSize === 27) {
    // DailyBingoVoteMenu (options 11..15 or 9..17) / DailyMineHuntMenu (11, 13, 15).
    for (let slot = 9; slot < 18; slot++) {
      const stack = items[slot];
      if (stack && !BORDER_ITEM_RE.test(stack.name || '')) candidates.push(slot);
    }
  } else {
    // VoteMenu (54 slots): prefer standard 3x7 game grid [10..16, 19..25, 28..34],
    // always excluding slot 40 (`my-ballot`) and border/unavailable icons.
    for (const slot of BALLOT_PRIMARY_SLOTS) {
      if (slot < topSize && isBallotCandidateItem(items[slot])) candidates.push(slot);
    }
    if (!candidates.length) {
      for (let slot = 9; slot < Math.min(45, topSize); slot++) {
        if (slot === MY_BALLOT_SLOT) continue;
        const col = slot % 9;
        if (col === 0 || col === 8) continue;
        if (isBallotCandidateItem(items[slot])) candidates.push(slot);
      }
    }
  }
  if (!candidates.length) return null;
  return candidates;
}

// Spread one roster's ballots over 10 s: every accepted ballot re-renders all open menus on the server.
function voteDelayTicks(botId) {
  let h = 0;
  for (const ch of String(botId ?? '')) h = ((h * 31) + ch.charCodeAt(0)) >>> 0;
  return h % VOTE_SPREAD_TICKS;
}

function chooseBallotSlot(ctx, candidates) {
  let pickIndex = (ctx.index ?? 0) % candidates.length;
  if (ctx.competitionMode && ctx.squad?.scopeKey) {
    let h = 0;
    for (const ch of String(ctx.squad.scopeKey)) h = ((h * 31) + ch.charCodeAt(0)) >>> 0;
    pickIndex = (h + candidates.length * 7) % candidates.length;
  }
  return candidates[pickIndex];
}

function handleVotingTick(ctx, profile, phaseAllows) {
  if (!phaseAllows(profile, 'VOTING', 'vote-window')) return 0;
  if (ctx.voteAbstain === true) return 0;
  const tick = ctx.tick ?? 0;
  const mem = ctx.memory || (ctx.memory = {});

  if (mem.voteState === VOTE_STATES.TIMED_OUT || ctx.window?.awaitingItems) return 0;
  if (ctx.window) {
    const items = Array.isArray(ctx.window.items) ? ctx.window.items : null;
    if (!items) {
      // Legacy unit-test mock without window.items: keep exact single click on voteSlot.
      if (!ctx.voteSent && safeWindowClick(ctx, Number.isInteger(ctx.voteSlot) ? ctx.voteSlot : 0)) {
        ctx.voteSent = true;
        ctx.record('mechanismPackets', 'vote-click');
        return 1;
      }
      return 0;
    }

    const topSize = Math.max(0, items.length - 36);
    const eventBallot = topSize === 54;

    if (eventBallot) {
      if (ctx.voteSent || mem.voteState === VOTE_STATES.CONFIRMED) {
        if (ctx.window) {
          packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
          ctx.closeWindow?.();
        }
        return 0;
      }

      // Confirmation check works in both WINDOW_OPEN (already voted) and CLICKED_WAIT_CONFIRM.
      if (isBallotConfirmed(ctx.window)) {
        ctx.voteSent = true;
        mem.voteState = VOTE_STATES.CONFIRMED;
        packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
        ctx.closeWindow?.();
        ctx.record('mechanismPackets', 'vote-confirm');
        return 1;
      }

      if (mem.voteState === VOTE_STATES.CLICKED_WAIT_CONFIRM) {
        if (tick - (mem.voteClickedAt ?? 0) < VOTE_CONFIRM_WAIT_TICKS) return 0;
        // Timed out waiting for slot 40 -> writable_book.
        if ((mem.voteClickCount || 0) < 2) {
          const candidates = pickVoteSlot(ctx.window, ctx.voteSlot);
          if (candidates && candidates.length) {
            const retrySlot = candidates.includes(mem.lastVoteSlot)
              ? mem.lastVoteSlot
              : chooseBallotSlot(ctx, candidates);
            if (safeWindowClick(ctx, retrySlot)) {
              mem.voteClickCount = (mem.voteClickCount || 1) + 1;
              mem.voteClickedAt = tick;
              mem.lastVoteSlot = retrySlot;
              ctx.record('mechanismPackets', 'vote-click');
              return 1;
            }
            return 0;
          }
        }
        // Already spent our 1 bounded retry (<= 2 clicks max) or no candidates left: close cleanly.
        ctx.voteSent = true;
        mem.voteState = VOTE_STATES.TIMED_OUT;
        ctx.record('mechanismPackets', 'vote-timeout');
        packets.write(ctx.client, 'close_window', { windowId: ctx.window.windowId });
        ctx.closeWindow?.();
        return 1;
      }

      // WINDOW_OPEN: cast initial ballot click, then wait for slot 40 confirmation.
      mem.voteState = VOTE_STATES.WINDOW_OPEN;
      const candidates = pickVoteSlot(ctx.window, ctx.voteSlot);
      const pageKey = `vote:${ctx.window.windowId}:${ctx.window.revision ?? 0}`;
      if (candidates && candidates.length) {
        const chosen = chooseBallotSlot(ctx, candidates);
        if (safeWindowClick(ctx, chosen)) {
          mem.voteState = VOTE_STATES.CLICKED_WAIT_CONFIRM;
          mem.voteClickedAt = tick;
          mem.voteClickCount = 1;
          mem.lastVoteSlot = chosen;
          mem.lastVotePage = pageKey;
          ctx.record('mechanismPackets', 'vote-click');
          return 1;
        }
      } else if (items[53]?.name === 'paper' && mem.lastVotePage !== pageKey) {
        if (safeWindowClick(ctx, 53)) {
          mem.lastVotePage = pageKey;
          ctx.record('mechanismPackets', 'vote-next');
          return 1;
        }
      }
      return 0;
    }

    // A player's inventory shares the container stateId and revision.
    // Only a change to the ballot itself creates a new daily page.
    if (topSize !== 27) return 0;
    const candidates = pickVoteSlot(ctx.window, ctx.voteSlot);
    const ballot = items.slice(0, topSize);
    const changed = mem.dailyWindow !== ctx.window.windowId || !isDeepStrictEqual(mem.dailyBallot, ballot);
    if (changed) mem.advanceVoteNextAt = null;
    if (candidates && candidates.length && changed) {
      const chosen = chooseBallotSlot(ctx, candidates);
      if (safeWindowClick(ctx, chosen)) {
        mem.dailyWindow = ctx.window.windowId;
        mem.dailyBallot = ballot;
        ctx.voteSent = true;
        ctx.record('mechanismPackets', 'vote-click');
        if (topSize === 27 && items[26]?.name === 'arrow') {
          mem.advanceVoteNextAt = tick + 6;
        }
        return 1;
      }
    } else if (mem.advanceVoteNextAt != null && tick >= mem.advanceVoteNextAt) {
      mem.advanceVoteNextAt = null;
      if (topSize === 27 && items[26]?.name === 'arrow' && safeWindowClick(ctx, 26)) {
        ctx.record('mechanismPackets', 'vote-next');
        return 1;
      }
    }
    return 0;
  }

  // No window open: in formal all-bot events, invoke `/cc vote` with spread + 1 retry after 40t.
  if (ctx.competitionMode && !ctx.voteSent && mem.voteState !== VOTE_STATES.CONFIRMED) {
    if (mem.voteState === VOTE_STATES.CMD_SENT) {
      if ((mem.voteCmdAttempts || 1) >= 2 || tick - (mem.voteCmdSentAt ?? 0) < VOTE_CMD_RETRY_TICKS) return 0;
      const preferred = ctx.preferredVoteGame || '';
      packets.chatCommand(ctx.client, preferred ? `cc vote ${preferred}` : 'cc vote');
      mem.voteCmdAttempts = (mem.voteCmdAttempts || 1) + 1;
      mem.voteCmdSentAt = tick;
      ctx.record('mechanismPackets', 'vote-command');
      return 1;
    }
    mem.voteOpenAt ??= tick + (ctx.botId ? voteDelayTicks(ctx.botId) : 0);
    if (tick < mem.voteOpenAt) return 0;
    const preferred = ctx.preferredVoteGame || '';
    packets.chatCommand(ctx.client, preferred ? `cc vote ${preferred}` : 'cc vote');
    mem.voteState = VOTE_STATES.CMD_SENT;
    mem.voteCommandSent = true;
    mem.voteCmdAttempts = 1;
    mem.voteCmdSentAt = tick;
    ctx.record('mechanismPackets', 'vote-command');
    return 1;
  }
  return 0;
}

// Get enemy list using TeamTracker when available, falling back to nearestEntity for legacy mocks.
function visibleEnemies(ctx, maxDistance = 32, game = '') {
  if (typeof ctx.enemies === 'function') {
    return ctx.enemies(maxDistance, game);
  }
  const id = ctx.nearestEntity?.(maxDistance, ['player']);
  if (id == null) return [];
  const loc = locationOf(ctx, id);
  if (!loc) return [];
  const entity = ctx.entities?.get(id);
  return [{ ...(entity || {}), entityId: id, x: loc.x, y: loc.y, z: loc.z }];
}

function selectFocusTarget(ctx, maxDistance = 32, game = '', objectivePos = null) {
  const list = visibleEnemies(ctx, maxDistance, game);
  if (!list.length) return null;
  if (!ctx.squad) {
    list.sort((a, b) => distanceTo(ctx, a) - distanceTo(ctx, b));
    return list[0];
  }
  let best = list[0], bestScore = -Infinity;
  for (const enemy of list) {
    const score = ctx.squad.scoreEnemy(ctx.position, enemy, ctx.botId, ctx.tick ?? 0, objectivePos);
    if (score > bestScore) { bestScore = score; best = enemy; }
  }
  ctx.squad.reportEngagement(ctx.botId, best.entityId, ctx.tick ?? 0);
  return best;
}

module.exports = {
  EYE_HEIGHT,
  SURVIVAL_MELEE_REACH,
  FOOD_ITEMS,
  PLACEABLE_BLOCKS,
  weaponCooldownTicks,
  locationOf,
  distanceTo,
  planarDistance,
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
  pickVoteSlot,
  isBallotConfirmed,
  VOTE_STATES,
  VOTE_SPREAD_TICKS,
  VOTE_CMD_RETRY_TICKS,
  VOTE_CONFIRM_WAIT_TICKS,
  handleVotingTick,
  visibleEnemies,
  selectFocusTarget,
};
