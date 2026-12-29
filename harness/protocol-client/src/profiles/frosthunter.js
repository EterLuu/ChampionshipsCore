const { Vec3 } = require('vec3');
const { hasLineOfSight, rayHit } = require('../movement');
const { EYE_HEIGHT, SURVIVAL_MELEE_REACH, distanceTo, moveToward, safeMeleeAttack, selectSlot } = require('../squad/tactics');
const { aimBow, drawBow, releaseBow } = require('./combat');
const { preyTeam, inactive } = require('./frosthunter-view');

function relation(ctx, player, prey) {
  const kind = ctx.classifyEntity?.(player);
  if (kind === 'SPECTATOR') return null;
  const id = ctx.teamTracker?.teamFor(player);
  const team = ctx.teamTracker?.teams.get(id);
  const dye = player.legColor ?? player.helmetColor;
  const ownDye = ctx.legColor ?? ctx.helmetColor;
  if (kind === 'ALLY' || (dye != null && dye === ownDye)) return 'ally';
  if (!prey || (ctx.isAttackable && !ctx.isAttackable(player, 'frosthunter'))) return null;
  // The hunter's identity is hidden. Only the displayed prey is positively known.
  const labels = [id, team?.displayName, team?.prefix?.replace(/^\[(.*)\]$/, '$1')];
  if (labels.includes(prey.name) || (dye != null && (dye & 0xffffff) === prey.color)) return 'prey';
  if ((id && ctx.teamName) || (dye != null && ownDye != null && prey.color != null)) return 'other';
  return null;
}

function inIce(ctx, shells, player) {
  return shells.some(e => Math.hypot(e.x - player.x, e.y - player.y, e.z - player.z) < 0.5
    && ctx.entities.get(e.entityId) === e && e.displayBlock === 'ice');
}

// A player crossing the line of fire can turn a legal shot into a wrong-team hit.
function clearPath(ctx, players, target, end) {
  const eye = new Vec3(ctx.position.x, ctx.position.y + EYE_HEIGHT, ctx.position.z);
  // A newly closed gate must invalidate a clear ray even on the release tick.
  if (ctx.client.getBlock && !hasLineOfSight(ctx.client, eye, end, 64, null)) return false;
  const path = new Vec3(end.x, end.y, end.z).minus(eye);
  const length = path.norm();
  if (!length) return false;
  const direction = path.scaled(1 / length);
  return !players.some(p => p !== target && rayHit(eye, direction,
    new Vec3(p.x - 0.4, p.y, p.z - 0.4), new Vec3(p.x + 0.4, p.y + 1.8, p.z + 0.4), length) < length);
}

// Spread out inside the coming circle. One shared goal would stack every bot on a
// single block, where nobody has a safe line of fire.
function refuge(border, index, y) {
  const reach = border.target * 0.55, angle = index * 2.4;
  return { x: border.x + reach * Math.cos(angle), y, z: border.z + reach * Math.sin(angle) };
}

function cancelDraw(ctx) {
  if (ctx.memory.drawnAt == null) return;
  // Changing slots stows the bow. Releasing it would still fire an arrow.
  if (ctx.heldSlot === 0) selectSlot(ctx, 8);
  ctx.memory.drawnAt = null;
}

