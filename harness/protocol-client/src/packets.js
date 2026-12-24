/**
 * Small, protocol-version-local helpers for client actions.
 * Profiles call these helpers instead of constructing packet payloads directly.
 * Every helper returns the packet name so tests can inspect an action plan without
 * opening a network connection.
 */

function write(client, name, params = {}) {
  client.write(name, params);
  return { name, params };
}

function movementFlags(onGround = false, hasHorizontalCollision = false) {
  return { onGround, hasHorizontalCollision };
}

function position(client, point, onGround = false) {
  return write(client, 'position', {
    x: point.x,
    y: point.y,
    z: point.z,
    flags: movementFlags(onGround, false),
  });
}

function positionLook(client, point, onGround = false) {
  return write(client, 'position_look', {
    x: point.x,
    y: point.y,
    z: point.z,
    yaw: point.yaw,
    pitch: point.pitch,
    flags: movementFlags(onGround, false),
  });
}

function look(client, yaw, pitch = 0, onGround = false) {
  return write(client, 'look', {
    yaw,
    pitch,
    flags: movementFlags(onGround, false),
  });
}

function steerBoat(client, leftPaddle, rightPaddle) {
  return write(client, 'steer_boat', { leftPaddle, rightPaddle });
}

function vehicleMove(client, { x, y, z }, yaw, pitch, onGround) {
  return write(client, 'vehicle_move', { movingTo: { position: { x, y, z }, yaw, pitch }, onGround });
}

function input(client, inputs) {
  return write(client, 'player_input', { inputs });
}

function sprint(client, entityId, enabled = true) {
  return write(client, 'entity_action', {
    entityId,
    actionId: enabled ? 'start_sprinting' : 'stop_sprinting',
    jumpBoost: 0,
  });
}

function startElytraFlying(client, entityId) {
  if (entityId == null) return null;
  return write(client, 'entity_action', {
    entityId,
    actionId: 'start_elytra_flying',
    jumpBoost: 0,
  });
}

function swing(client, sequence = 0) {
  // Java protocol 26.3 names the client-to-server arm swing packet `punch`.
  // `use_item` is a right-click interaction and can trigger gameplay, so keep
  // the two inputs distinct for profiles that only need a hand swing.
  return write(client, 'punch');
}

function useItem(client, sequence, hand = 0, rotation = { x: 0, y: 0 }) {
  return write(client, 'use_item', { hand, sequence, rotation });
}

function releaseItem(client, sequence) {
  return dig(client, { x: 0, y: 0, z: 0 }, sequence, 0, 6);
}

// Protocol 26.3 ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND = 7.
function swapHands(client, sequence = 0) {
  return dig(client, { x: 0, y: 0, z: 0 }, sequence, 0, 7);
}

// Protocol 26.3 DROP_ITEM = 5, DROP_ALL_ITEMS = 4.
function dropItem(client, all = false, sequence = 0) {
  return dig(client, { x: 0, y: 0, z: 0 }, sequence, 0, all ? 4 : 5);
}

function chatCommand(client, command) {
  const clean = String(command || '').replace(/^\/+/, '').trim();
  if (!clean) return null;
  return write(client, 'chat_command', { command: clean });
}

function attack(client, entityId) {
  if (!Number.isInteger(entityId)) return null;
  const packet = write(client, 'attack', { entityId });
  swing(client);
  return packet;
}

function useEntity(client, entityId, location = { x: 0, y: 0, z: 0 }, hand = 0, sneaking = false) {
  if (!Number.isInteger(entityId)) return null;
  return write(client, 'use_entity', {
    target: entityId,
    hand,
    location,
    sneaking,
  });
}

function selectHotbar(client, slot) {
  if (!Number.isInteger(slot) || slot < 0 || slot > 8) return null;
  return write(client, 'held_item_slot', { slotId: slot });
}

function dig(client, location, sequence, face = 1, status = 0) {
  return write(client, 'block_dig', { status, location, face, sequence });
}

