const packets = require('../packets');
const { cookOrders, endKitchen } = require('./craftingfeast');
const { playHotyCodyDusky } = require('./hotycodydusky');
const { playFrostbiteConquest } = require('./frostbite-conquest');
const { playFrostHunter } = require('./frosthunter');
const {
  playBattleBoxPrep,
  playBattleBox,
  playLaserPrep,
  playLaser,
  playSkyIsland,
  playFrostbiteShowdown,
  playDodgebolt,
} = require('./combat');
const {
  playAceRace,
  playTGTTOS,
  playParkourWarrior,
  playTNTRun,
  playRiptide,
  playParkourTagPrep,
  playParkourTag,
} = require('./movement');
const { playIAmNotARobot, playBuildMart } = require('./coop');
const {
  playDragonEggCarnival,
  playSulfurSoccer,
  playBingo,
  playMineHunt,
} = require('./world-finale');
const { handleVotingTick, distanceTo, aimAt } = require('../squad/tactics');
const { CAPABILITIES, hasCapability } = require('../squad/capabilities');
const { gameContract, supportedMatrixGames } = require('../matrix');

const verificationPlayTitle = /^(?:请验证你是人类\.{3}开始！|第三关\s*·\s*向右推动滑块到底，完全嵌合)$/;

const PROFILE_DEFINITIONS = {
  iamnotarobot: { kind: 'walk', cadenceMs: 50, interaction: 'block-dig',
    markers: { activePlay: verificationPlayTitle } },
  minehunt: { kind: 'walk', cadenceMs: 200, stride: 0.1, interaction: 'use-item' },
  bingo: { kind: 'bingo-walk', cadenceMs: 250, stride: 0.25, grounded: true, interaction: 'swing', mechanism: 'task-progress' },
  tntrun: { kind: 'walk', cadenceMs: 80, stride: 0.1, sprint: true, jumpEvery: 12, interaction: 'swing', mechanism: 'floor-break' },
  parkourtag: { kind: 'walk', cadenceMs: 80, stride: 0.1, sprint: true, jumpEvery: 8, interaction: 'look', mechanism: 'tag-chase' },
  battlebox: { kind: 'look', cadenceMs: 180, yawStep: 7, sprint: true, jumpEvery: 16, interaction: 'combat', mechanism: 'weapon-combat' },
  lasershowdown: { kind: 'look', cadenceMs: 50, yawStep: 8, interaction: 'swing', mechanism: 'laser-shot' },
  skywars: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, interaction: 'use-item', mechanism: 'resource-combat' },
  skyblockle: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, interaction: 'use-item', mechanism: 'resource-combat' },
  tgttos: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 5, interaction: 'look', mechanism: 'parkour-finish' },
  dragoneggcarnival: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 14, interaction: 'entity', mechanism: 'egg-objective' },
  parkourwarrior: { kind: 'walk', cadenceMs: 70, stride: 0.1, sprint: true, jumpEvery: 4, interaction: 'look', mechanism: 'checkpoint' },
  hotycodydusky: { kind: 'walk', cadenceMs: 100, interaction: 'entity',
    markers: { activePlay: /鳕鱼点名啦|鳕鱼抓人倒数/ } },
  buildmart: { kind: 'walk', cadenceMs: 120, stride: 0.06, interaction: 'build', mechanism: 'collect-place-submit' },
  dodgebolt: { kind: 'look', cadenceMs: 50, yawStep: 8, interaction: 'combat', mechanism: 'arrow-round' },
  acerace: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 6, interaction: 'look', mechanism: 'checkpoint-race' },
  riptide: { kind: 'walk', cadenceMs: 70, stride: 0.12, sprint: true, jumpEvery: 8, interaction: 'use-item', mechanism: 'raft-stage' },
  'frostbite-conquest': { kind: 'walk', cadenceMs: 100, interaction: 'attack',
    markers: { activePlay: /^(?:游戏开始|争夺开始)$/ } },
  frosthunter: { kind: 'walk', cadenceMs: 50, interaction: 'combat',
    markers: { activePlay: /^(?:和平期|追猎|追猎目标|加时 · 冰镐已停用)$/ } },
  'frostbite-showdown': { kind: 'look', cadenceMs: 180, yawStep: 6, interaction: 'use-item', mechanism: 'freeze-cycle' },
  laserbox: { kind: 'look', cadenceMs: 50, yawStep: 8, interaction: 'swing', mechanism: 'two-target-laser' },
  craftingfeast: { kind: 'walk', cadenceMs: 50, stride: 0.04, interaction: 'entity', mechanism: 'take-order' },
  sulfursoccer: { kind: 'walk', cadenceMs: 100, stride: 0.08, sprint: true, jumpEvery: 10, targetEntityTypes: ['sulfur_cube'], interaction: 'combat', mechanism: 'kick-pearl-score' },
};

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
  '冰霜猎手': 'frosthunter', 'Frost Hunter': 'frosthunter', '冰霜猎手 · Frost Hunter': 'frosthunter',
  '追猎目标': 'frosthunter',
  '人机验证': 'iamnotarobot', 'I am not a ROBOT': 'iamnotarobot',
  '速通猎人': 'minehunt', '宾果飞速': 'bingo', '跑酷追击': 'parkourtag', '斗战方框': 'battlebox', 'TNT飞跃': 'tntrun',
  '激光乱斗': 'lasershowdown', '空岛乱斗': 'skywars', '空岛纷争': 'skyblockle', '去到另一边': 'tgttos',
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

