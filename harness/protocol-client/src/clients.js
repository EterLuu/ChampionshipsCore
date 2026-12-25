const fs = require('node:fs');
const { monitorEventLoopDelay } = require('node:perf_hooks');
const protocol = require('@wp2508/minecraft-protocol');
const { customPackets } = require('./protocol-26-3');
const { attachClient, successfulRun } = require('./client');
const { attachConsole } = require('./console');
const { gameContract } = require('./matrix');
const { username } = require('./roster');
const { collectEvidence, validateReport } = require('./validation');
const { waitForWindow } = require('./window');

function connect(settings, index, result, state) {
  if (state.stopRequested) return;
  state.connectTimer = null;
  const { name } = state;
  const credential = settings.credentials?.[name];
  const clientSettings = credential?.password
    ? { ...settings, password: credential.password }
    : settings;
  const client = protocol.createClient({
    customPackets,
    host: settings.host,
    port: settings.port,
    username: name,
    version: settings.version,
    auth: 'offline',
    clientSettings: { viewDistance: settings.viewDistance },
  });
  state.client = client;
  if (state.attempts > 0) result.reconnects += 1;
  state.attempts += 1;
  result.attempted += 1;
  const competition = settings.mode === 'competition' || settings.competitionMode === true;
  let stableTimer = null;
  client.on('connect', () => { result.connected += 1; });
  client.on('login', () => {
    if (!competition) return;
    if (stableTimer) clearTimeout(stableTimer);
    stableTimer = setTimeout(() => {
      stableTimer = null;
      if (state.active && !state.stopRequested) state.consecutiveDisconnects = 0;
    }, 30000);
  });
  state.cleanup = attachClient(client, clientSettings, settings.startIndex + index, result, state);
  client.on('error', error => {
    state.lastError = error.message;
    result.errors.push({ name, message: error.message, attempt: state.attempts });
    if (result.errors.length > 512) result.errors.shift();
  });
  client.once('end', () => {
    if (stableTimer) { clearTimeout(stableTimer); stableTimer = null; }
    result.ended += 1;
    state.client = null;
    state.cleanup = null;
    if (state.stopRequested) return;
    if (competition) {
      state.consecutiveDisconnects = (state.consecutiveDisconnects || 0) + 1;
      const base = settings.reconnectDelayMs ?? 3000;
      const backoff = Math.min(30000, base * (2 ** Math.min(5, state.consecutiveDisconnects - 1)));
      const jitter = Math.floor(Math.random() * 1000);
      state.connectTimer = setTimeout(connect, backoff + jitter, settings, index, result, state);
      return;
    }
    if (state.attempts <= (settings.reconnectAttempts ?? 0) + (state.injectedDisconnects ?? 0)) {
      state.connectTimer = setTimeout(connect, settings.reconnectDelayMs, settings, index, result, state);
    } else {
      result.fatalErrors.push({ name, message: state.lastError || 'connection ended before hold window', attempts: state.attempts });
    }
  });
}

