const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { fork } = require('node:child_process');
const { BotRuntimeApiClient } = require('./runtime-api');
const { SQUAD_STATES, SquadLifecycleStateMachine } = require('./state-machine');
const { FINALE_GAMES } = require('../packets');

function isBotActivelyInFinale(bot) {
  if (!bot) return false;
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

function isSquadExplicitNonParticipant(entry) {
  return Boolean(
    entry && !entry.hibernated && !entry.draining
    && Array.isArray(entry.status?.bots)
    && entry.status.bots.some(b => b.finale === true && b.participant === false),
  );
}

function isSquadNonParticipatingForFinale(entry) {
  if (!entry || entry.hibernated || entry.draining || isSquadActivelyInFinale(entry)) return false;
  const bots = entry.status?.bots;
  if (!Array.isArray(bots) || bots.length === 0) return false;
  return bots.every(b => (
    b.stage === 'SCHEDULE_COUNTDOWN'
    || String(b.game || '').toLowerCase() === 'event'
    || b.role === 'SPECTATOR'
    || b.participant === false
    || b.phase === 'WAITING'
  ));
}

function isSquadInNonFinaleActivity(entry) {
  if (!entry || entry.hibernated || entry.draining) return false;
  const bots = entry.status?.bots;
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

function squadSignature(squad) {
  const members = (squad.members || []).map(m => `${m.username}:${m.skillTier}`).join(',');
  return `${squad.changedAt || ''}|${squad.rosterFingerprint || ''}|${members}`;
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
      mcHost: config.mcHost || 'cc-bungeecord',
      mcPort: Number(config.mcPort) || 25566,
      version: config.version || '26.3',
      viewDistance: Number(config.viewDistance) || 4,
      pollIntervalMs: Number(config.pollIntervalMs) || 15000,
      heartbeatIntervalMs: Number(config.heartbeatIntervalMs) || 10000,
      reconnectDelayMs: Number(config.reconnectDelayMs) || 3000,
      intervalMs: Number(config.intervalMs) || 1200,
      drainTimeoutMs: Number(config.drainTimeoutMs) || 15000,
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
    this.finaleActiveSince = null;
    this.lastManifest = null;
    this.lastError = null;
    this.reconciling = false;
    this.stopping = false;
    this.pollTimer = null;
    this.heartbeatTimer = null;
    this.server = null;
  }

  async start() {
    this.stopping = false;
    if (this.config.pidFile) {
      fs.mkdirSync(path.dirname(this.config.pidFile), { recursive: true });
      fs.writeFileSync(this.config.pidFile, `${process.pid}\n`);
    }
    if (this.config.controlSocket) {
      await this.startControlServer(this.config.controlSocket);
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
    try { fs.unlinkSync(socketPath); } catch {}
    this.server = net.createServer(conn => {
      let buf = '';
      conn.on('data', chunk => {
        buf += chunk.toString('utf8');
        const nl = buf.indexOf('\n');
        if (nl < 0) return;
        const line = buf.slice(0, nl).trim();
        buf = buf.slice(nl + 1);
        this.handleControlCommand(line)
          .then(res => conn.end(JSON.stringify(res) + '\n'))
          .catch(err => conn.end(JSON.stringify({ ok: false, error: err.message }) + '\n'));
      });
    });
    await new Promise((resolve, reject) => {
      this.server.once('error', reject);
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
        return { ok: true, status: this.status() };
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
        const results = await Promise.all(targets.map(k => this.hibernateSquad(k, payload.reason || 'manual')));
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
        setImmediate(() => this.stop());
        return { ok: true, stopping: true };
      default:
        return { ok: false, error: `Unknown command: ${cmd}` };
    }
  }

  async reconcile() {
    if (this.reconciling || this.stopping) return;
    this.reconciling = true;
    try {
      if (this.lifecycle.canTransition(SQUAD_STATES.POLLING_ROSTER)) {
        this.lifecycle.transition(SQUAD_STATES.POLLING_ROSTER, 'manifest-poll');
      }
      const manifest = await this.api.fetchManifest();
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

      const byKey = new Map();
      const desiredOnlineKeys = new Set();
      const remoteDrainingKeys = new Set();
      for (const squad of manifest.squads) {
        const key = squad.deploymentId || `${squad.eventId}:${squad.teamId}`;
        byKey.set(key, squad);
        if ((squad.desiredState === 'ONLINE' || squad.desiredState === 'STANDBY') && squad.members.length > 0) {
          if (this.squads.has(key) || squad.rosterConfirmed !== false) {
            desiredOnlineKeys.add(key);
          }
        } else if (squad.desiredState === 'DRAINING') {
          remoteDrainingKeys.add(key);
        }
      }

      // 1) Process removals and drains FIRST so stop/drain actions are never blocked behind launches.
      const toDrain = [...this.squads.keys()].filter(key => !desiredOnlineKeys.has(key));
      await Promise.all(toDrain.map(key => this.drainSquad(key, false, true)));

      // Complete remote DRAINING deployments even if this supervisor cold-restarted with no local worker,
      // and retry any previously failed deactivation calls.
      for (const key of remoteDrainingKeys) {
        if (!this.squads.has(key)) this.pendingDeactivations.add(key);
      }
      for (const key of [...this.pendingDeactivations]) {
        if (desiredOnlineKeys.has(key)) {
          this.pendingDeactivations.delete(key);
          continue;
        }
        if (typeof this.api.deactivateCredentials === 'function') {
          try {
            await this.api.deactivateCredentials({
              deploymentId: key,
              runnerId: this.config.runnerId,
            });
            this.pendingDeactivations.delete(key);
          } catch (err) {
            this.lastError = err.message;
          }
        } else {
          this.pendingDeactivations.delete(key);
        }
      }

      // 2) Plan new launches, changed-signature rotations, and childless DEGRADED retries.
      const launches = [];
      const now = Date.now();
      for (const key of desiredOnlineKeys) {
        const squad = byKey.get(key);
        if (!squad) continue;
        const sig = squadSignature(squad);
        const existing = this.squads.get(key);
        if (!existing) {
          launches.push({ key, squad, sig, priorRestarts: 0 });
        } else if (existing.hibernated) {
          // Keep hibernated squads dormant until a non-finale event/vote or explicit wake.
          existing.squad = squad;
          existing.squadSig = sig;
        } else if (existing.squadSig !== sig && squad.rosterConfirmed !== false) {
          const priorRestarts = existing.restarts;
          await this.drainSquad(key, false, false);
          launches.push({ key, squad, sig, priorRestarts });
        } else if (
          !existing.child
          && !existing.restartTimer
          && !existing.launching
          && !existing.draining
          && !existing.hibernated
          && now >= (existing.nextRetryAt || 0)
        ) {
          const priorRestarts = existing.restarts;
          this.squads.delete(key);
          launches.push({ key, squad, sig, priorRestarts });
        }
      }

      await runBounded(launches, this.config.launchConcurrency, async item => {
        if (this.stopping) return;
        await this.launchSquad(item.key, item.squad, item.sig, item.priorRestarts);
      });

      await this.evaluateFinaleHibernation(Date.now());
      this.refreshFleetState();
    } catch (err) {
      this.lastError = err.message;
      if (this.lifecycle.canTransition(SQUAD_STATES.DEGRADED)) {
        this.lifecycle.transition(SQUAD_STATES.DEGRADED, err.message);
      }
    } finally {
      this.reconciling = false;
    }
  }

  async launchSquad(key, squad, squadSig, priorRestarts = 0) {
    if (this.stopping) return;
    const fsm = new SquadLifecycleStateMachine(key, SQUAD_STATES.POLLING_ROSTER);
    const entry = {
      key,
      squad,
      squadSig,
      lifecycle: fsm,
      child: null,
      status: null,
      restarts: priorRestarts,
      restartTimer: null,
      nextRetryAt: 0,
      launching: true,
      draining: false,
      hibernated: false,
      hibernatedAt: null,
      hibernatedReason: null,
      lastError: null,
    };
    this.squads.set(key, entry);

    try {
      fsm.transition(SQUAD_STATES.PROVISIONING_CREDENTIALS, 'request-credentials');
      const usernames = squad.members.map(m => m.username);
      const credBundle = await this.api.requestCredentials({
        deploymentId: squad.deploymentId || key,
        eventId: squad.eventId,
        teamId: squad.teamId,
        usernames,
        runnerId: this.config.runnerId,
      });
      if (!credBundle.outboxAcknowledged) {
        const ack = await this.api.waitForOutboxAck({
          pendingOutboxIds: credBundle.pendingOutboxIds,
          outboxCursor: credBundle.outboxCursor,
          usernames,
        });
        if (!ack || ack.acknowledged !== true) {
          throw new Error('AuthBridge outbox acknowledgement was not confirmed');
        }
      }

      if (entry.draining || this.stopping || this.squads.get(key) !== entry) return;
      fsm.transition(SQUAD_STATES.CONNECTING, 'spawn-squad-worker');
      if (this.lifecycle.canTransition(SQUAD_STATES.PROVISIONING_CREDENTIALS)) {
        this.lifecycle.transition(SQUAD_STATES.PROVISIONING_CREDENTIALS, 'squad-credentials');
      }
      if (this.lifecycle.canTransition(SQUAD_STATES.CONNECTING)) {
        this.lifecycle.transition(SQUAD_STATES.CONNECTING, 'squad-connecting');
      }
      entry.launching = false;
      this.spawnWorker(entry, credBundle.credentials);
    } catch (err) {
      entry.launching = false;
      entry.restarts += 1;
      entry.lastError = err.message;
      this.lastError = err.message;
      const backoff = Math.min(30000, 2000 * (2 ** Math.min(4, entry.restarts - 1)));
      entry.nextRetryAt = Date.now() + backoff;
      if (fsm.canTransition(SQUAD_STATES.DEGRADED)) {
        fsm.transition(SQUAD_STATES.DEGRADED, err.message);
      }
      this.refreshFleetState();
    }
  }

  spawnWorker(entry, credentials) {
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
    const child = this.forkImpl(require.resolve('./squad-worker'), [], {
      env,
      execArgv,
      stdio: ['ignore', 'ignore', 'pipe', 'ipc'],
    });
    entry.child = child;

    const onWorkerError = err => {
      if (this.squads.get(entry.key) !== entry) return;
      entry.lastError = err?.message || 'worker IPC error';
      this.lastError = entry.lastError;
    };
    child.on('error', onWorkerError);

    child.on('message', msg => {
      if (this.squads.get(entry.key) !== entry || entry.hibernated) return;
      if (msg?.type === 'status' || msg?.type === 'stopped') {
        entry.status = msg.status;
        const reported = msg.status?.squadState;
        if (reported && entry.lifecycle.canTransition(reported)) {
          entry.lifecycle.transition(reported, 'worker-report');
        }
        this.refreshFleetState();
        this.evaluateFinaleHibernation(Date.now()).catch(err => { this.lastError = err.message; });
      }
    });

    child.once('exit', code => {
      if (entry.child === child) entry.child = null;
      if (this.squads.get(entry.key) !== entry) return;
      if (entry.hibernated) {
        if (entry.lifecycle.canTransition(SQUAD_STATES.HIBERNATED)) {
          entry.lifecycle.transition(SQUAD_STATES.HIBERNATED, entry.hibernatedReason || 'hibernated');
        }
        this.refreshFleetState();
        return;
      }
      if (entry.draining || this.stopping) {
        if (entry.lifecycle.canTransition(SQUAD_STATES.STOPPED)) {
          entry.lifecycle.transition(SQUAD_STATES.STOPPED, `exit-${code}`);
        }
        this.refreshFleetState();
        return;
      }
      entry.restarts += 1;
      entry.lastError = `worker exited with code ${code}`;
      if (entry.lifecycle.canTransition(SQUAD_STATES.DEGRADED)) {
        entry.lifecycle.transition(SQUAD_STATES.DEGRADED, `worker-crash-${code}`);
      }
      const backoff = Math.min(30000, 2000 * (2 ** Math.min(4, entry.restarts - 1))) + Math.floor(Math.random() * 1000);
      entry.restartTimer = setTimeout(() => {
        entry.restartTimer = null;
        if (entry.draining || this.stopping || this.squads.get(entry.key) !== entry) return;
        this.launchSquad(entry.key, entry.squad, entry.squadSig, entry.restarts).catch(err => {
          entry.lastError = err.message;
          this.lastError = err.message;
        });
      }, backoff);
      this.refreshFleetState();
    });

    safeSend(child, {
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
  }

  async evaluateFinaleHibernation(now = Date.now()) {
    if (this.stopping) return { hibernated: [], woken: [] };
    const entries = [...this.squads.values()];
    const hasHibernated = entries.some(e => e.hibernated);
    if (hasHibernated && entries.some(isSquadInNonFinaleActivity)) {
      this.finaleActiveSince = null;
      const woken = await this.wakeHibernatedSquads('non-finale-activity');
      return { hibernated: [], woken };
    }

    const toHibernate = new Map();
    for (const entry of entries) {
      if (isSquadExplicitNonParticipant(entry)) {
        toHibernate.set(entry.key, 'finale-non-participant');
      }
    }

    const anySiblingInFinale = entries.some(isSquadActivelyInFinale);
    if (anySiblingInFinale) {
      this.finaleActiveSince ??= now;
      if (now - this.finaleActiveSince >= this.config.finaleHibernateHoldMs) {
        for (const entry of entries) {
          if (!toHibernate.has(entry.key) && isSquadNonParticipatingForFinale(entry)) {
            toHibernate.set(entry.key, 'sibling-finale-active');
          }
        }
      }
    } else {
      this.finaleActiveSince = null;
    }

    const hibernated = [];
    await Promise.all([...toHibernate.entries()].map(async ([key, reason]) => {
      const ok = await this.hibernateSquad(key, reason);
      if (ok) hibernated.push(key);
    }));
    return { hibernated, woken: [] };
  }

  async hibernateSquad(key, reason = 'manual') {
    const entry = this.squads.get(key);
    if (!entry || entry.hibernated || entry.draining) return false;
    entry.hibernated = true;
    entry.hibernatedAt = new Date().toISOString();
    entry.hibernatedReason = reason;
    if (entry.restartTimer) { clearTimeout(entry.restartTimer); entry.restartTimer = null; }
    if (entry.lifecycle.canTransition(SQUAD_STATES.HIBERNATED)) {
      entry.lifecycle.transition(SQUAD_STATES.HIBERNATED, reason);
    }
    const child = entry.child;
    if (child) {
      const timeoutMs = this.config.drainTimeoutMs;
      await new Promise(resolve => {
        let killTimer = null;
        const done = () => {
          clearTimeout(termTimer);
          if (killTimer) clearTimeout(killTimer);
          resolve();
        };
        child.once('exit', done);
        const termTimer = setTimeout(() => {
          try { child.kill('SIGTERM'); } catch {}
          killTimer = setTimeout(() => {
            try { child.kill('SIGKILL'); } catch {}
            done();
          }, 2000);
        }, timeoutMs);
        if (!safeSend(child, { type: 'drain', immediate: false })) {
          try { child.kill('SIGTERM'); } catch {}
        }
      });
    }
    entry.status = null;
    this.refreshFleetState();
    return true;
  }

  async wakeHibernatedSquads(reason = 'manual', targetKeys = null) {
    const targetSet = Array.isArray(targetKeys) ? new Set(targetKeys) : null;
    const toWake = [];
    for (const entry of this.squads.values()) {
      if (!entry.hibernated || entry.draining) continue;
      if (targetSet && !targetSet.has(entry.key)) continue;
      entry.hibernated = false;
      entry.hibernatedAt = null;
      entry.hibernatedReason = null;
      toWake.push({
        key: entry.key,
        squad: entry.squad,
        sig: entry.squadSig,
        priorRestarts: entry.restarts,
      });
    }
    for (const item of toWake) {
      this.squads.delete(item.key);
    }
    await runBounded(toWake, this.config.launchConcurrency, async item => {
      if (this.stopping) return;
      await this.launchSquad(item.key, item.squad, item.sig, item.priorRestarts);
    });
    this.refreshFleetState();
    return toWake.map(item => item.key);
  }

  refreshFleetState() {
    if (this.stopping) return;
    const states = [...this.squads.values()].map(e => e.lifecycle.state);
    if (!states.length) {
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

  async drainSquad(key, immediate = false, deactivate = true) {
    const entry = this.squads.get(key);
    if (!entry) return;
    entry.hibernated = false;
    entry.draining = true;
    if (entry.restartTimer) { clearTimeout(entry.restartTimer); entry.restartTimer = null; }
    if (entry.lifecycle.canTransition(SQUAD_STATES.DRAINING)) {
      entry.lifecycle.transition(SQUAD_STATES.DRAINING, immediate ? 'stop' : 'drain');
    }
    const child = entry.child;
    if (child) {
      const timeoutMs = immediate ? 5000 : this.config.drainTimeoutMs;
      await new Promise(resolve => {
        let killTimer = null;
        const done = () => {
          clearTimeout(termTimer);
          if (killTimer) clearTimeout(killTimer);
          resolve();
        };
        child.once('exit', done);
        const termTimer = setTimeout(() => {
          try { child.kill('SIGTERM'); } catch {}
          killTimer = setTimeout(() => {
            try { child.kill('SIGKILL'); } catch {}
            done();
          }, 2000);
        }, timeoutMs);
        if (!safeSend(child, { type: 'drain', immediate })) {
          try { child.kill('SIGTERM'); } catch {}
        }
      });
    }
    if (deactivate && typeof this.api.deactivateCredentials === 'function') {
      const deploymentId = entry.squad.deploymentId || key;
      const usernames = entry.squad.members.map(m => m.username);
      try {
        await this.api.deactivateCredentials({
          deploymentId,
          eventId: entry.squad.eventId,
          teamId: entry.squad.teamId,
          usernames,
          runnerId: this.config.runnerId,
        });
        this.pendingDeactivations.delete(deploymentId);
      } catch (err) {
        this.lastError = err.message;
        this.pendingDeactivations.add(deploymentId);
      }
    }
    if (this.squads.get(key) === entry) {
      this.squads.delete(key);
    }
  }

  async drainAll(immediate = false) {
    if (this.lifecycle.canTransition(SQUAD_STATES.DRAINING)) {
      this.lifecycle.transition(SQUAD_STATES.DRAINING, immediate ? 'stop-all' : 'drain-all');
    }
    await Promise.all([...this.squads.keys()].map(k => this.drainSquad(k, immediate, true)));
    if (this.lifecycle.canTransition(SQUAD_STATES.IDLE)) {
      this.lifecycle.transition(SQUAD_STATES.IDLE, 'drained');
    }
  }

  async publishHeartbeat() {
    if (!this.lastManifest && !this.squads.size) return;
    await this.evaluateFinaleHibernation(Date.now()).catch(err => { this.lastError = err.message; });
    const p99Values = [...this.squads.values()]
      .filter(e => !e.hibernated)
      .map(e => e.status?.eventLoopP99Ms)
      .filter(v => Number.isFinite(v) && v >= 0);
    const fleetP99 = p99Values.length ? Math.max(...p99Values) : null;

    const deployments = [...this.squads.values()].map(e => {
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
        authenticatedCount: e.hibernated ? 0 : bots.filter(b => b.loggedIn).length,
        currentGame: e.hibernated ? null : (bots.find(b => b.game)?.game || null),
        currentPhase: e.hibernated ? null : (bots.find(b => b.phase)?.phase || null),
        eventLoopP99Ms: e.hibernated ? null : (Number.isFinite(e.status?.eventLoopP99Ms) ? e.status.eventLoopP99Ms : null),
        members: bots.map(b => ({
          username: b.username,
          online: Boolean(b.active),
          authenticated: Boolean(b.loggedIn),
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

  async stop() {
    if (this.stopping) return;
    this.stopping = true;
    if (this.pollTimer) clearInterval(this.pollTimer);
    if (this.heartbeatTimer) clearInterval(this.heartbeatTimer);
    await this.drainAll(true);
    if (this.server) {
      await new Promise(resolve => this.server.close(() => resolve()));
      if (this.config.controlSocket) {
        try { fs.unlinkSync(this.config.controlSocket); } catch {}
      }
    }
    if (this.config.pidFile) {
      try { fs.unlinkSync(this.config.pidFile); } catch {}
    }
    if (this.lifecycle.canTransition(SQUAD_STATES.STOPPED)) {
      this.lifecycle.transition(SQUAD_STATES.STOPPED, 'shutdown');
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
    mcHost: env.CC_BOT_MC_HOST || env.CC_TEST_HOST || 'cc-bungeecord',
    mcPort: Number(env.CC_BOT_MC_PORT || env.CC_TEST_PORT) || 25566,
    version: env.CC_BOT_VERSION || '26.3',
    viewDistance: Number(env.CC_BOT_VIEW_DISTANCE) || 4,
    pollIntervalMs: Number(env.CC_BOT_POLL_INTERVAL_MS) || 15000,
    heartbeatIntervalMs: Number(env.CC_BOT_HEARTBEAT_INTERVAL_MS) || 10000,
    drainTimeoutMs: Number(env.CC_BOT_DRAIN_TIMEOUT_MS) || 15000,
    controlSocket: env.CC_BOT_CONTROL_SOCK || '/tmp/cc-bot.sock',
    pidFile: env.CC_BOT_PID_FILE || null,
  };
}

if (require.main === module) {
  const supervisor = new FleetSupervisor(configFromEnv());
  const shutdown = async () => {
    await supervisor.stop();
    process.exit(0);
  };
  process.once('SIGTERM', shutdown);
  process.once('SIGINT', shutdown);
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