const GAME_PREP_BEHAVIORS = {
  battlebox: playBattleBoxPrep,
  parkourtag: playParkourTagPrep,
  lasershowdown: playLaserPrep,
  laserbox: playLaserPrep,
};

const GAME_BEHAVIORS = {
  iamnotarobot: playIAmNotARobot,
  minehunt: playMineHunt,
  bingo: playBingo,
  tntrun: playTNTRun,
  tgttos: playTGTTOS,
  parkourwarrior: playParkourWarrior,
  hotycodydusky: playHotyCodyDusky,
  acerace: playAceRace,
  riptide: playRiptide,
  parkourtag: playParkourTag,
  battlebox: playBattleBox,
  lasershowdown: playLaser,
  laserbox: playLaser,
  skywars: playSkyIsland,
  skyblockle: playSkyIsland,
  dragoneggcarnival: playDragonEggCarnival,
  buildmart: playBuildMart,
  dodgebolt: playDodgebolt,
  'frostbite-conquest': playFrostbiteConquest,
  frosthunter: playFrostHunter,
  'frostbite-showdown': playFrostbiteShowdown,
  sulfursoccer: playSulfurSoccer,
  craftingfeast(ctx, profile) {
    // Full kitchen solver activates when world mutation is authorized AND either external menu
    // or standalone competition mode with RecipeBook is available.
    if (hasCapability(ctx, CAPABILITIES.BREAK_BLOCK) && (ctx.feast || (ctx.competitionMode && ctx.recipeBook))) {
      return cookOrders(ctx);
    }
    let guest = null, distance = 32;
    for (const entity of ctx.entities?.values() || []) {
      if (entity.type === 'player' || !/点餐.+\d+\s*s$/.test(entity.customName || '')) continue;
      const d = distanceTo(ctx, entity);
      if (d < distance) { guest = entity; distance = d; }
    }
    if (!guest) {
      const base = ctx.origin || ctx.position;
      const phaseStep = (ctx.step || 0) % 80;
      ctx.position.x = base.x + (phaseStep < 40 ? phaseStep : 80 - phaseStep) * (profile.stride || 0.04);
      packets.position(ctx.client, ctx.position, false);
      ctx.record('actionTypes', 'move');
      recordMechanism(ctx, profile.mechanism);
    } else if (distance > 3) {
      const dx = guest.x - ctx.position.x, dz = guest.z - ctx.position.z;
      const len = Math.hypot(dx, dz) || 1;
      const yaw = Math.atan2(-dx, dz) * 180 / Math.PI;
      ctx.position.x += (dx / len) * 0.2;
      ctx.position.z += (dz / len) * 0.2;
      ctx.position.yaw = yaw;
      packets.positionLook(ctx.client, ctx.position, true);
      ctx.record('actionTypes', 'move');
      recordMechanism(ctx, profile.mechanism);
    } else if ((ctx.tick ?? 0) >= (ctx.memory.orderReady ?? 0)) {
      aimAt(ctx, guest);
      packets.useEntity(ctx.client, guest.entityId, { x: 0, y: 0.5, z: 0 });
      ctx.record('actionTypes', 'entity-interact');
      recordMechanism(ctx, profile.mechanism);
      ctx.memory.orderReady = (ctx.tick ?? 0) + 10;
    } else return 0;
    return 1;
  },
};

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
      const target = ctx.nearestEntity(3.0, profile.targetEntityTypes);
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
      if (!hasCapability(ctx, CAPABILITIES.BREAK_BLOCK)) return 0;
      const target = blockTarget(ctx);
      if (!target) return 0;
      packets.dig(ctx.client, target, ctx.nextSequence());
      recordMechanism(ctx, mechanism);
      return emitted();
    }
    case 'block-place': {
      if (!hasCapability(ctx, CAPABILITIES.PLACE_BLOCK)) return 0;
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
  if (profile.game === 'craftingfeast' && phase === 'END') endKitchen(ctx);
  if (!point || phase === 'END') return 0;
  if (phase === 'VOTING') {
    const voted = handleVotingTick(ctx, profile, phaseAllows);
    if (voted) return voted;
    if (phaseAllows(profile, phase, 'look') && step % 10 === 0)
      packets.look(ctx.client, point.yaw + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 3), point.pitch);
    return phaseAllows(profile, phase, 'look') && step % 10 === 0 ? 1 : 0;
  }
  if (phase === 'WAITING' || phase === 'PREPARATION' || phase === 'COUNTDOWN') {
    if (phase === 'PREPARATION') {
      const prepBehavior = GAME_PREP_BEHAVIORS[profile.game];
      if (prepBehavior) {
        const acted = prepBehavior(ctx, profile);
        if (acted) return acted;
      }
      if (!prepBehavior && phaseAllows(profile, phase, 'menu-select')) {
        const selected = emitAction('menu-select', profile, ctx);
        if (selected) return selected;
      }
      if (phaseAllows(profile, phase, 'block-interact')) {
        const interacted = emitAction('block-interact', profile, ctx);
        if (interacted) return interacted;
      }
    }
    if (phaseAllows(profile, phase, 'look') && step % 20 === 0) {
      packets.look(ctx.client, point.yaw + (ctx.index % 2 ? -1 : 1) * (profile.yawStep || 2), point.pitch);
      return 1;
    }
    return 0;
  }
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
