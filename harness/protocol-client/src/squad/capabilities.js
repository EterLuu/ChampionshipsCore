// Game- and phase-scoped capability authorizations.
// Replaces the coarse global boolean for competition bots while preserving
// read-only safety in non-authorized phases and legacy CI window/resident tests.

const CAPABILITIES = Object.freeze({
  BREAK_BLOCK: 'BREAK_BLOCK',
  PLACE_BLOCK: 'PLACE_BLOCK',
  CONTAINER_USE: 'CONTAINER_USE',
  CRAFT: 'CRAFT',
  COMBAT_MELEE: 'COMBAT_MELEE',
  COMBAT_RANGED: 'COMBAT_RANGED',
  INTERACT_ENTITY: 'INTERACT_ENTITY',
  INTERACT_BLOCK: 'INTERACT_BLOCK',
  VOTE: 'VOTE',
});

const WORLD_BREAK_GAMES = new Set([
  'iamnotarobot', 'buildmart', 'craftingfeast', 'battlebox', 'skywars', 'skyblockle',
  'tgttos', 'dragoneggcarnival', 'bingo', 'minehunt',
]);

const WORLD_PLACE_GAMES = new Set([
  'iamnotarobot', 'buildmart', 'battlebox', 'skywars', 'skyblockle',
  'tgttos', 'dragoneggcarnival', 'bingo', 'minehunt',
]);

const CONTAINER_GAMES = new Set([
  'iamnotarobot', 'craftingfeast', 'buildmart', 'skywars', 'skyblockle',
  'bingo', 'minehunt', 'lasershowdown', 'laserbox',
]);

const CRAFT_GAMES = new Set(['craftingfeast', 'bingo', 'minehunt', 'skywars', 'skyblockle']);

function hasCapability(ctx, capability) {
  const phase = ctx.phase || 'WAITING';
  const game = String(ctx.game || ctx.detectedGame || '').toLowerCase();
  const worldMutAllowed = ctx.allowWorldMutation === true || ctx.competitionMode === true;

  if (capability === CAPABILITIES.VOTE) {
    return phase === 'VOTING';
  }
  if (phase === 'PREPARATION') {
    if (capability === CAPABILITIES.INTERACT_BLOCK) return ['battlebox', 'parkourtag'].includes(game);
    if (capability === CAPABILITIES.CONTAINER_USE) return ['lasershowdown', 'laserbox', 'dodgebolt'].includes(game);
    return false;
  }
  if (phase !== 'PROGRESS') return false;

  switch (capability) {
    case CAPABILITIES.BREAK_BLOCK:
      return worldMutAllowed && (!game || WORLD_BREAK_GAMES.has(game));
    case CAPABILITIES.PLACE_BLOCK:
      return worldMutAllowed && (!game || WORLD_PLACE_GAMES.has(game));
    case CAPABILITIES.CONTAINER_USE:
      return !game || CONTAINER_GAMES.has(game);
    case CAPABILITIES.CRAFT:
      return worldMutAllowed && (!game || CRAFT_GAMES.has(game));
    case CAPABILITIES.COMBAT_MELEE:
    case CAPABILITIES.COMBAT_RANGED:
    case CAPABILITIES.INTERACT_ENTITY:
    case CAPABILITIES.INTERACT_BLOCK:
      return true;
    default:
      return false;
  }
}

module.exports = {
  CAPABILITIES,
  WORLD_BREAK_GAMES,
  WORLD_PLACE_GAMES,
  CONTAINER_GAMES,
  CRAFT_GAMES,
  hasCapability,
};
