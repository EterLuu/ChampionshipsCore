const { monitorEventLoopDelay } = require('node:perf_hooks');
const protocol = require('@wp2508/minecraft-protocol');
const { customPackets } = require('../protocol-26-3');
const { attachClient } = require('../client');
const { WorkerChunkPool } = require('../world/chunk-pool');
const { PathBudgetScheduler, workerTick } = require('../navigation');
const { SquadBlackboard } = require('../squad/blackboard');
const {
  SQUAD_STATES,
  SquadLifecycleStateMachine,
  deriveSquadOperationalState,
} = require('./state-machine');

// Forked child process running ONE complete pure-bot squad (4 bots) in a single
// V8 isolate so teammates share COW WorkerChunkPool, PathBudgetScheduler, and
// zero-IPC SquadBlackboard without ever sharing state across opposing teams.

// Release internal minecraft-protocol stream buffers (Splitter/Framer/Zlib) so
// disconnected sockets never retain 80-130 KiB packet buffers until GC sweep.
function destroyClientStreams(client) {
  if (!client) return;
  try {
    if (client.splitter) {
      if (Buffer.isBuffer(client.splitter.buffer) && client.splitter.buffer.length > 0) {
        client.splitter.buffer = Buffer.alloc(0);
      }
      client.splitter.unpipe?.();
      client.splitter.destroy?.();
    }
  } catch {}
  for (const key of ['framer', 'compressor', 'decompressor', 'serializer', 'deserializer', 'cipher', 'decipher']) {
    try {
      const stream = client[key];
      if (stream) {
        stream.unpipe?.();
        stream.destroy?.();
      }
    } catch {}
  }
  try {
    if (client.socket && !client.socket.destroyed) {
      client.socket.unpipe?.();
      client.socket.destroy?.();
    }
  } catch {}
}