function place(client, location, sequence, direction = 1, hand = 0, cursor = null) {
  const cx = Number.isFinite(cursor?.x) ? Math.max(0, Math.min(1, cursor.x)) : 0.5;
  const cy = Number.isFinite(cursor?.y) ? Math.max(0, Math.min(1, cursor.y)) : 0.5;
  const cz = Number.isFinite(cursor?.z) ? Math.max(0, Math.min(1, cursor.z)) : 0.5;
  return write(client, 'block_place', {
    hand,
    hitResult: {
      location,
      direction,
      cursorX: cx,
      cursorY: cy,
      cursorZ: cz,
      insideBlock: false,
      worldBorderHit: false,
    },
    sequence,
  });
}

function interactBlock(client, location, sequence, direction = 1, hand = 0, cursor = null) {
  return place(client, location, sequence, direction, hand, cursor);
}

function clickWindow(client, window, slot, button = 0, mode = 0) {
  if (!window || !Number.isInteger(window.windowId) || !Number.isInteger(slot)) return null;
  return write(client, 'window_click', {
    windowId: window.windowId,
    stateId: Number.isInteger(window.stateId) ? window.stateId : 0,
    slot,
    mouseButton: button,
    mode,
    changedSlots: [],
    cursorItem: null,
  });
}

const TELEMETRY_CHANNEL = 'cc:test_telemetry';
const BOT_STATE_CHANNEL = 'cc:bot_state';
const TELEMETRY_CHANNELS = new Set([TELEMETRY_CHANNEL, BOT_STATE_CHANNEL]);
const FINALE_GAMES = new Set(['dodgebolt', 'dragoneggcarnival', 'sulfursoccer']);
const decoder = new TextDecoder('utf-8', { fatal: true });

function registerTelemetry(client, includeBotState = false) {
  const payload = includeBotState ? `${TELEMETRY_CHANNEL}\0${BOT_STATE_CHANNEL}` : TELEMETRY_CHANNEL;
  return write(client, 'custom_payload', {
    channel: 'minecraft:register', data: Buffer.from(payload),
  });
}

function registerBotState(client) {
  return write(client, 'custom_payload', {
    channel: 'minecraft:register', data: Buffer.from(BOT_STATE_CHANNEL),
  });
}

function telemetryFrame(packet) {
  if (!TELEMETRY_CHANNELS.has(packet?.channel) || !(packet.data instanceof Uint8Array)
      || packet.data.byteLength > 32766) return null;
  try {
    const frame = JSON.parse(decoder.decode(packet.data));
    const { v, source, game, map, phase, round, role, ts } = frame;
    if (v !== 1 || !['core', 'world', 'minehunt', 'bingo'].includes(source)
        || typeof game !== 'string' || !game.trim() || typeof map !== 'string'
        || !['WAITING', 'VOTING', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'END'].includes(phase)
        || !['PLAYER', 'SPECTATOR'].includes(role) || !Number.isSafeInteger(round) || round < 1
        || !Number.isSafeInteger(ts) || ts < 0) return null;
    const result = { v, channel: packet.channel, source, game, map, phase, round, role, ts };
    for (const key of ['stage', 'totalRounds', 'timerRemaining', 'serverTick', 'movementFrozen', 'ruleIntroduction', 'finale', 'participant', 'voteGeneration']) {
      const value = frame[key];
      if (value == null) continue;
      if (key === 'stage') {
        if (!['WAITING', 'VOTING', 'LOADING', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'STOPPING',
          'END', 'HELD_INTERMISSION', 'SCHEDULE_COUNTDOWN'].includes(value)) return null;
      } else if (key === 'movementFrozen' || key === 'ruleIntroduction' || key === 'finale' || key === 'participant') {
        if (typeof value !== 'boolean') return null;
      } else if (!Number.isSafeInteger(value) || value < (key === 'totalRounds' ? round : 0)) return null;
      result[key] = value;
    }
    return result;
  } catch {
    return null;
  }
}

module.exports = {
  registerTelemetry,
  registerBotState,
  telemetryFrame,
  TELEMETRY_CHANNEL,
  BOT_STATE_CHANNEL,
  FINALE_GAMES,
  write,
  movementFlags,
  position,
  positionLook,
  steerBoat,
  vehicleMove,
  look,
  input,
  sprint,
  startElytraFlying,
  swing,
  useItem,
  releaseItem,
  swapHands,
  dropItem,
  chatCommand,
  attack,
  useEntity,
  selectHotbar,
  dig,
  place,
  interactBlock,
  clickWindow,
};