function playFrostHunter(ctx) {
  const { position: pos, hotbar, memory, tick, index, hunt } = ctx;
  const round = hunt?.round ?? memory;
  if (ctx.phase !== 'PROGRESS' || inactive(ctx, round, ctx.sidebar)) {
    memory.drawnAt = null;
    return 0;
  }
  const bow = hotbar?.[0]?.name === 'bow';
  const pick = hotbar?.[2]?.name === 'diamond_pickaxe';
  if (bow && pick) round.hunting = true;

  const rows = ctx.sidebar?.() ?? [];
  const border = hunt?.border();
  let headingIn = false;
  if (border) {
    const dx = pos.x - border.x, dz = pos.z - border.z;
    const offset = Math.max(Math.abs(dx), Math.abs(dz));
    const margin = border.radius - offset;
    if (round.hunting && index % 16 === 15) {
      cancelDraw(ctx);
      // A vanilla client is stopped by its own border, so wait inside and let it shrink past.
      if (margin <= 1) {
        if (margin < 0 && !round.lingering) {
          ctx.record('mechanismPackets', 'border-linger');
          round.lingering = true;
        }
        return 0;
      }
      const axis = Math.abs(dx) >= Math.abs(dz) ? 'x' : 'z';
      const goal = { ...pos, [axis]: border[axis] + Math.sign(pos[axis] - border[axis] || 1) * border.radius };
      return Number(moveToward(ctx, goal, 'hunt-edge', null, { sprint: margin > 2 }));
    }
    // Allow a block of braking distance in addition to the four-block buffer.
    const shelter = refuge(border, index, pos.y);
    if (Math.hypot(pos.x - shelter.x, pos.z - shelter.z) > 1.5 && (margin <= 5 || border.shrinking)) {
      // Keep the original camera angles for aiming while moving inward.
      headingIn = moveToward({ ...ctx, position: { ...pos } }, shelter, 'hunt-shelter', 'border-retreat');
      if (margin <= 5 || !round.hunting) {
        cancelDraw(ctx);
        return Number(headingIn);
      }
    }
  }

  if (!round.hunting) {
    const spawn = memory.spawn ??= { ...(ctx.origin || pos) };
    const angle = index * 2.4 + Math.floor(tick / 50) * 1.8;
    const goal = { x: spawn.x + 3 * Math.cos(angle), y: spawn.y, z: spawn.z + 3 * Math.sin(angle) };
    return Number(moveToward(ctx, goal, 'hunt-peace', null, { sprint: false }));
  }

  const prey = preyTeam(rows);
  const players = [], shells = [];
  for (const e of ctx.entities.values()) {
    if (e.type === 'block_display' && e.displayBlock === 'ice') shells.push(e);
    if (e.type === 'player' && e.entityId !== ctx.entityId && !e.dead
        && (!(e.flags & 0x20) || (e.flags & 0x40)) && distanceTo(ctx, e) <= 64) players.push(e);
  }
  const careless = index % 16 === 14 && !round.wrongShot;
  const candidates = [];
  for (const player of players) {
    const side = relation(ctx, player, prey);
    if (!side || (side === 'other' && !careless)) continue;
    const distance = distanceTo(ctx, player);
    const iced = inIce(ctx, shells, player);
    if (iced && (!pick || side === 'other' || distance > SURVIVAL_MELEE_REACH
        || tick < hunt?.cooldowns.diamond_pickaxe || tick < memory.nextAttackTick)) continue;
    if (!iced && (side === 'ally' || tick < hunt?.cooldowns.bow)) continue;
    const rank = iced ? (side === 'ally' ? 0 : 1) : (side === 'other' ? 2 : 3);
    candidates.push({ player, side, rank, distance, iced });
  }
  candidates.sort((a, b) => a.rank - b.rank || a.distance - b.distance);
  for (const { player, side, iced } of candidates) {
    if (!clearPath(ctx, players, player, { ...player, y: player.y + 1.15 })) continue;
    if (iced) {
      memory.drawnAt = null;
      if (!selectSlot(ctx, 2)) return 0;
      const mechanism = side === 'ally' ? 'ice-rescue' : 'ice-finish';
      return Number(safeMeleeAttack(ctx, player, mechanism, {
        recheck: p => !p.dead && inIce(ctx, shells, p) && tick >= (hunt?.cooldowns.diamond_pickaxe ?? 0)
          && relation(ctx, p, preyTeam(ctx.sidebar?.() ?? [])) === side,
      }));
    }
    if (!selectSlot(ctx, 0)) return 0;
    const { aligned, aimPoint } = aimBow(ctx, player);
    if ((aimPoint.x !== player.x || aimPoint.z !== player.z) && !clearPath(ctx, players, player, aimPoint)) {
      cancelDraw(ctx);
      return 1;
    }
    if (memory.drawnAt == null || ctx.heldSlot !== 0) drawBow(ctx);
    else if (aligned && tick - memory.drawnAt >= 20) {
      const wrong = side === 'other';
      releaseBow(ctx, wrong ? 'wrong-shot' : 'hunt-shot');
      if (wrong) round.wrongShot = true;
    }
    return 1;
  }

  cancelDraw(ctx);
  if (border?.shrinking || !hunt?.compass) return Number(headingIn);
  // Teams that all chase at one speed never meet. Every other team pauses to ambush.
  if (Math.floor(index / 4) % 2 === 1 && Math.floor(tick / 200) % 2 === 1) return 0;
  const goal = { ...hunt.compass };
  if (border) {
    const limit = Math.max(0, border.radius - 6);
    for (const axis of ['x', 'z'])
      goal[axis] = Math.max(border[axis] - limit, Math.min(border[axis] + limit, goal[axis]));
  }
  return Number(moveToward(ctx, goal, 'hunt-compass'));
}

module.exports = { playFrostHunter };
