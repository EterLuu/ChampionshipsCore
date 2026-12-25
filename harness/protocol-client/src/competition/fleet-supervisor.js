const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { fork } = require('node:child_process');
const { setTimeout: delay } = require('node:timers/promises');
const { controlTimeoutMs, checkPidFile, removeStaleSocket } = require('./control');
const { BotRuntimeApiClient, confirmedDisabled } = require('./runtime-api');
const { SQUAD_STATES, SquadLifecycleStateMachine } = require('./state-machine');
const { FINALE_GAMES } = require('../packets');

function isBotActivelyInFinale(bot) {
  if (!bot || bot.active === false || bot.loggedIn === false) return false;
  if (bot.participant === true && (bot.finale === true || FINALE_GAMES.has(String(bot.game).toLowerCase()))) return true;
  const game = String(bot.game || '').toLowerCase();
  return FINALE_GAMES.has(game)
    && bot.role === 'PLAYER'
    && ['PREPARATION', 'COUNTDOWN', 'PROGRESS'].includes(bot.phase)
    && bot.stage !== 'SCHEDULE_COUNTDOWN'
    && bot.participant !== false;
}

function isSquadActivelyInFinale(entry) {
  return Boolean(
    entry && !entry.hibernated && !entry.draining
    && Array.isArray(entry.status?.bots)
    && entry.status.bots.some(isBotActivelyInFinale),
  );
}

function activeBots(entry) {
  return (entry.status?.bots || []).filter(b => b.active !== false && b.loggedIn !== false);
}

function isSquadExplicitNonParticipant(entry) {
  if (!entry || entry.hibernated || entry.draining) return false;
  const bots = activeBots(entry);
  return bots.length > 0 && bots.every(b => b.finale === true && b.participant === false);
}

function isSquadNonParticipatingForFinale(entry) {
  if (!entry || entry.hibernated || entry.draining || isSquadActivelyInFinale(entry)) return false;
  const bots = activeBots(entry);
  if (!Array.isArray(bots) || bots.length === 0) return false;
  return bots.every(b => b.participant !== true && (
    b.stage === 'SCHEDULE_COUNTDOWN'
    || String(b.game || '').toLowerCase() === 'event'
    || b.role === 'SPECTATOR'
    || b.participant === false
    || b.phase === 'WAITING'
  ));
}

function isSquadInNonFinaleActivity(entry) {
  if (!entry || entry.hibernated || entry.draining) return false;
  const bots = activeBots(entry);
  if (!Array.isArray(bots) || bots.length === 0) return false;
  return bots.some(b => {
    if (b.phase === 'VOTING') return true;
    const game = String(b.game || '').toLowerCase();
    return ['PREPARATION', 'COUNTDOWN', 'PROGRESS'].includes(b.phase)
      && Boolean(game) && game !== 'event' && !FINALE_GAMES.has(game);
  });
}

// Production Bot Fleet Supervisor:
// Pulls confirmed pure-bot squads assigned by Admin in cc-web, acquires
// credentials ONLY for assigned bots, waits for AuthBridge outbox ACK, spawns
// 1 isolated squad-worker per team, heartbeats two-level FSM status to cc-web,
// and exposes a local Unix control socket for `cc-botctl`.

function sanitizeRunnerId(raw) {
  const cleaned = String(raw || `cc-bot-fleet-${os.hostname()}`)
    .replace(/[^A-Za-z0-9._:-]/g, '-')
    .slice(0, 64);
  return cleaned || 'cc-bot-fleet';
}

function desired(squad) {
  return squad?.rosterConfirmed === true && ['ONLINE', 'STANDBY'].includes(squad.desiredState)
    && squad.members?.length > 0;
}

function squadSignature(squad) {
  const members = (squad.members || []).map(m => `${m.username}:${m.skillTier}`).join(',');
  return `${squad.voteAbstain === true}|${squad.changedAt || ''}|${squad.rosterFingerprint || ''}|${members}`;
}

function safeSend(child, payload, onError) {
  if (!child || !child.connected || typeof child.send !== 'function') return false;
  try {
    if (child.send.length >= 2) {
      child.send(payload, err => { if (err && onError) onError(err); });
    } else {
      child.send(payload);
    }
    return true;
  } catch (err) {
    if (onError) onError(err);
    return false;
  }
}

async function runBounded(items, concurrency, worker) {
  const queue = [...items];
  const runners = Array.from({ length: Math.min(concurrency, queue.length) }, async () => {
    while (queue.length > 0) {
      const next = queue.shift();
      if (next !== undefined) await worker(next);
    }
  });
  await Promise.all(runners);
}