async function runClients(settings, signal) {
  const eventLoop = monitorEventLoopDelay({ resolution: 20 });
  eventLoop.enable();
  const result = {
    startedAt: new Date().toISOString(),
    host: settings.host,
    port: settings.port,
    mode: settings.mode,
    action: settings.action,
    identityMode: settings.identityMode,
    uuidMode: settings.uuidMode || null,
    viewDistance: settings.viewDistance,
    count: settings.count,
    attempted: 0,
    connected: 0,
    loggedIn: 0,
    ended: 0,
    actionPackets: 0,
    teleportConfirmations: 0,
    authDialogSubmissions: 0,
    scorePackets: 0,
    errors: [],
    fatalErrors: [],
    reconnects: 0,
    injectedDisconnects: 0,
    configuredHoldMs: settings.holdMs,
    matrix: settings.action === 'game' && settings.game ? gameContract(settings.game) : null,
  };
  const states = Array.from({ length: settings.count }, (_, index) => {
    const state = {
      name: username(settings.prefix, settings.startIndex + index),
      attempts: 0, loggedIn: false, active: false, stopRequested: false, lastError: null,
    };
    state.connectTimer = setTimeout(connect, index * settings.intervalMs, settings, index, result, state);
    return state;
  });
  const stopSuite = settings.attachSuite?.(states);
  const stopConsole = settings.commandFile && attachConsole(states, settings.commandFile);
  const windowStarted = performance.now();
  try {
    result.windowEndReason = await waitForWindow(
      settings.mode === 'resident'
        ? Infinity
        : Math.max(0, settings.count - 1) * settings.intervalMs + settings.holdMs,
      settings.stopFile, globalThis, fs.existsSync, signal);
  } catch (error) {
    result.windowEndReason = 'error';
    result.fatalErrors.push({ message: error.message });
  }
  stopSuite?.();
  stopConsole?.();
  result.windowElapsedMs = performance.now() - windowStarted;
  if (result.windowEndReason === 'deadline')
    result.fatalErrors.push({ message: 'server-controlled window did not finish before deadline' });
  result.activeAtFinish = states.filter(state => state.active).length;
  for (const state of states) state.flushHud?.();
  result.players = states.map(state => ({
    name: state.name,
    hud: state.hud, virtualMaps: state.virtualMaps,
    serverUuid: state.serverUuid || null,
    uuidHistory: state.uuidHistory || [],
    reconnectHistory: state.reconnectHistory || [],
    teamHistory: state.teamHistory || [],
    gameModeHistory: state.gameModeHistory || [],
    attempts: state.attempts,
    loggedIn: state.loggedIn,
    activeAtFinish: state.active,
    worldReady: state.worldReady === true,
    deadAtFinish: state.dead === true,
    deaths: state.deaths || 0,
    respawnRequests: state.respawnRequests || 0,
    deathRespawns: state.deathRespawns || 0,
    respawnPackets: state.respawnPackets || 0,
    playLogins: state.playLogins || 0,
    teleportConfirmations: state.teleportConfirmations || 0,
    authDialogSubmissions: state.authDialogSubmissions || 0,
    keepAliveRequests: state.keepAliveRequests || 0,
    lastKeepAliveAt: state.lastKeepAliveAt || null,
    disconnectReason: state.disconnectReason || null,
    keepAliveDiagnostics: state.keepAliveDiagnostics || null,
    phase: state.phase || 'WAITING',
    game: state.game, map: state.map, role: state.role, round: state.round, stage: state.stage,
    serverTick: state.serverTick, totalRounds: state.totalRounds, timerRemaining: state.timerRemaining,
    movementFrozen: state.movementFrozen, lastTickRate: state.lastTickRate, tickRateHistory: state.tickRateHistory,
    stageHistory: state.stageHistory, timerSamples: state.timerSamples, bossBarSamples: state.bossBarSamples,
    teleportHistory: state.teleportHistory, doubleTeleportAnomalies: state.doubleTeleportAnomalies,
    setbackStormAnomalies: state.setbackStormAnomalies, movementLockAnomalies: state.movementLockAnomalies,
    survivorTransitions: state.survivorTransitions || [],
    movementProbes: state.movementProbes, spectatorProbeStats: state.spectatorProbeStats,
    faultRecoveries: state.faultRecoveries || [], chaosEvents: state.chaosEvents, timerAnomalies: state.timerAnomalies,
    phaseTransitions: state.phaseTransitions || [],
    mechanismPackets: state.mechanismPackets || {},
    mechanismPhases: state.mechanismPhases || {},
    actionTypes: state.actionTypes || {},
    actionPhases: state.actionPhases || {},
    serverEvidence: state.serverEvidence || {},
    serverEvidencePhases: state.serverEvidencePhases || {},
    blockChanges: state.blockChanges || 0,
    observations: state.observations || {},
    scoreObjectives: state.scoreObjectives || {},
    evidence: state.evidence || {},
    injectedDisconnects: state.injectedDisconnects || 0,
    feastLog: state.feastLog,
    scorePackets: state.scorePackets || 0,
    scores: state.scores || {},
    scoreHistory: state.scoreHistory || [],
  }));
  result.injectedDisconnects = result.players.reduce((n,p) => n + p.injectedDisconnects, 0);
  Object.assign(result, collectEvidence(result.players));
  result.validation = validateReport(result, settings);
  if (!result.validation.passed) result.fatalErrors.push(...result.validation.errors.map(message => ({ message })));
  for (const player of result.players) {
    if (player.uuidHistory.length > 1)
      result.fatalErrors.push({ name: player.name, message: `server UUID changed across reconnects: ${player.uuidHistory.join(', ')}` });
  }
  result.success = successfulRun(states, result);
  for (const state of states) {
    state.stopRequested = true;
    if (state.connectTimer != null) clearTimeout(state.connectTimer);
    state.cleanup?.();
  }
  // Give Paper time to process disconnects before broadcasting the next quit.
  // Closing every socket in one tick can send quit messages to closed channels.
  // One control file wakes every resident shard. Offset the whole shard before
  // spacing its own quits so the workers don't all disconnect a player together.
  const resident = settings.mode === 'resident' && result.windowEndReason === 'control-file';
  const offset = settings.startIndex - (settings.rosterStartIndex ?? settings.startIndex);
  const quitSpacingMs = 300;
  // Tell the coordinator how long the intentional quit spacing and proxy
  // close handshake can take before escalating a stalled normal shutdown.
  settings.onDrain?.(resident ? (offset + states.length) * quitSpacingMs + 3000
    : settings.suite ? states.length * 65 : 0);
  if (resident && offset > 0) await new Promise(resolve => setTimeout(resolve, offset * quitSpacingMs));
  const draining = [];
  for (const state of states) {
    if (resident) await new Promise(resolve => setTimeout(resolve, quitSpacingMs));
    else if (settings.suite && state.active) await new Promise(resolve => setTimeout(resolve, 65));
    const client = state.client;
    if (resident && client?.socket && !client.socket.destroyed) {
      // Let the proxy finish its half of the TCP close before a shard exits.
      draining.push(new Promise(resolve => {
        const timeout = setTimeout(resolve, 3000);
        client.socket.once('close', () => { clearTimeout(timeout); resolve(); });
      }));
    }
    client?.end();
  }
  await Promise.all(draining);
  result.finishedAt = new Date().toISOString();
  eventLoop.disable();
  result.eventLoop = { meanMs: Number(eventLoop.mean) / 1e6, maxMs: Number(eventLoop.max) / 1e6,
    p99Ms: Number(eventLoop.percentile(99)) / 1e6 };
  return result;
}