function startSquadWorker(config, sendMessage = m => process.connected && process.send?.(m), protocolImpl = protocol) {
  const version = config.version || '26.3';
  const maxCachedChunks = config.maxCachedChunks || Number(process.env.CC_BOT_MAX_CACHED_CHUNKS) || 256;
  const chunkPool = new WorkerChunkPool(version, maxCachedChunks);
  const budgetScheduler = new PathBudgetScheduler(config.pathBudgetPerTick || 512);
  const scopeKey = `${config.eventId || 'default'}:${config.teamId}`;
  const squad = new SquadBlackboard(scopeKey, workerTick);
  const lifecycle = new SquadLifecycleStateMachine(scopeKey, SQUAD_STATES.CONNECTING);
  const eventLoop = monitorEventLoopDelay({ resolution: 20 });
  eventLoop.enable();
  let lastWindowP99Ms = null;
  let lastGcAt = 0;
  let hadMatchActivity = false;

  const result = {
    count: config.members.length,
    attempted: 0, connected: 0, loggedIn: 0, ended: 0, reconnects: 0,
    actionPackets: 0, teleportConfirmations: 0, authDialogSubmissions: 0, scorePackets: 0,
    errors: [], fatalErrors: [],
  };

  let draining = false;
  let stopped = false;

  const botStates = config.members.map((member, seatIdx) => ({
    name: member.username,
    seat: member.seat ?? seatIdx,
    skillTier: member.skillTier || 'STANDARD',
    attempts: 0,
    consecutiveDisconnects: 0,
    loggedIn: false,
    active: false,
    worldReady: false,
    transferring: false,
    stopRequested: false,
    lastError: null,
    matchState: 'LOBBY_STANDBY',
    connectTimer: null,
    stableTimer: null,
    client: null,
    cleanup: null,
  }));

  function connectBot(state, idx) {
    if (state.stopRequested || draining || stopped) return;
    state.connectTimer = null;
    const cred = config.credentials?.[state.name];
    const client = protocolImpl.createClient({
      customPackets,
      host: config.host || 'proxy',
      port: config.port || 25565,
      username: state.name,
      version,
      auth: 'offline',
      clientSettings: { viewDistance: config.viewDistance || 4 },
    });
    state.client = client;
    if (state.attempts > 0) result.reconnects += 1;
    state.attempts += 1;
    result.attempted += 1;

    client.on('connect', () => { result.connected += 1; });
    client.on('start_configuration', () => { state.transferring = true; });
    client.on('login', () => {
      state.transferring = false;
      if (state.stableTimer) clearTimeout(state.stableTimer);
      state.stableTimer = setTimeout(() => {
        state.stableTimer = null;
        if (state.active && !state.stopRequested) state.consecutiveDisconnects = 0;
      }, 30000);
    });

    const clientSettings = {
      mode: 'competition',
      competitionMode: true,
      action: 'game',
      game: null,
      version,
      viewDistance: config.viewDistance || 4,
      password: cred?.password || '',
      username: state.name,
      seat: state.seat,
      skillTier: state.skillTier,
      voteAbstain: config.voteAbstain === true,
      subscribeBotState: true,
      allowWorldMutation: true,
      chunkPool,
      budgetScheduler,
      squad,
    };
    state.cleanup = attachClient(client, clientSettings, state.seat, result, state);

    client.on('error', err => {
      state.lastError = err.message;
      if (result.errors.length < 64) result.errors.push({ name: state.name, message: err.message });
    });

    client.once('end', () => {
      if (state.stableTimer) { clearTimeout(state.stableTimer); state.stableTimer = null; }
      destroyClientStreams(client);
      result.ended += 1;
      state.client = null;
      state.cleanup = null;
      if (state.stopRequested || draining || stopped) {
        syncAndReport('bot-ended');
        return;
      }
      state.consecutiveDisconnects += 1;
      const base = config.reconnectDelayMs ?? 3000;
      const backoff = Math.min(30000, base * (2 ** Math.min(5, state.consecutiveDisconnects - 1)));
      const jitter = Math.floor(Math.random() * 1000);
      state.connectTimer = setTimeout(() => connectBot(state, idx), backoff + jitter);
      syncAndReport('bot-reconnecting');
    });
  }

  function sampleEventLoopWindow() {
    const raw = Number(eventLoop.percentile(99)) / 1e6;
    eventLoop.reset();
    lastWindowP99Ms = Number.isFinite(raw) && raw >= 0 ? raw : 0;
    budgetScheduler.observeLag(lastWindowP99Ms);
    return lastWindowP99Ms;
  }

  function snapshot() {
    const p99 = lastWindowP99Ms != null ? lastWindowP99Ms : (Number(eventLoop.percentile(99)) / 1e6);
    return {
      eventId: config.eventId,
      teamId: config.teamId,
      teamName: config.teamName,
      squadState: lifecycle.state,
      lifecycle: lifecycle.snapshot(),
      chunkPool: chunkPool.stats(),
      backpressure: budgetScheduler.status(),
      eventLoopP99Ms: Number.isFinite(p99) ? p99 : 0,
      bots: botStates.map(s => ({
        username: s.name,
        seat: s.seat,
        skillTier: s.skillTier,
        active: s.active,
        loggedIn: s.active && s.loggedIn,
        worldReady: s.worldReady === true,
        dead: s.dead === true,
        game: s.game || s.detectedGame || null,
        phase: s.phase || 'WAITING',
        stage: s.stage || null,
        role: s.role || null,
        round: s.round || null,
        finale: s.active ? s.finale ?? null : null,
        participant: s.active ? s.participant ?? null : null,
        matchState: s.matchState || 'LOBBY_STANDBY',
        teamName: s.teamName || null,
        reconnects: Math.max(0, s.attempts - 1),
        lastError: s.lastError,
      })),
    };
  }

  function syncAndReport(reason = 'tick') {
    const prev = lifecycle.state;
    const derived = deriveSquadOperationalState(prev, botStates, draining);
    if (derived !== prev && lifecycle.canTransition(derived)) {
      lifecycle.transition(derived, reason);
      if (derived === SQUAD_STATES.IN_MATCH || derived === SQUAD_STATES.INTERMISSION) {
        hadMatchActivity = true;
      } else if (derived === SQUAD_STATES.LOBBY_READY
          && (prev === SQUAD_STATES.IN_MATCH || prev === SQUAD_STATES.INTERMISSION || hadMatchActivity)) {
        hadMatchActivity = false;
        chunkPool.purgeUnreferenced(0);
        const now = Date.now();
        if (typeof global.gc === 'function' && now - lastGcAt >= 30000) {
          lastGcAt = now;
          global.gc();
        }
      }
    }
    sendMessage({ type: 'status', status: snapshot() });
  }

  async function drain(immediate = false, staggerMs = 0) {
    if (draining) return;
    draining = true;
    if (lifecycle.canTransition(SQUAD_STATES.DRAINING)) {
      lifecycle.transition(SQUAD_STATES.DRAINING, immediate ? 'stop' : 'drain');
    }
    for (const state of botStates) {
      state.stopRequested = true;
      if (state.connectTimer) clearTimeout(state.connectTimer);
      if (state.stableTimer) clearTimeout(state.stableTimer);
      state.stableTimer = state.connectTimer = null;
      state.cleanup?.();
    }
    syncAndReport('draining');
    if (staggerMs > 0) await new Promise(r => setTimeout(r, staggerMs));
    for (const state of botStates) {
      if (!immediate && state.active) await new Promise(r => setTimeout(r, 80));
      const c = state.client;
      try { c?.end('squad drain'); } catch {}
      destroyClientStreams(c);
      state.active = state.loggedIn = state.worldReady = false;
    }
    chunkPool.purgeUnreferenced(0);
    stopped = true;
    clearInterval(reportTimer);
    eventLoop.disable();
    if (lifecycle.canTransition(SQUAD_STATES.STOPPED)) {
      lifecycle.transition(SQUAD_STATES.STOPPED, 'drained');
    }
    sendMessage({ type: 'stopped', status: snapshot() });
  }

  const staggerMs = Number(config.intervalMs) || 1200;
  botStates.forEach((state, idx) => {
    state.connectTimer = setTimeout(() => connectBot(state, idx), idx * staggerMs);
  });

  const reportTimer = setInterval(() => {
    sampleEventLoopWindow();
    syncAndReport('periodic');
  }, 2000);
  syncAndReport('started');

  return {
    snapshot,
    drain,
    syncAndReport,
    sampleEventLoopWindow,
    lifecycle,
    squad,
    chunkPool,
    budgetScheduler,
    botStates,
  };
}

if (require.main === module) {
  let active = null;
  let closing = false;
  const shutdown = async (immediate = false, staggerMs = 0) => {
    if (closing) return;
    closing = true;
    await active?.drain(immediate, staggerMs);
    process.exit(0);
  };
  const send = msg => {
    if (process.connected) process.send(msg, err => { if (err) shutdown(true); });
  };
  process.on('disconnect', () => shutdown(true));
  process.on('SIGTERM', () => shutdown());
  process.on('SIGINT', () => shutdown());
  process.on('message', msg => {
    if (closing) return;
    if (msg?.type === 'start' && !active) {
      active = startSquadWorker(msg.config, send);
    } else if (msg?.type === 'drain') {
      shutdown(msg.immediate === true, msg.staggerMs);
    } else if (msg?.type === 'status' && active) {
      send({ type: 'status', status: active.snapshot() });
    }
  });
}

module.exports = { startSquadWorker, destroyClientStreams };