class FleetSupervisor {
  constructor(config, deps = {}) {
    this.config = {
      runnerId: sanitizeRunnerId(config.runnerId),
      runnerVersion: config.runnerVersion || '0.1.0',
      mcHost: config.mcHost || 'proxy',
      mcPort: Number(config.mcPort) || 25565,
      version: config.version || '26.3',
      viewDistance: Number(config.viewDistance) || 4,
      pollIntervalMs: Number(config.pollIntervalMs) || 15000,
      heartbeatIntervalMs: Number(config.heartbeatIntervalMs) || 10000,
      reconnectDelayMs: Number(config.reconnectDelayMs) || 3000,
      intervalMs: Number(config.intervalMs) || 1200,
      drainTimeoutMs: Number(config.drainTimeoutMs) || 15000,
      shutdownTimeoutMs: 30000,
      workerStartupTimeoutMs: 15000,
      drainStaggerMs: 80,
      launchConcurrency: Number(config.launchConcurrency) || 4,
      finaleHibernateHoldMs: Number(config.finaleHibernateHoldMs) || 3000,
      workerMaxOldSpaceMb: Number(config.workerMaxOldSpaceMb) || 160,
      workerMaxSemiSpaceMb: Number(config.workerMaxSemiSpaceMb) || 8,
      controlSocket: config.controlSocket || null,
      pidFile: config.pidFile || null,
      ...config,
    };
    this.config.runnerId = sanitizeRunnerId(this.config.runnerId);
    this.api = deps.api || new BotRuntimeApiClient(this.config);
    this.forkImpl = deps.forkImpl || fork;
    this.lifecycle = new SquadLifecycleStateMachine('fleet', SQUAD_STATES.IDLE);
    this.squads = new Map();
    this.pendingDeactivations = new Set();
    this.revocations = new Map();
    this.revocationRequests = new Map();
    this.generation = 0;
    this.drainEpoch = 0;
    this.connections = new Set();
    this.lastManifest = null;
    this.lastError = null;
    this.stopping = false;
    this.pollTimer = null;
    this.heartbeatTimer = null;
    this.server = null;
  }

  async start() {
    checkPidFile(this.config.pidFile);
    if (this.config.controlSocket) await this.startControlServer(this.config.controlSocket);
    if (this.stopping) {
      this.server?.close();
      return;
    }
    if (this.config.pidFile) {
      fs.mkdirSync(path.dirname(this.config.pidFile), { recursive: true });
      fs.writeFileSync(this.config.pidFile, `${process.pid}\n`);
      this.ownsPid = true;
    }
    // Schedule periodic reconciliation and heartbeats immediately so slow
    // initial credential provisioning never starves heartbeats or shutdowns.
    this.pollTimer = setInterval(() => {
      this.reconcile().catch(err => { this.lastError = err.message; });
    }, this.config.pollIntervalMs);
    this.heartbeatTimer = setInterval(() => {
      this.publishHeartbeat().catch(err => { this.lastError = err.message; });
    }, this.config.heartbeatIntervalMs);
    await this.reconcile();
  }

  async startControlServer(socketPath) {
    fs.mkdirSync(path.dirname(socketPath), { recursive: true });
    await removeStaleSocket(socketPath);
    this.server = net.createServer(conn => {
      this.connections.add(conn);
      conn.once('close', () => this.connections.delete(conn));
      conn.on('error', () => conn.destroy());
      conn.setTimeout(5000, () => conn.destroy());
      let buf = '';
      conn.on('data', chunk => {
        buf += chunk.toString('utf8');
        if (buf.length > 8192) return conn.destroy();
        const nl = buf.indexOf('\n');
        if (nl < 0) return;
        const line = buf.slice(0, nl).trim();
        conn.removeAllListeners('data');
        conn.setTimeout(controlTimeoutMs(this.config.drainTimeoutMs, this.config.webRequestTimeoutMs));
        this.handleControlCommand(line)
          .then(res => conn.end(JSON.stringify(res) + '\n'))
          .catch(err => conn.end(JSON.stringify({ ok: false, error: err.message }) + '\n'));
      });
    });
    await new Promise((resolve, reject) => {
      this.server.on('error', err => {
        this.lastError = err.message;
        reject(err);
      });
      this.server.listen(socketPath, () => {
        try { fs.chmodSync(socketPath, 0o600); } catch {}
        resolve();
      });
    });
  }

