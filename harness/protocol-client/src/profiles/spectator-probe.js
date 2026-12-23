const { Vec3 } = require('vec3');
const packets = require('../packets');

function interactiveBlock(client, position) {
  if (!client.getBlock) return null;
  const center = new Vec3(position.x, position.y, position.z).floored();
  for (let y = -1; y <= 2; y++) {
    for (let x = -2; x <= 2; x++) for (let z = -2; z <= 2; z++) {
      const location = center.offset(x, y, z);
      const block = client.getBlock(location);
      if (block && /(?:button|pressure_plate|lever|door|chest|barrel|crafting_table|tripwire)$/.test(block.name))
        return location;
    }
  }
  return null;
}

function spectatorProbe(ctx, stats) {
  const { client, position, tick, memory } = ctx;
  // Crowds at the spawn should not permanently mask nearby rideable targets.
  const ghast = ctx.nearestEntity(32, ['happy_ghast']);
  const id = ghast ?? ctx.nearestEntity(Infinity, ['player']);
  let count = 0;
  if (id != null) {
    const target = ctx.entityLocation(id);
    const dx = target.x - position.x, dz = target.z - position.z, dy = target.y - position.y;
    const distance = Math.hypot(dx, dy, dz);
    const yaw = -Math.atan2(dx, dz) * 180 / Math.PI;
    packets.positionLook(client, { ...target, yaw, pitch: -Math.atan2(dy, Math.hypot(dx, dz)) * 180 / Math.PI });
    packets.input(client, { jump: dy > 0.5, shift: dy < -0.5 });
    if (distance < 0.6 && memory.inside !== id) stats.bodyPassThroughs++;
    memory.inside = distance < 0.6 ? id : null;
    if (distance <= 3 && tick % 10 === 0) {
      packets.attack(client, id);
      packets.useEntity(client, id);
      stats.entityAttacksAttempted++;
      stats.entityInteractsAttempted++;
      if (id === ghast) stats.happyGhastInteractsAttempted++;
      count += 3;
    }
  }
  if (tick % 10 === 0 && !ctx.window) {
    // Never use the leave tool or click a spectator control GUI.
    const slot = [0, 1, 2, 3, 6, 7, 8][Math.floor(tick / 10) % 7];
    ctx.selectHeldSlot(slot);
    packets.useItem(client, ctx.nextSequence());
    const block = interactiveBlock(client, position);
    if (block) {
      packets.interactBlock(client, block, ctx.nextSequence());
      stats.blockInteractsAttempted++;
      if (ctx.allowWorldMutation) {
        packets.dig(client, block, ctx.nextSequence());
        packets.dig(client, block, ctx.nextSequence(), 1, 2);
        stats.blockBreaksAttempted++;
        count += 2;
      }
      count++;
    }
    packets.clickWindow(client, { windowId: 0, stateId: ctx.inventoryStateId }, 36 + slot);
    count += 2;
  }
  return count;
}

module.exports = { spectatorProbe };

// Suite actions use the same packet writers as the continuous interference probe.
function driveViewer(state, action) {
  const client = state.client;
  if (!state.active || client?.state !== 'play') return false;
  switch (action.type) {
    case 'fault':
      require('../chaos').beginFault(state, action.fault, action.transition);
      if (action.fault === 'disconnect') {
        state.injectedDisconnects = (state.injectedDisconnects || 0) + 1;
        state.injectedPhase = require('../chaos').trigger(action.transition);
        if (!action.serverDisconnect) client.end('phase disconnect');
      }
      break;
    case 'swing': packets.swing(client); break;
    case 'command': client.chat('/' + action.command); break;
    case 'disconnect': client.end('suite reconnect'); break;
    case 'select': packets.selectHotbar(client, action.slot); break;
    case 'use':
      packets.useItem(client, state.controlSequence = (state.controlSequence || 0) + 1);
      break;
    case 'click':
      if (!state.window || state.window.windowId !== action.windowId) return false;
      packets.clickWindow(client, state.window, action.slot);
      break;
    case 'attack': packets.attack(client, action.id); break;
    case 'mount': packets.useEntity(client, action.id); break;
    case 'steer':
      client.write('vehicle_move', { movingTo: { position: action.position, yaw: 0, pitch: 0 }, onGround: false });
      break;
    case 'walk': packets.input(client, { forward: true }); break;
    case 'dig':
      packets.dig(client, action.location, ++state.controlSequence);
      packets.place(client, action.location, ++state.controlSequence);
      break;
    default: return false;
  }
  return true;
}

function viewerSample(state) {
  const { name, active, attempts, stage, game, map, round, role, server, frameTime, serverTick, worldReady,
    timerRemaining, ruleIntroduction, projectedMode, window, tab, hotbar, entities } = state;
  return { name, active, attempts, stage, game, map, round, role, server, frameTime, serverTick, worldReady,
    world:state.world, lobbyWorld:state.lobbyWorld,
    timerRemaining, ruleIntroduction, projectedMode, windowId: window?.windowId,
    hud: state.hud,
    hunt: { moves: state.actionTypes?.move || 0, uses: state.actionTypes?.['use-item'] || 0,
      tracking: state.mechanismPackets?.['hunter-tracking'] || 0, scores: state.scorePackets || 0 },
    maps: state.virtualMaps && { slider: state.virtualMaps.slider, leased: state.virtualMaps.leased,
      frames: state.virtualMaps.frames, errors: state.virtualMaps.errors },
    faults: state.faultRecoveries?.filter(f=>f.game===game), survivors: state.survivorTransitions,
    alarms: ['doubleTeleportAnomalies','setbackStormAnomalies','movementLockAnomalies','timerAnomalies']
      .reduce((n,k) => n + (state[k]?.length || 0), 0),
    sidebarPackets: (state.scorePackets || 0) + (state.observations?.teamPackets || 0),
    tab: tab?.size, hotbar: hotbar?.map(item => item?.name),
    players: [...(entities || [])].filter(([, e]) => e.type === 'player').map(([id]) => id) };
}

module.exports.driveViewer = driveViewer;
module.exports.viewerSample = viewerSample;