// A fork only receives a validated allocation. It never parses controller configuration.
if (require.main === module) {
  if (!process.send) throw new Error('A client worker needs its coordinator');
  const controller = new AbortController();
  const disconnected = () => controller.abort(new Error('Coordinator disconnected'));
  process.once('disconnect', disconnected);
  process.once('message', async settings => {
    try {
      if (settings.forwardTransitions) settings.onTransition = event => {
        if (process.connected) process.send({ event });
      };
      if (settings.forwardSamples) settings.onSample = sample => {
        if (process.connected) process.send({ sample });
      };
      if (settings.suite) settings.attachSuite = states => {
        const { driveViewer, viewerSample } = require('./profiles/spectator-probe');
        const drive = ({ indices, action }) => {
          states.forEach((state, i) => {
            if (!indices.includes(settings.startIndex + i)) return;
            const applied = driveViewer(state, action);
            if (action.type === 'fault' && process.connected)
              process.send({ armed: action.id, applied, viewers: [viewerSample(state)] });
          });
        };
        process.on('message', drive);
        const timer = setInterval(() => {
          if (process.connected) process.send({ viewers: states.map(viewerSample) });
        }, 100);
        return () => { clearInterval(timer); process.off('message', drive); };
      };
      settings.onDrain = drainGraceMs => {
        if (process.connected) process.send({ drainGraceMs });
      };
      const report = await runClients(settings, controller.signal);
      fs.writeFileSync(settings.report, JSON.stringify(report), { flag: 'wx', mode: 0o600 });
      if (!report.success) process.exitCode = 1;
    } catch (error) {
      console.error(error.message);
      process.exitCode = 2;
    } finally {
      process.removeListener('disconnect', disconnected);
      if (process.connected) process.disconnect();
    }
  });
}

module.exports = { runClients };