  async handleControlCommand(raw) {
    let cmd = raw;
    let payload = {};
    try {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        payload = parsed;
        cmd = parsed.command || raw;
      }
    } catch {}
    switch (cmd) {
      case 'status':
        return { ok: true, status: this.status() };
      case 'reconcile':
        await this.reconcile();
        return { ok: !this.lastError, lastError: this.lastError, status: this.status() };
      case 'hibernate': {
        const target = payload.squad || payload.key || null;
        if (target) {
          const ok = await this.hibernateSquad(target, payload.reason || 'manual');
          return { ok, hibernated: ok ? [target] : [], status: this.status() };
        }
        if (payload.auto === true) {
          const res = await this.evaluateFinaleHibernation(Date.now());
          return { ok: true, ...res, status: this.status() };
        }
        const targets = [...this.squads.values()].filter(e => !e.hibernated && !e.draining).map(e => e.key);
        const results = await Promise.all(targets.map((k, i) =>
          this.hibernateSquad(k, payload.reason || 'manual', i * this.config.drainStaggerMs)));
        return { ok: true, hibernated: targets.filter((_, i) => results[i]), status: this.status() };
      }
      case 'wake': {
        const target = payload.squad || payload.key || null;
        const woken = await this.wakeHibernatedSquads(payload.reason || 'manual', target ? [target] : null);
        return { ok: true, woken, status: this.status() };
      }
      case 'drain':
        await this.drainAll(false);
        return { ok: true, status: this.status() };
      case 'stop':
        setImmediate(() => this.onStop ? this.onStop() : this.stop().catch(err => { this.lastError = err.message; }));
        return { ok: true, stopping: true };
      default:
        return { ok: false, error: `Unknown command: ${cmd}` };
    }
  }

  async reconcile() {
    if (this.stopping || this.drainingAll) return;
    if (this.polling) return this.reconciliation;
    const epoch = this.drainEpoch;
    const current = () => !this.stopping && epoch === this.drainEpoch;
    // Serialize manifest application, but allow a later poll to invalidate a
    // slow launch while credentials or AuthBridge acknowledgement are pending.
    const poll = this.applyManifest(current).finally(() => { this.polling = null; });
    this.polling = poll;
    this.reconciliation = poll.then(async launches => {
      await launches?.completion;
      if (!current()) return;
      await this.evaluateFinaleHibernation();
      this.refreshFleetState();
    }).catch(err => {
      this.lastError = err.message;
      if (current() && this.lifecycle.canTransition(SQUAD_STATES.DEGRADED)) {
        this.lifecycle.transition(SQUAD_STATES.DEGRADED, err.message);
      }
    });
    return this.reconciliation;
  }

  async applyManifest(current) {
    if (this.lifecycle.canTransition(SQUAD_STATES.POLLING_ROSTER)) {
      this.lifecycle.transition(SQUAD_STATES.POLLING_ROSTER, 'manifest-poll');
    }
    const manifest = await this.api.fetchManifest();
    if (!current()) return;
    this.lastManifest = {
      eventId: manifest.eventId,
      eventName: manifest.eventName,
      lifecycleStatus: manifest.lifecycleStatus,
      hasHumanTeams: manifest.hasHumanTeams,
      desiredState: manifest.desiredState,
      squadCount: manifest.squads.length,
      fetchedAt: new Date().toISOString(),
    };
    this.lastError = null;
    const wanted = new Map();
    for (const squad of manifest.squads) {
      const key = squad.deploymentId || `${squad.eventId}:${squad.teamId}`;
      if (desired(squad)) wanted.set(key, squad);
      else if (squad.desiredState === 'DRAINING' && !this.squads.has(key)) {
        this.pendingDeactivations.add(key);
      }
    }

    const retiring = [];
    for (const [key, entry] of this.squads) {
      const squad = wanted.get(key);
      if (!squad) {
        retiring.push(this.drainSquad(key, false, true, retiring.length * this.config.drainStaggerMs));
      } else if (entry.hibernated) {
        entry.squad = squad;
        entry.squadSig = squadSignature(squad);
      } else if (entry.squadSig !== squadSignature(squad)) {
        // Retain ownership while rotating. A simultaneous drain must still
        // find the old credentials, even if another deployment is slow.
        this.invalidate(entry);
        entry.rotating = true;
        const staggerMs = retiring.length * this.config.drainStaggerMs;
        retiring.push(this.serialize(entry, async () => {
          await this.closeWorker(entry, false, staggerMs);
          entry.rotating = false;
          if (!current() || entry.draining) return;
          entry.squad = squad;
          entry.squadSig = squadSignature(squad);
          entry.nextRetryAt = 0;
        }));
      } else {
        entry.squad = squad;
      }
    }
    await Promise.all(retiring);
    if (!current()) return;
    await Promise.all([...this.pendingDeactivations].map(key => this.revoke(key)));
    if (!current()) return;

    const launches = [];
    for (const [key, squad] of wanted) {
      if (this.pendingDeactivations.has(key)) continue;
      const entry = this.squads.get(key) || this.reserve(key, squad, squadSignature(squad));
      if (!desired(entry.squad) || entry.child || entry.restartTimer || entry.launching || entry.draining || entry.hibernated
          || entry.waking || Date.now() < entry.nextRetryAt) continue;
      entry.launching = true;
      launches.push({ entry, generation: entry.generation });
    }
    return { completion: runBounded(launches, this.config.launchConcurrency, ({ entry, generation }) => {
      if (current() && this.canLaunch(entry, generation)) return this.startLaunch(entry);
    }) };
  }

  reserve(key, squad, squadSig, restarts = 0) {
    const entry = {
      key, squad, squadSig, restarts, generation: ++this.generation,
      lifecycle: new SquadLifecycleStateMachine(key, SQUAD_STATES.POLLING_ROSTER),
      child: null, status: null, restartTimer: null, nextRetryAt: 0,
      launching: false, draining: false, hibernated: false, waking: false,
      hibernatedAt: null, hibernatedReason: null, lastError: null,
      transition: Promise.resolve(),
    };
    this.squads.set(key, entry);
    return entry;
  }

  // Intent changes invalidate the current generation synchronously. Side
  // effects (including revocation) finish in order before a replacement starts.
  serialize(entry, work) {
    const next = entry.transition.then(work);
    entry.transition = next.catch(err => { this.lastError = err.message; });
    return next;
  }

  invalidate(entry) {
    entry.generation = ++this.generation;
    entry.launching = entry.waking = false;
    entry.ackController?.abort();
    clearTimeout(entry.restartTimer);
    entry.restartTimer = null;
  }

  canLaunch(entry, generation) {
    return this.squads.get(entry.key) === entry && generation === entry.generation
      && !this.stopping && !entry.draining && !entry.rotating && !entry.hibernated && desired(entry.squad);
  }

  async launchSquad(key, squad, squadSig = squadSignature(squad), priorRestarts = 0) {
    if (this.stopping || this.drainingAll || !desired(squad)) return false;
    const entry = this.squads.get(key) || this.reserve(key, squad, squadSig, priorRestarts);
    if (entry.launching || entry.child || entry.waking || !this.canLaunch(entry, entry.generation)) return false;
    return this.startLaunch(entry);
  }

  startLaunch(entry) {
    const generation = entry.generation = ++this.generation;
    entry.launching = true;
    return this.serialize(entry, async () => {
      const current = () => this.canLaunch(entry, generation);
      const { key, squad } = entry;
      let requested = false;
      let started = false;
      try {
        if (!current()) return false;
        if (this.pendingDeactivations.has(key)) {
          if (!await this.revoke(key) || !current()) return false;
        }
        const fsm = entry.lifecycle = new SquadLifecycleStateMachine(key, SQUAD_STATES.POLLING_ROSTER);
        fsm.transition(SQUAD_STATES.PROVISIONING_CREDENTIALS, 'request-credentials');
        const usernames = squad.members.map(m => m.username);
        entry.revokedOnCancel = false;
        requested = true;
        const bundle = await this.api.requestCredentials({
          deploymentId: key, eventId: squad.eventId, teamId: squad.teamId,
          usernames, runnerId: this.config.runnerId,
        });
        if (!current()) return false;
        if (!bundle.outboxAcknowledged || bundle.outboxSynced === false) {
          entry.ackController = new AbortController();
          const ack = await this.api.waitForOutboxAck({
            pendingOutboxIds: bundle.pendingOutboxIds,
            outboxCursor: bundle.maxOutboxId ?? bundle.outboxCursor,
            usernames, signal: entry.ackController.signal,
          });
          if (!current()) return false;
          if (ack?.acknowledged !== true) throw new Error('AuthBridge outbox acknowledgement was not confirmed');
        }
        fsm.transition(SQUAD_STATES.CONNECTING, 'spawn-squad-worker');
        for (const state of [SQUAD_STATES.PROVISIONING_CREDENTIALS, SQUAD_STATES.CONNECTING]) {
          if (this.lifecycle.canTransition(state)) this.lifecycle.transition(state, 'squad-launch');
        }
        entry.lastError = null;
        await this.spawnWorker(entry, bundle.credentials, generation);
        started = current() && !!entry.child;
        return started;
      } catch (err) {
        if (current()) this.failed(entry, err.message);
        return false;
      } finally {
        entry.ackController = null;
        if (requested && !started && !current()) {
          entry.finishChild?.();
          await this.revoke(key, squad);
          entry.revokedOnCancel = true;
        }
        if (entry.generation === generation) entry.launching = false;
      }
    });
  }

  failed(entry, message) {
    entry.restarts++;
    entry.lastError = this.lastError = message;
    entry.nextRetryAt = Date.now() + Math.min(30000, 2000 * 2 ** Math.min(4, entry.restarts - 1));
    if (entry.lifecycle.canTransition(SQUAD_STATES.DEGRADED)) {
      entry.lifecycle.transition(SQUAD_STATES.DEGRADED, message);
    }
    this.refreshFleetState();
  }

  async spawnWorker(entry, credentials, generation) {
    const env = {
      ...Object.fromEntries(['PATH', 'LANG', 'TZ', 'TMPDIR', 'TMP', 'TEMP', 'CC_BOT_MAX_CACHED_CHUNKS']
        .filter(k => process.env[k] !== undefined).map(k => [k, process.env[k]])),
      MALLOC_ARENA_MAX: process.env.MALLOC_ARENA_MAX || '2',
      UV_THREADPOOL_SIZE: process.env.UV_THREADPOOL_SIZE || '2',
    };
    const execArgv = [
      `--max-old-space-size=${this.config.workerMaxOldSpaceMb}`,
      `--max-semi-space-size=${this.config.workerMaxSemiSpaceMb}`,
      '--expose-gc',
    ];
    const handle = this.forkImpl(require.resolve('./squad-worker'), [], {
      env,
      execArgv,
      stdio: ['ignore', 'ignore', 'pipe', 'ipc'],
    });
    // Native fork returns a handle synchronously. Install its error listener
    // in the same turn, including when an injected spawner resolves later.
    const child = typeof handle?.then === 'function' ? await handle : handle;
    entry.child = child;

    let finished = false;
    const teardown = (message, kill = false) => {
      if (finished) return;
      finished = true;
      clearTimeout(startup);
      if (kill) {
        try { child.kill('SIGKILL'); } catch {}
      }
      if (entry.child !== child) return;
      entry.child = null;
      entry.status = null;
      entry.idleSince = null;
      entry.finishChild = null;
      entry.onChildGone?.();
      if (!this.canLaunch(entry, generation)) return;
      this.failed(entry, message);
      entry.restartTimer = setTimeout(() => {
        entry.restartTimer = null;
        if (this.canLaunch(entry, generation)) {
          this.launchSquad(entry.key, entry.squad, entry.squadSig, entry.restarts)
            .catch(err => { this.lastError = err.message; });
        }
      }, Math.max(0, entry.nextRetryAt - Date.now()) + Math.floor(Math.random() * 1000));
      entry.restartTimer.unref();
    };
    const startup = setTimeout(() => teardown('worker startup timed out', true),
      this.config.workerStartupTimeoutMs);
    startup.unref();
    entry.finishChild = () => teardown('worker shutdown timed out', true);
    const onWorkerError = err => teardown(err?.message || 'worker IPC error', true);
    child.on('error', onWorkerError);
    child.once('exit', code => teardown(`worker exited with code ${code}`));
    child.once('disconnect', () => {
      if (this.canLaunch(entry, generation)) teardown('worker IPC disconnected', true);
    });
    child.stderr?.resume?.();
    child.on('message', msg => {
      if (finished || entry.child !== child || !this.canLaunch(entry, generation)) return;
      if (msg?.type !== 'status' || !msg.status?.squadState) return;
      clearTimeout(startup);
      entry.status = msg.status;
      const reported = msg.status.squadState;
      if (entry.lifecycle.canTransition(reported)) entry.lifecycle.transition(reported, 'worker-report');
      this.refreshFleetState();
      this.evaluateFinaleHibernation().catch(err => { this.lastError = err.message; });
    });
    if (!this.canLaunch(entry, generation)) return teardown('cancelled worker', true);
    const sent = safeSend(child, {
      type: 'start',
      config: {
        host: this.config.mcHost,
        port: this.config.mcPort,
        version: this.config.version,
        viewDistance: this.config.viewDistance,
        reconnectDelayMs: this.config.reconnectDelayMs,
        intervalMs: this.config.intervalMs,
        deploymentId: entry.squad.deploymentId || entry.key,
        eventId: entry.squad.eventId,
        teamId: entry.squad.teamId,
        teamName: entry.squad.teamName,
        strategyPreset: entry.squad.strategyPreset,
        voteAbstain: entry.squad.voteAbstain,
        members: entry.squad.members,
        credentials,
      },
    }, onWorkerError);
    if (!sent) onWorkerError();
  }

  async evaluateFinaleHibernation(now = Date.now()) {
    if (this.stopping || this.drainingAll) return { hibernated: [], woken: [] };
    const entries = [...this.squads.values()];
    if (entries.some(e => e.hibernated) && entries.some(isSquadInNonFinaleActivity)) {
      const woken = await this.wakeHibernatedSquads('non-finale-activity');
      return { hibernated: [], woken };
    }

    const sibling = entries.some(isSquadActivelyInFinale);
    const hibernated = [];
    let index = 0;
    await Promise.all(entries.map(async entry => {
      const explicit = isSquadExplicitNonParticipant(entry);
      const unanimous = explicit && activeBots(entry).length === entry.squad.members.length;
      if (!explicit && !(sibling && isSquadNonParticipatingForFinale(entry))) {
        entry.idleSince = null;
        return;
      }
      entry.idleSince ??= now;
      if (!unanimous && now - entry.idleSince < this.config.finaleHibernateHoldMs) return;
      const reason = explicit ? 'finale-non-participant' : 'sibling-finale-active';
      if (await this.hibernateSquad(entry.key, reason, index++ * this.config.drainStaggerMs)) hibernated.push(entry.key);
    }));
    return { hibernated, woken: [] };
  }

  async hibernateSquad(key, reason = 'manual', staggerMs = 0) {
    const entry = this.squads.get(key);
    if (!entry || (entry.hibernated && !entry.waking) || entry.draining || this.stopping) return false;
    this.invalidate(entry);
    entry.hibernated = true;
    entry.hibernatedAt = new Date().toISOString();
    entry.hibernatedReason = reason;
    return this.serialize(entry, async () => {
      await this.closeWorker(entry, false, staggerMs);
      if (entry.draining) return false;
      if (entry.lifecycle.canTransition(SQUAD_STATES.HIBERNATED)) {
        entry.lifecycle.transition(SQUAD_STATES.HIBERNATED, reason);
      }
      this.refreshFleetState();
      return true;
    });
  }

  async wakeHibernatedSquads(reason = 'manual', targetKeys = null) {
    if (this.stopping || this.drainingAll) return [];
    const toWake = [];
    for (const entry of this.squads.values()) {
      if (!entry.hibernated || entry.waking || entry.draining || !desired(entry.squad)) continue;
      if (targetKeys && !targetKeys.includes(entry.key)) continue;
      entry.waking = true;
      toWake.push({ entry, generation: entry.generation });
    }
    const woken = [];
    await runBounded(toWake, this.config.launchConcurrency, async ({ entry, generation }) => {
      await entry.transition;
      if (entry.generation !== generation || !entry.waking || this.stopping) return;
      entry.waking = false;
      if (!desired(entry.squad)) return;
      entry.hibernated = false;
      entry.hibernatedAt = entry.hibernatedReason = entry.idleSince = null;
      if (await this.startLaunch(entry)) woken.push(entry.key);
    });
    this.refreshFleetState();
    return woken;
  }

  refreshFleetState() {
    if (this.stopping || this.drainingAll) return;
    const states = [...this.squads.values()].map(e => e.lifecycle.state);
    if (!states.length) {
      if (!this.lifecycle.canTransition(SQUAD_STATES.IDLE)) this.lifecycle.transition(SQUAD_STATES.DRAINING, 'empty');
      if (this.lifecycle.canTransition(SQUAD_STATES.IDLE)) this.lifecycle.transition(SQUAD_STATES.IDLE, 'empty');
      return;
    }
    const activeStates = states.filter(s => s !== SQUAD_STATES.HIBERNATED);
    if (!activeStates.length) {
      if (this.lifecycle.canTransition(SQUAD_STATES.HIBERNATED)) {
        this.lifecycle.transition(SQUAD_STATES.HIBERNATED, 'all-hibernated');
      }
      return;
    }
    const target = activeStates.some(s => s === SQUAD_STATES.IN_MATCH) ? SQUAD_STATES.IN_MATCH
      : activeStates.some(s => s === SQUAD_STATES.TRANSFERRING_WORKER) ? SQUAD_STATES.TRANSFERRING_WORKER
      : activeStates.some(s => s === SQUAD_STATES.INTERMISSION) ? SQUAD_STATES.INTERMISSION
      : activeStates.every(s => s === SQUAD_STATES.LOBBY_READY) ? SQUAD_STATES.LOBBY_READY
      : activeStates.some(s => s === SQUAD_STATES.DEGRADED) ? SQUAD_STATES.DEGRADED
      : SQUAD_STATES.CONNECTING;
    if (this.lifecycle.canTransition(target)) this.lifecycle.transition(target, 'squad-aggregate');
  }

  async closeWorker(entry, immediate, staggerMs = 0) {
    const child = entry.child;
    if (!child) return;
    await new Promise(resolve => {
      let killTimer;
      const terminate = () => {
        if (entry.child !== child || killTimer) return;
        killTimer = setTimeout(() => entry.finishChild?.(), 2000);
        try { child.kill('SIGTERM'); } catch {}
      };
      const timer = setTimeout(terminate, staggerMs + (immediate ? 5000 : this.config.drainTimeoutMs));
      entry.onChildGone = () => {
        clearTimeout(timer);
        clearTimeout(killTimer);
        entry.onChildGone = null;
        resolve();
      };
      if (!safeSend(child, { type: 'drain', immediate, staggerMs }, terminate)) terminate();
    });
  }

  revoke(key, squad) {
    if (this.revocations.has(key)) return this.revocations.get(key);
    this.pendingDeactivations.add(key);
    if (squad) this.revocationRequests.set(key, {
      eventId: squad.eventId, teamId: squad.teamId, usernames: squad.members.map(m => m.username),
    });
    const request = { deploymentId: key, runnerId: this.config.runnerId, ...this.revocationRequests.get(key) };
    const flight = Promise.resolve().then(async () => {
      const result = await this.api.deactivateCredentials(request);
      if ((result?.status === 409 && !confirmedDisabled(result, request))
          || result?.ok === false || result?.disabled === false || result?.credentialsActive === true) {
        throw new Error('Credential deactivation was not confirmed');
      }
      this.pendingDeactivations.delete(key);
      this.revocationRequests.delete(key);
      return true;
    }).catch(err => {
      this.lastError = err.message;
      return false;
    }).finally(() => this.revocations.delete(key));
    this.revocations.set(key, flight);
    return flight;
  }

  drainSquad(key, immediate = false, deactivate = true, staggerMs = 0) {
    const entry = this.squads.get(key);
    if (!entry) return;
    entry.deactivate ||= deactivate;
    if (entry.draining) return entry.transition;
    this.invalidate(entry);
    entry.hibernated = false;
    entry.draining = true;
    if (entry.lifecycle.canTransition(SQUAD_STATES.DRAINING)) {
      entry.lifecycle.transition(SQUAD_STATES.DRAINING, immediate ? 'stop' : 'drain');
    }
    return this.serialize(entry, async () => {
      await this.closeWorker(entry, immediate, staggerMs);
      if (entry.deactivate && !entry.revokedOnCancel) await this.revoke(key, entry.squad);
      if (this.squads.get(key) === entry) this.squads.delete(key);
      this.refreshFleetState();
    });
  }

  drainAll(immediate = false) {
    if (this.drainingAll) return this.drainingAll;
    this.drainEpoch++;
    if (this.lifecycle.canTransition(SQUAD_STATES.DRAINING)) {
      this.lifecycle.transition(SQUAD_STATES.DRAINING, immediate ? 'stop-all' : 'drain-all');
    }
    this.drainingAll = Promise.all([...this.squads.keys()].map((key, i) =>
      this.drainSquad(key, immediate, true, i * this.config.drainStaggerMs)
    )).finally(() => {
      this.drainingAll = null;
      this.refreshFleetState();
    });
    return this.drainingAll;
  }

  async publishHeartbeat() {
    if (this.stopping || this.heartbeat || (!this.lastManifest && !this.squads.size)) return;
    await this.evaluateFinaleHibernation().catch(err => { this.lastError = err.message; });
    if (this.stopping || this.heartbeat) return;
    this.heartbeat = this.report([...this.squads.values()]).finally(() => { this.heartbeat = null; });
    return this.heartbeat;
  }

  async report(entries) {
    const p99Values = entries
      .filter(e => !e.hibernated)
      .map(e => e.status?.eventLoopP99Ms)
      .filter(v => Number.isFinite(v) && v >= 0);
    const fleetP99 = p99Values.length ? Math.max(...p99Values) : null;

    const deployments = entries.map(e => {
      const bots = e.hibernated
        ? e.squad.members.map(m => ({
          username: m.username,
          seat: m.seat,
          active: false,
          loggedIn: false,
          worldReady: false,
          matchState: 'HIBERNATED',
          lastError: null,
        }))
        : (e.status?.bots || e.squad.members.map(m => ({
          username: m.username,
          seat: m.seat,
          active: false,
          loggedIn: false,
          worldReady: false,
          matchState: 'LOBBY_STANDBY',
          lastError: null,
        })));
      return {
        deploymentId: e.squad.deploymentId || e.key,
        state: e.hibernated ? SQUAD_STATES.HIBERNATED : e.lifecycle.state,
        matchSubState: e.hibernated ? 'HIBERNATED' : (bots[0]?.matchState || null),
        onlineCount: e.hibernated ? 0 : bots.filter(b => b.active).length,
        authenticatedCount: e.hibernated ? 0 : bots.filter(b => b.active && b.loggedIn).length,
        currentGame: e.hibernated ? null : (bots.find(b => b.game)?.game || null),
        currentPhase: e.hibernated ? null : (bots.find(b => b.phase)?.phase || null),
        eventLoopP99Ms: e.hibernated ? null : (Number.isFinite(e.status?.eventLoopP99Ms) ? e.status.eventLoopP99Ms : null),
        members: bots.map(b => ({
          username: b.username,
          online: Boolean(b.active),
          authenticated: Boolean(b.active && b.loggedIn),
          state: b.matchState || null,
          lastError: b.lastError ? String(b.lastError).slice(0, 300) : null,
        })),
        lastError: e.lastError ? String(e.lastError).slice(0, 500) : null,
      };
    });

    await this.api.sendHeartbeat({
      runnerId: this.config.runnerId,
      runnerVersion: this.config.runnerVersion,
      eventLoopP99Ms: fleetP99,
      deployments,
    });
  }

  status() {
    return {
      pid: process.pid,
      runnerId: this.config.runnerId,
      fleetState: this.lifecycle.state,
      lifecycle: this.lifecycle.snapshot(),
      manifest: this.lastManifest,
      lastError: this.lastError,
      squads: [...this.squads.values()].map(e => ({
        key: e.key,
        deploymentId: e.squad.deploymentId || e.key,
        teamId: e.squad.teamId,
        teamName: e.squad.teamName,
        state: e.hibernated ? SQUAD_STATES.HIBERNATED : e.lifecycle.state,
        hibernated: Boolean(e.hibernated),
        hibernatedReason: e.hibernatedReason || null,
        restarts: e.restarts,
        lastError: e.lastError,
        lifecycle: e.lifecycle.snapshot(),
        worker: e.status,
      })),
    };
  }

  stop() {
    this.shutdown ??= this.finishShutdown();
    return this.shutdown;
  }

  async finishShutdown() {
    this.stopping = true;
    clearInterval(this.pollTimer);
    clearInterval(this.heartbeatTimer);
    const entries = [...this.squads.values()];
    const deadline = performance.now() + Number(this.config.shutdownTimeoutMs);
    const withinBudget = async work => {
      let timer;
      try {
        return await Promise.race([
          work.then(() => true),
          new Promise(resolve => {
            timer = setTimeout(() => resolve(false), Math.max(0, deadline - performance.now()));
          }),
        ]);
      } finally { clearTimeout(timer); }
    };
    // One stuck request must not consume other deployments' retry budgets.
    // revoke() coalesces calls while the previous attempt is in flight.
    const retryPending = () => {
      for (const key of this.pendingDeactivations) this.revoke(key);
    };
    retryPending();
    const retryTimer = setInterval(retryPending, 500);
    const drained = await withinBudget(this.drainAll(true)).finally(() => clearInterval(retryTimer));
    if (!drained) {
      for (const entry of this.squads.values()) {
        entry.finishChild?.();
        this.pendingDeactivations.add(entry.key);
      }
    }
    // Use the pre-drain roster so the final report includes removed deployments.
    const finalReport = (async () => {
      await this.heartbeat?.catch(() => {});
      if (typeof this.api.sendHeartbeat === 'function' && (entries.length || this.lastManifest)) {
        await this.report(entries.map(e => ({
          ...e, status: null, hibernated: false, lifecycle: { state: SQUAD_STATES.STOPPED },
        })));
      }
    })().catch(err => { this.lastError = err.message; });
    const retries = [...this.pendingDeactivations].map(async key => {
      let retryMs = 100;
      while (this.pendingDeactivations.has(key) && performance.now() < deadline) {
        if (await this.revoke(key)) break;
        await delay(Math.min(retryMs, Math.max(0, deadline - performance.now())));
        retryMs = Math.min(1000, retryMs * 2);
      }
    });
    await withinBudget(Promise.all([finalReport, ...retries]));
    for (const conn of this.connections) conn.destroy();
    if (this.server?.listening) await new Promise(resolve => this.server.close(resolve));
    if (this.ownsPid) {
      try {
        if (fs.readFileSync(this.config.pidFile, 'utf8').trim() === String(process.pid)) fs.unlinkSync(this.config.pidFile);
      } catch {}
    }
    this.lifecycle.transition(SQUAD_STATES.STOPPED, 'shutdown');
    if (!drained || this.pendingDeactivations.size) {
      throw new Error(`Shutdown deadline reached with ${this.pendingDeactivations.size} unresolved credential revocations`);
    }
  }
}

