const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { fork } = require('node:child_process');
const { gameContract } = require('./matrix');
const { collectEvidence, validateReport } = require('./validation');
const { names, credentialsFor } = require('./roster');

function shardPlans(settings) {
  const plans = [];
  for (let offset = 0; offset < settings.count; offset += settings.clientsPerProcess) {
    plans.push({ startIndex: settings.startIndex + offset,
      count: Math.min(settings.clientsPerProcess, settings.count - offset) });
  }
  return plans;
}

function aggregateShards(settings, plans, reports, startedAt) {
  const total = { startedAt, finishedAt: new Date().toISOString(), host: settings.host,
    port: settings.port, count: settings.count, processCount: plans.length,
    connected: 0, loggedIn: 0, ended: 0, attempted: 0, reconnects: 0,
    deaths: 0, respawnRequests: 0, deathRespawns: 0, respawnPackets: 0, playLogins: 0,
    actionPackets: 0, teleportConfirmations: 0, authDialogSubmissions: 0, scorePackets: 0, injectedDisconnects: 0,
    mode: settings.mode, action: settings.action, identityMode: settings.identityMode, uuidMode: settings.uuidMode || null,
    viewDistance: settings.viewDistance, validation: { errors: [] },
    matrix: settings.action === 'game' && settings.game ? gameContract(settings.game) : null,
    activeAtFinish: 0, errors: [], fatalErrors: [], players: [], shards: [] };
  total.configuredHoldMs = settings.holdMs;
  for (let i = 0; i < plans.length; i += 1) {
    const report = reports[i];
    const plan = plans[i];
    const expected = names(settings, plan);
    const players = report?.players || [];
    const actual = new Set(players.map(p => p.name));
    const exactRoster = players.length === expected.length && expected.every(name => actual.has(name));
    const passed = report?.exitCode === 0 && report.success === true
      && report.validation?.passed !== false && !report.validation?.errors?.length
      && report.count === plan.count && exactRoster
      && players.every(p => p.loggedIn && p.activeAtFinish && p.worldReady && !p.deadAtFinish);
    if (!passed) total.fatalErrors.push({ shard: i, message: report?.workerError || 'worker failed or incomplete roster' });
    for (const key of ['connected', 'loggedIn', 'ended', 'attempted', 'reconnects',
      'actionPackets', 'teleportConfirmations', 'authDialogSubmissions', 'scorePackets', 'injectedDisconnects', 'activeAtFinish',
      'deaths', 'respawnRequests', 'deathRespawns', 'respawnPackets', 'playLogins'])
      total[key] += Number(report?.[key]) || 0;
    total.errors.push(...(report?.errors || []));
    total.fatalErrors.push(...(report?.fatalErrors || []));
    total.validation.errors.push(...(report?.validation?.errors || []).map(message => `shard ${i}: ${message}`));
    total.players.push(...players);
    total.shards.push({ ...plan, success: passed, exitCode: report?.exitCode,
      windowEndReason: report?.windowEndReason, windowElapsedMs: report?.windowElapsedMs,
      eventLoop: report?.eventLoop, workerError: report?.workerError });
  }
  Object.assign(total, collectEvidence(total.players));
  const validation = validateReport(total, settings);
  const errors = [...total.validation.errors, ...validation.errors];
  total.validation = { ...validation, errors, passed: errors.length === 0 };
  total.fatalErrors.push(...validation.errors.map(message => ({ message })));
  total.success = total.fatalErrors.length === 0 && total.activeAtFinish === settings.count;
  return total;
}

// A child has no Core/Web control path. Expectations apply once to the merged run.
function shardSettings(settings, plan, report, processes) {
  const client = {};
  for (const key of ['host', 'port', 'version', 'viewDistance', 'mode', 'prefix', 'identityMode', 'uuidMode',
    'reconnectAttempts', 'reconnectDelayMs', 'holdMs', 'stopFile', 'action', 'game', 'voteSlot', 'submitSlot',
    'menuSlot', 'disconnectPhases', 'disconnectDelayMs', 'allowWorldMutation', 'disconnectBotLimit',
    'feast', 'spectatorProbe', 'verifyUxProbes', 'chaosBotLimit', 'voidPhases', 'deathPhases']) client[key] = settings[key];
  client.feastOnly = settings.mode === 'resident' && !settings.coreAutoSession;
  return { ...client, ...plan, shard: true, report, rosterStartIndex: settings.startIndex,
    forwardTransitions: !!settings.onTransition, forwardSamples: !!settings.onSample,
    intervalMs: settings.intervalMs * processes,
    credentials: credentialsFor(settings, plan), password: settings.credentials ? undefined : settings.password };
}

