const { textOf } = require('../phase');

const CHAT_COLORS = {
  black: 0, dark_blue: 0x0000aa, dark_green: 0x00aa00, dark_aqua: 0x00aaaa,
  dark_red: 0xaa0000, dark_purple: 0xaa00aa, gold: 0xffaa00, gray: 0xaaaaaa,
  dark_gray: 0x555555, blue: 0x5555ff, green: 0x55ff55, aqua: 0x55ffff,
  red: 0xff5555, light_purple: 0xff55ff, yellow: 0xffff55, white: 0xffffff,
};

// Only the team span carries the dye. Never use the label or separator colour.
function teamColor(node, name) {
  if (!node || typeof node !== 'object') return;
  if (Array.isArray(node)) {
    for (const part of node) {
      const color = teamColor(part, name);
      if (color != null) return color;
    }
  } else if (node.type && Object.hasOwn(node, 'value')) return teamColor(node.value, name);
  else {
    const child = teamColor(node.extra, name);
    if (child != null) return child;
    const color = node.color?.value ?? node.color;
    if (color && textOf(node).join('').trim() === name) {
      if (/^#[0-9a-f]{6}$/i.test(color)) return parseInt(color.slice(1), 16);
      if (Object.hasOwn(CHAT_COLORS, color)) return CHAT_COLORS[color];
    }
  }
}

function preyTeam(rows) {
  for (const { text, components } of rows) {
    const name = text.match(/^(?:追猎目标|目标队伍?|猎物)\s*[:：]\s*(.+)$/)?.[1].trim();
    if (name && !/^(?:暂无目标|无|—|-)$/.test(name)) return { name, color: teamColor(components, name) };
  }
  return null;
}

function frozen(hotbar) {
  return hotbar?.some(stack => stack?.name === 'ice') === true;
}

function sidelined({ role, gameMode, projectedMode, hotbar }) {
  const mode = gameMode ?? projectedMode;
  return role === 'SPECTATOR' || mode === 3 || mode === 'spectator'
    || (hotbar?.[1]?.name === 'compass' && hotbar[8]?.name === 'spyglass');
}

function inactive(state, round, sidebar) {
  return sidelined(state) || state.movementFrozen || frozen(state.hotbar) || round.frozen
    || (round.hunting && state.hotbar?.[0]?.name !== 'bow')
    || sidebar?.().some(row => /场地状态.*已出局/.test(row.text));
}

// Per connection. Packets can precede the first game title or telemetry frame.
function trackFrostHunter(client, state, active, evidence) {
  let center, size, compass, round = {};
  const cooldowns = {};
  const tick = () => state.clientTick ?? 0;
  function reset() {
    center = size = compass = null;
    round = {};
    cooldowns.bow = cooldowns.diamond_pickaxe = 0;
  }
  for (const event of ['login', 'respawn', 'start_configuration']) client.on(event, reset);
  client.on('spawn_position', packet => {
    const pos = packet.globalPos?.location ?? packet.location;
    if (active() && [pos?.x, pos?.y, pos?.z].every(Number.isFinite)) compass = pos;
  });
  client.on('set_cooldown', ({ cooldownGroup, cooldownTicks }) => {
    const item = cooldownGroup?.replace(/^minecraft:/, '');
    if (item === 'bow' || item === 'diamond_pickaxe') cooldowns[item] = tick() + cooldownTicks;
  });
  for (const name of ['initialize_world_border', 'world_border_center', 'world_border_size',
    'world_border_lerp_size', 'world_border_warning_delay', 'world_border_warning_reach']) {
    client.on(name, p => {
      if (active()) evidence('border');
      if (Number.isFinite(p.x) && Number.isFinite(p.z)) center = { x: p.x, z: p.z };
      if (Number.isFinite(p.diameter)) size = { to: p.diameter, duration: 0 };
      if (Number.isFinite(p.newDiameter)) size = {
        from: p.oldDiameter, to: p.newDiameter, duration: p.speed, start: tick(),
      };
    });
  }
  function border() {
    if (!center || !size) return null;
    // In 26.3 the lerp duration is in game ticks, including accelerated suites.
    const fraction = size.duration > 0 ? Math.min(1, (tick() - size.start) / size.duration) : 1;
    const diameter = fraction === 1 ? size.to : size.from + (size.to - size.from) * fraction;
    return { ...center, radius: diameter / 2, target: size.to / 2, shrinking: fraction < 1 && size.to < size.from };
  }

  function observeSelf() {
    if (!active()) return;
    if (sidelined(state)) {
      if (!round.eliminated && state.participant !== false) evidence('elimination');
      round.eliminated = true;
      round.frozen = false;
    } else if (frozen(state.hotbar)) {
      if (!round.frozen) evidence('freeze');
      round.frozen = true;
    } else if (state.hotbar[0]?.name === 'bow') {
      if (round.frozen) evidence('thaw');
      round.frozen = false;
      if (state.hotbar[2]?.name === 'diamond_pickaxe') round.hunting = true;
    }
  }
  for (const name of ['window_items', 'set_slot', 'set_player_inventory', 'game_state_change', 'custom_payload'])
    client.on(name, observeSelf);

  return {
    border, cooldowns, get compass() { return compass; },
    // Role and movement updates can reset decision memory within one round.
    get round() { return round; },
    resetRound() {
      compass = null;
      round = {};
      observeSelf();
    },
  };
}

module.exports = { trackFrostHunter, preyTeam, inactive };