function configFromEnv(env = process.env) {
  const rawCidrs = env.CC_BOT_ALLOWED_CIDRS || env.CC_TEST_BOT_ALLOWED_CIDRS || '';
  const allowedCidrs = rawCidrs.split(',').map(s => s.trim()).filter(Boolean);
  return {
    runnerId: env.CC_BOT_RUNNER_ID || `cc-bot-fleet-${os.hostname()}`,
    runnerVersion: env.CC_BOT_RUNNER_VERSION || '0.1.0',
    webBaseUrl: env.CC_BOT_WEB_BASE_URL || env.CC_TEST_WEB_BASE_URL,
    webKeyId: env.CC_BOT_WEB_KEY_ID || env.CC_TEST_WEB_KEY_ID,
    webHmacSecret: env.CC_BOT_WEB_HMAC_SECRET || env.CC_TEST_WEB_HMAC_SECRET,
    allowInsecureWebHttp: (env.CC_BOT_WEB_ALLOW_INSECURE_HTTP || env.CC_TEST_WEB_ALLOW_INSECURE_HTTP) === 'true',
    webRequestTimeoutMs: Number(env.CC_BOT_WEB_REQUEST_TIMEOUT_MS) || 10000,
    allowedCidrs: allowedCidrs.length ? allowedCidrs : undefined,
    mcHost: env.CC_BOT_MC_HOST || env.CC_TEST_HOST || 'proxy',
    mcPort: Number(env.CC_BOT_MC_PORT || env.CC_TEST_PORT) || 25565,
    version: env.CC_BOT_VERSION || '26.3',
    viewDistance: Number(env.CC_BOT_VIEW_DISTANCE) || 4,
    pollIntervalMs: Number(env.CC_BOT_POLL_INTERVAL_MS) || 15000,
    heartbeatIntervalMs: Number(env.CC_BOT_HEARTBEAT_INTERVAL_MS) || 10000,
    shutdownTimeoutMs: Number(env.CC_BOT_SHUTDOWN_TIMEOUT_MS) || 30000,
    workerStartupTimeoutMs: Number(env.CC_BOT_WORKER_STARTUP_TIMEOUT_MS) || 15000,
    drainTimeoutMs: Number(env.CC_BOT_DRAIN_TIMEOUT_MS) || 15000,
    controlSocket: env.CC_BOT_CONTROL_SOCK || '/tmp/cc-bot.sock',
    pidFile: env.CC_BOT_PID_FILE || null,
  };
}

if (require.main === module) {
  const supervisor = new FleetSupervisor(configFromEnv());
  const shutdown = supervisor.onStop = async () => {
    try {
      await supervisor.stop();
      process.exit(0);
    } catch (err) {
      console.error(err.message);
      process.exit(1);
    }
  };
  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
  supervisor.start().catch(err => {
    console.error(err.stack || err.message);
    process.exit(2);
  });
}

module.exports = {
  FleetSupervisor,
  configFromEnv,
  squadSignature,
  FINALE_GAMES,
  isBotActivelyInFinale,
  isSquadActivelyInFinale,
  isSquadExplicitNonParticipant,
  isSquadNonParticipatingForFinale,
  isSquadInNonFinaleActivity,
};