async function runShards(settings, signal, forkImpl = fork) {
  const startedAt = new Date().toISOString();
  const plans = shardPlans(settings);
  const env = Object.fromEntries(['PATH', 'LANG', 'TZ', 'TMPDIR', 'TMP', 'TEMP', 'SystemRoot', 'CC_ROBOT_MAP', 'CC_CONQUEST_MAP']
    .filter(key => process.env[key] !== undefined).map(key => [key, process.env[key]]));
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'cc-test-workers-'));
  const allocations = plans.map((plan, i) =>
    shardSettings(settings, plan, path.join(directory, `worker-${i}.json`), plans.length));
  const children = new Set();
  const pending = new Map();
  const shutdownMs = settings.shardShutdownTimeoutMs ?? 5000;
  let escalation;
  const stop = () => {
    for (const [timer, resolve] of pending) {
      clearTimeout(timer);
      resolve({ workerError: 'coordinator interrupted' });
    }
    pending.clear();
    if (escalation || !children.size) return;
    escalation = setTimeout(() => {
      for (const child of children) child.kill('SIGKILL');
    }, shutdownMs);
    for (const child of children) child.kill('SIGTERM');
  };
  let interrupted = signal?.aborted || false;
  const interrupt = () => { interrupted = true; stop(); };
  signal?.addEventListener('abort', interrupt, { once: true });
  // Suite clients must remain online until the controller has restored the formal teams.
  if (!settings.deferShutdown) {
    process.once('SIGTERM', interrupt);
    process.once('SIGINT', interrupt);
  }
  try {
    const reports = await Promise.all(plans.map((plan, i) => new Promise(resolve => {
      if (interrupted) return resolve({ workerError: 'coordinator interrupted' });
      const timer = setTimeout(() => {
        pending.delete(timer);
        if (interrupted) { resolve({ workerError: 'coordinator interrupted' }); return; }
        const allocation = allocations[i];
        const child = forkImpl(require.resolve('./clients'), [], { env, stdio: ['ignore', 'ignore', 'pipe', 'ipc'] });
        children.add(child);
        // A child that has written its report and disconnected IPC can still
        // have a stuck stream keeping its event loop alive.
        let linger;
        const limitDrain = (graceMs = 0) => {
          if (!children.has(child)) return;
          clearTimeout(linger);
          linger = setTimeout(() => child.kill('SIGKILL'), graceMs + shutdownMs);
        };
        child.once('disconnect', () => limitDrain());
        if (settings.onViewers) {
          allocation.suite = true;
          const drive = message => {
            if (child.connected && message.indices.some(index =>
              index >= plan.startIndex && index < plan.startIndex + plan.count)) child.send(message);
          };
          settings.bus.on('drive', drive);
          child.once('exit', () => settings.bus.off('drive', drive));
        }
        let stderr = '';
        child.stderr.on('data', chunk => { stderr = (stderr + chunk.toString()).slice(-8192); });
        child.once('error', error => { resolve({ workerError: error.message }); });
        child.on('message', ({ event, sample, viewers, armed, applied, drainGraceMs }) => {
          if (Number.isFinite(drainGraceMs)) limitDrain(drainGraceMs);
          if (viewers) settings.onViewers(viewers);
          if (armed) settings.bus.emit(armed, applied);
          if (event) settings.onTransition?.(event);
          if (sample) settings.onSample?.(sample);
        });
        child.send(allocation);
        child.once('exit', (exitCode, signal) => {
          clearTimeout(linger);
          children.delete(child);
          if (!children.size) clearTimeout(escalation);
          try { resolve({ ...JSON.parse(fs.readFileSync(allocation.report, 'utf8')), exitCode }); }
          catch { resolve({ exitCode, workerError: stderr || `worker exited without report: ${signal || exitCode}` }); }
        });
      }, i * settings.intervalMs);
      pending.set(timer, resolve);
    })));
    return { ...aggregateShards(settings, plans, reports, startedAt), workerReports: directory };
  } finally {
    signal?.removeEventListener('abort', interrupt);
    process.removeListener('SIGTERM', interrupt);
    process.removeListener('SIGINT', interrupt);
    stop();
  }
}

module.exports = { shardPlans, shardSettings, aggregateShards, runShards };
