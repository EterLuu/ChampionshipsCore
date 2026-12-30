const { deriveLeaseSecret } = require('./lease-token');
const fs = require('node:fs');
const path = require('node:path');
const { runClients } = require('./clients');
const { credentialsFor, username } = require('./roster');
const { runShards } = require('./shards');
const { provisionBots, disableBots, testWebCredentials } = require('./web-bots');
const { CoreTestControl, RconClient } = require('./core-control');
const { phases, ChaosInjector } = require('./chaos');
const { AdaptiveTickGovernor } = require('./tick-governor');
const { chaosErrors, list } = require('./validation');
const { gameContract } = require('./matrix');
const { loadFeast } = require('./feast-menu');

const DEFAULTS = Object.freeze({
  mode: 'window',
  host: '127.0.0.1',
  port: 25565,
  version: '26.3',
  viewDistance: 2,
  count: 64,
  clientsPerProcess: 8,
  startIndex: 0,
  prefix: 'autobot',
  intervalMs: 2200,
  holdMs: 600000,
  reconnectAttempts: 3,
  reconnectDelayMs: 3000,
  password: 'TestPass123',
  action: 'idle',
  identityMode: 'offline',
  webRequestTimeoutMs: 10000,
  // Provisioning is published to the authentication bridge asynchronously.
  // Wait one bridge poll interval plus margin before the first login.
  webProvisionSettleMs: 15000,
  botPersistent: true,
  coreSessionMode: 'single',
  coreProfile: 'idle',
  coreStatusIntervalMs: 1000,
  coreTimeoutMs: 180000,
  coreRconTimeoutMs: 10000,
  disconnectDelayMs: 250,
});

function help() {
  console.log(`Championships Core protocol harness\n\nEnvironment:\n  CC_TEST_HOST, CC_TEST_PORT, CC_TEST_VERSION, CC_TEST_VIEW_DISTANCE\n  CC_TEST_COUNT, CC_TEST_START_INDEX, CC_TEST_PREFIX, CC_TEST_INTERVAL_MS, CC_TEST_HOLD_MS\n  CC_TEST_CLIENTS_PER_PROCESS=8\n  CC_TEST_RECONNECT_ATTEMPTS, CC_TEST_RECONNECT_DELAY_MS\n  CC_TEST_MODE=window|resident (default: window)\n  CC_TEST_ACTION=idle|look|walk|game|spectator-probe (bingo-walk is a legacy compatibility profile)\n  CC_TEST_VOTE_SLOT=0, CC_TEST_SUBMIT_SLOT=0 (window action slots)\n  CC_TEST_MENU_SLOT=0 (game equipment/weapon menu slot)\n  CC_TEST_ALLOW_WORLD_MUTATION=true (window, Core auto session or resident Feast menu)\n  CC_TEST_GAME=<game-token> (optional override for game detection)\n  CC_CONQUEST_MAP=/path/to/map.yml (FrostbiteConquest works)\n  CC_ROBOT_MAP=/path/to/map.yml (IAmNotARobot course)\n  CC_TEST_FEAST_MENU=/path/map.yml,/path/order-pool.yml (Crafting Feast cooks play the whole kitchen)\n  CC_TEST_FEAST_PRACTICE=blue_ice,... (dishes to make once before serving)\n  CC_TEST_IDENTITY_MODE=offline|cc-web\n  CC_TEST_WEB_BASE_URL, CC_BOT_HMAC_SECRET (fixed key ID cc-bot)\n  CC_TEST_BOT_ALLOWED_CIDRS (required to provision accounts)\n  CC_TEST_BOT_CREDENTIALS (optional pre-provisioned per-account credentials)\n  CC_TEST_WEB_DISABLE_ON_FINISH=true (optional; disables the provisioned slots)\n  CC_TEST_REPORT=/tmp/.../bots.json\n  CC_TEST_STOP_FILE=/tmp/.../finished\n  CC_TEST_COMMAND_FILE=/tmp/.../commands (single process; lines "<bot> <command>", replies in <file>.log)\n  CC_TEST_CORE_AUTO_SESSION=true
  CC_TEST_CORE_RCON_HOST, CC_TEST_CORE_RCON_PORT, CC_TEST_CORE_RCON_PASSWORD
  CC_TEST_CORE_SESSION_MODE=single|event|observe (observe waits for external commands and stop file)
  CC_CORE_HMAC_SECRET, CC_TEST_LEASE_TTL=3600 (offline automatic sessions)
  CC_TEST_TICK_GOVERNOR=true, CC_TEST_MIN_TPS=20, CC_TEST_MAX_TPS=100, CC_TEST_TPS_LADDER=20,40,60,80,100
  CC_TEST_WORLD_ROOT=/path/to/isolated/worlds (local map file audit)
  CC_TEST_VERIFY_UX_PROBES=true, CC_TEST_SPECTATOR_PROBE=true
  CC_TEST_DISCONNECT_BOT_LIMIT, CC_TEST_CHAOS_BOT_LIMIT=1, CC_TEST_VOID_PHASES, CC_TEST_DEATH_PHASES
  CC_TEST_CORE_GAME, CC_TEST_CORE_MAP, CC_TEST_CORE_PROFILE
  CC_TEST_CORE_EVENT_PROFILE, CC_TEST_CORE_DIFFICULTY, CC_TEST_CORE_REMIX
  CC_TEST_CORE_AUTO_RUN=true, CC_TEST_CORE_AUTO_STOP=true
  CC_TEST_CORE_STATUS_INTERVAL_MS, CC_TEST_CORE_TIMEOUT_MS, CC_TEST_CORE_RCON_TIMEOUT_MS
  CC_TEST_DISCONNECT_PHASE=... or CC_TEST_DISCONNECT_PHASES=phase,phase (CI fault injection)
  CC_TEST_DISCONNECT_DELAY_MS=250
  CC_TEST_EXPECT_PHASES=WAITING,PROGRESS,END
  CC_TEST_EXPECT_MECHANISMS=checkpoint,weapon-combat
  CC_TEST_EXPECT_ACTIONS=move,jump,attack
  CC_TEST_EXPECT_SERVER_EVIDENCE=block-change,scoreboard
  CC_TEST_EXPECT_RECONNECTS=1
  CC_TEST_EXPECT_RECONNECT_PHASES=PREPARATION,PROGRESS,END
  CC_TEST_EXPECT_SCORE_OBJECTIVE=points
  CC_TEST_EXPECT_SCORE_PACKETS=1
\nresident mode keeps idle Bot clients connected until the absolute stop file is created.\nIt is valid with CC_TEST_ACTION=idle, game or spectator-probe and a new CC_TEST_STOP_FILE. The Bot\nhandles proxy/AuthMe/Core login, server teleports, respawn and keep-alive; Core\ncontinues to own teams, game rules, scoring and the normal match lifecycle.\n\nOffline automatic sessions sign one lease per name. cc-web uses Core lease web.\n`);
}

function numberEnv(name, fallback, minimum) {
  const value = process.env[name];
  if (value == null || value === '') return fallback;
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < minimum) throw new Error(`invalid ${name}: ${value}`);
  return parsed;
}

// Unlike list(), keeps the case of file paths.
function words(value) {
  return (value || '').split(',').map(entry => entry.trim()).filter(Boolean);
}

function config() {
  const game = process.env.CC_TEST_GAME || process.env.CC_TEST_CORE_GAME || null;
  return {
    mode: process.env.CC_TEST_MODE || DEFAULTS.mode,
    host: process.env.CC_TEST_HOST || DEFAULTS.host,
    port: numberEnv('CC_TEST_PORT', DEFAULTS.port, 1),
    version: process.env.CC_TEST_VERSION || DEFAULTS.version,
    viewDistance: numberEnv('CC_TEST_VIEW_DISTANCE', DEFAULTS.viewDistance, 2),
    count: numberEnv('CC_TEST_COUNT', DEFAULTS.count, 1),
    clientsPerProcess: numberEnv('CC_TEST_CLIENTS_PER_PROCESS', DEFAULTS.clientsPerProcess, 1),
    startIndex: numberEnv('CC_TEST_START_INDEX', DEFAULTS.startIndex, 0),
    prefix: process.env.CC_TEST_PREFIX || DEFAULTS.prefix,
    intervalMs: numberEnv('CC_TEST_INTERVAL_MS', DEFAULTS.intervalMs, 0),
    holdMs: numberEnv('CC_TEST_HOLD_MS', DEFAULTS.holdMs, 1000),
    reconnectAttempts: numberEnv('CC_TEST_RECONNECT_ATTEMPTS', DEFAULTS.reconnectAttempts, 0),
    reconnectDelayMs: numberEnv('CC_TEST_RECONNECT_DELAY_MS', DEFAULTS.reconnectDelayMs, 0),
    password: process.env.CC_TEST_PASSWORD || DEFAULTS.password,
    action: process.env.CC_TEST_ACTION || (game || process.env.CC_TEST_MODE === 'resident' ? 'game' : DEFAULTS.action),
    game,
    voteSlot: numberEnv('CC_TEST_VOTE_SLOT', 0, 0),
    submitSlot: numberEnv('CC_TEST_SUBMIT_SLOT', 0, 0),
    menuSlot: numberEnv('CC_TEST_MENU_SLOT', 0, 0),
    allowWorldMutation: process.env.CC_TEST_ALLOW_WORLD_MUTATION === 'true',
    feast: process.env.CC_TEST_FEAST_MENU
      ? loadFeast(words(process.env.CC_TEST_FEAST_MENU), words(process.env.CC_TEST_FEAST_PRACTICE)) : null,
    identityMode: process.env.CC_TEST_IDENTITY_MODE || DEFAULTS.identityMode,
    webBaseUrl: process.env.CC_TEST_WEB_BASE_URL || null,
    ...testWebCredentials(),
    allowInsecureWebHttp: process.env.CC_TEST_WEB_ALLOW_INSECURE_HTTP === 'true',
    botAllowedCidrs: (process.env.CC_TEST_BOT_ALLOWED_CIDRS || '')
      .split(',').map(value => value.trim()).filter(Boolean),
    botPersistent: process.env.CC_TEST_BOT_PERSISTENT !== 'false',
    webDisableOnFinish: process.env.CC_TEST_WEB_DISABLE_ON_FINISH === 'true',
    webRequestTimeoutMs: numberEnv('CC_TEST_WEB_REQUEST_TIMEOUT_MS', DEFAULTS.webRequestTimeoutMs, 1000),
    webProvisionSettleMs: numberEnv('CC_TEST_WEB_PROVISION_SETTLE_MS', DEFAULTS.webProvisionSettleMs, 0),
    credentials: parseCredentials(process.env.CC_TEST_BOT_CREDENTIALS),
    worldRoot: process.env.CC_TEST_WORLD_ROOT,
    report: process.env.CC_TEST_REPORT || null,
    stopFile: process.env.CC_TEST_STOP_FILE || null,
    commandFile: process.env.CC_TEST_COMMAND_FILE || null,
    coreAutoSession: process.env.CC_TEST_CORE_AUTO_SESSION === 'true',
    coreSessionMode: process.env.CC_TEST_CORE_SESSION_MODE || DEFAULTS.coreSessionMode,
    coreGame: process.env.CC_TEST_CORE_GAME || null,
    coreMap: process.env.CC_TEST_CORE_MAP || null,
    coreProfile: process.env.CC_TEST_CORE_PROFILE || DEFAULTS.coreProfile,
    coreEventProfile: process.env.CC_TEST_CORE_EVENT_PROFILE || null,
    coreDifficulty: process.env.CC_TEST_CORE_DIFFICULTY || null,
    coreRemix: process.env.CC_TEST_CORE_REMIX || null,
    coreAutoRun: process.env.CC_TEST_CORE_AUTO_RUN !== 'false',
    coreAutoStop: process.env.CC_TEST_CORE_AUTO_STOP !== 'false',
    coreStatusIntervalMs: numberEnv('CC_TEST_CORE_STATUS_INTERVAL_MS', DEFAULTS.coreStatusIntervalMs, 100),
    coreTimeoutMs: numberEnv('CC_TEST_CORE_TIMEOUT_MS', DEFAULTS.coreTimeoutMs, 1000),
    coreRcon: {
      host: process.env.CC_TEST_CORE_RCON_HOST || null,
      port: numberEnv('CC_TEST_CORE_RCON_PORT', 25575, 1),
      password: process.env.CC_TEST_CORE_RCON_PASSWORD || null,
      timeoutMs: numberEnv('CC_TEST_CORE_RCON_TIMEOUT_MS', DEFAULTS.coreRconTimeoutMs, 1000),
    },
    verifyUxProbes: process.env.CC_TEST_VERIFY_UX_PROBES === 'true',
    spectatorProbe: process.env.CC_TEST_SPECTATOR_PROBE === 'true',
    leaseSecret: process.env.CC_CORE_HMAC_SECRET ? deriveLeaseSecret(process.env.CC_CORE_HMAC_SECRET) : null,
    leaseServerId: 'cc-core',
    leaseTtl: numberEnv('CC_TEST_LEASE_TTL', 3600, 1),
    tickGovernor: process.env.CC_TEST_TICK_GOVERNOR === 'true',
    minTps: numberEnv('CC_TEST_MIN_TPS', 20, 1),
    maxTps: numberEnv('CC_TEST_MAX_TPS', 100, 1),
    ladder: list(process.env.CC_TEST_TPS_LADDER || '20,40,60,80,100').map(Number),
    disconnectBotLimit: numberEnv('CC_TEST_DISCONNECT_BOT_LIMIT', null, 0),
    chaosBotLimit: numberEnv('CC_TEST_CHAOS_BOT_LIMIT', 1, 1),
    voidPhases: list(process.env.CC_TEST_VOID_PHASES),
    deathPhases: list(process.env.CC_TEST_DEATH_PHASES),
    disconnectPhase: process.env.CC_TEST_DISCONNECT_PHASE || null,
    disconnectPhases: (process.env.CC_TEST_DISCONNECT_PHASES || process.env.CC_TEST_DISCONNECT_PHASE || '')
      .split(',').map(value => value.trim().toUpperCase()).filter(Boolean),
    disconnectDelayMs: numberEnv('CC_TEST_DISCONNECT_DELAY_MS', DEFAULTS.disconnectDelayMs, 0),
    expectedPhases: process.env.CC_TEST_EXPECT_PHASES || null,
    expectedMechanisms: process.env.CC_TEST_EXPECT_MECHANISMS || null,
    expectedActions: process.env.CC_TEST_EXPECT_ACTIONS || null,
    expectedServerEvidence: process.env.CC_TEST_EXPECT_SERVER_EVIDENCE || null,
    expectedReconnects: process.env.CC_TEST_EXPECT_RECONNECTS == null ? null : numberEnv('CC_TEST_EXPECT_RECONNECTS', 0, 0),
    expectedReconnectPhases: process.env.CC_TEST_EXPECT_RECONNECT_PHASES || null,
    expectedScoreObjective: process.env.CC_TEST_EXPECT_SCORE_OBJECTIVE || null,
    expectedScorePackets: process.env.CC_TEST_EXPECT_SCORE_PACKETS == null ? null : numberEnv('CC_TEST_EXPECT_SCORE_PACKETS', 0, 0),
  };
}

function parseCredentials(value) {
  if (!value) return null;
  try {
    const parsed = JSON.parse(value);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error();
    return parsed;
  } catch {
    throw new Error('invalid CC_TEST_BOT_CREDENTIALS');
  }
}

function validateSettings(settings, exists = fs.existsSync) {
  if (!['window', 'resident', 'competition'].includes(settings.mode))
    throw new Error(`unsupported mode: ${settings.mode}`);
  if (!['idle', 'look', 'walk', 'game', 'bingo-walk', 'spectator-probe'].includes(settings.action))
    throw new Error(`unsupported action: ${settings.action}`);
  if (settings.action === 'game' && settings.game) {
    try { gameContract(settings.game); }
    catch { throw new Error(`unsupported CC_TEST_GAME: ${settings.game}`); }
  }
  if (settings.mode === 'resident' && !['idle', 'game', 'spectator-probe'].includes(settings.action))
    throw new Error('resident mode requires CC_TEST_ACTION=idle, game or spectator-probe');
  if (settings.mode === 'resident' && !settings.stopFile)
    throw new Error('resident mode requires CC_TEST_STOP_FILE');
  const disconnectPhases = settings.disconnectPhases || (settings.disconnectPhase ? [settings.disconnectPhase.toUpperCase()] : []);
  if (disconnectPhases.some(phase => !phases.includes(phase)))
    throw new Error(`unsupported disconnect phase: ${disconnectPhases.find(phase => !phases.includes(phase))}`);
  for (const phase of [...settings.voidPhases || [], ...settings.deathPhases || []])
    if (!phases.includes(phase)) throw new Error(`unsupported chaos phase: ${phase}`);
  for (const limit of [settings.disconnectBotLimit, settings.chaosBotLimit])
    if (limit != null && (!Number.isSafeInteger(limit) || limit < 0)) throw new Error('invalid chaos bot limit');
  if ((settings.tickGovernor || settings.voidPhases?.length || settings.deathPhases?.length)
      && (!settings.coreRcon?.host || !settings.coreRcon.password)) throw new Error('sandbox RCON is required');
  if (settings.identityMode !== undefined && !['offline', 'cc-web'].includes(settings.identityMode))
    throw new Error(`unsupported identity mode: ${settings.identityMode}`);
  if (settings.stopFile && (!path.isAbsolute(settings.stopFile) || exists(settings.stopFile)))
    throw new Error('stop file must be an absolute path which does not already exist');
  if (settings.commandFile && (!path.isAbsolute(settings.commandFile) || settings.count > settings.clientsPerProcess))
    throw new Error('CC_TEST_COMMAND_FILE requires an absolute path and a single client process');
  if (![settings.count, settings.startIndex, settings.clientsPerProcess].every(Number.isSafeInteger))
    throw new Error('count, start index and clients per process must be integers');
  if ([settings.voteSlot, settings.submitSlot, settings.menuSlot].some(value => value != null
      && (!Number.isSafeInteger(value) || value > 53)))
    throw new Error('window action slots must be integers between 0 and 53');
  if (settings.credentials) credentialsFor(settings, settings);
  if (settings.allowWorldMutation && settings.mode === 'resident' && !settings.coreAutoSession
      && !(settings.feast && settings.action === 'game' && (!settings.game || settings.game === 'craftingfeast')))
    throw new Error('CC_TEST_ALLOW_WORLD_MUTATION requires a window or Core automatic session or an explicit Feast menu');
  if (settings.coreAutoSession) {
    if (settings.mode !== 'resident') throw new Error('Core auto session requires CC_TEST_MODE=resident');
    if (!['idle', 'game', 'spectator-probe'].includes(settings.action))
      throw new Error('Core auto session requires CC_TEST_ACTION=idle, game or spectator-probe');
    if (settings.identityMode === 'offline') {
      if (Buffer.byteLength(settings.leaseSecret || '') < 32)
        throw new Error('offline sessions require 32+ byte CC_CORE_HMAC_SECRET');
    } else if (settings.identityMode !== 'cc-web') throw new Error('invalid automatic identity mode');
    if (settings.coreSessionMode === 'observe') {
      if (!/^[a-z0-9_]+$/.test(settings.prefix) || settings.count > 1024 || settings.count < 1
          || username(settings.prefix, settings.startIndex + settings.count - 1).length > 16
          || settings.startIndex < 0 || (settings.identityMode === 'cc-web' && settings.startIndex + settings.count > 64))
        throw new Error('invalid observation roster');
    } else if (settings.count !== 64 || settings.startIndex !== 0 || settings.prefix !== 'autobot')
      throw new Error('Core auto session requires the default 64-seat autobot00..autobot63 roster');
    if (!['single', 'event', 'observe'].includes(settings.coreSessionMode))
      throw new Error(`unsupported Core session mode: ${settings.coreSessionMode}`);
    if (settings.coreSessionMode === 'single' && (!settings.coreGame || !settings.coreMap))
      throw new Error('Core single session requires CC_TEST_CORE_GAME and CC_TEST_CORE_MAP');
    if (settings.coreSessionMode === 'event' && !settings.coreEventProfile)
      throw new Error('Core event session requires CC_TEST_CORE_EVENT_PROFILE');
    if (settings.coreRemix && !settings.coreDifficulty)
      throw new Error('CC_TEST_CORE_REMIX requires CC_TEST_CORE_DIFFICULTY');
    if (!settings.coreRcon.host || !settings.coreRcon.password)
      throw new Error('Core auto session requires CC_TEST_CORE_RCON_HOST and CC_TEST_CORE_RCON_PASSWORD');
    if (!settings.coreAutoRun && !settings.stopFile)
      throw new Error('Core auto session without auto-run requires an external stop file');
  }
}

function applyMatrixExpectations(settings) {
  if (!settings.coreAutoSession || settings.action !== 'game' || !settings.game) return settings;
  const contract = gameContract(settings.game);
  if (!settings.expectedPhases) settings.expectedPhases = 'WAITING,PROGRESS,END';
  if (!settings.expectedMechanisms) settings.expectedMechanisms = contract.mechanism;
  if (!settings.expectedActions)
    settings.expectedActions = (contract.signatureActions || contract.actions).join(',');
  if (!settings.expectedServerEvidence) settings.expectedServerEvidence = contract.serverEvidence.join(',');
  if (settings.expectedScorePackets == null) settings.expectedScorePackets = 1;
  if (!settings.expectedReconnectPhases && settings.disconnectPhases?.length)
    settings.expectedReconnectPhases = settings.disconnectPhases.join(',');
  if (settings.expectedReconnects == null && settings.expectedReconnectPhases)
    settings.expectedReconnects = settings.expectedReconnectPhases.split(',').filter(Boolean).length;
  return settings;
}

async function runBotProcesses(settings, signal,
  run = settings.count > settings.clientsPerProcess ? runShards : runClients, client = null) {
  const inject = settings.voidPhases?.length || settings.deathPhases?.length;
  if (!settings.tickGovernor && !inject) return run(settings, signal);
  const rcon = client ?? new RconClient(settings.coreRcon);
  const controller = new AbortController();
  const governor = settings.tickGovernor ? new AdaptiveTickGovernor(rcon, {
    minTps: settings.minTps, maxTps: settings.maxTps, ladder: settings.ladder,
    onFailure: error => controller.abort(error),
  }) : null;
  const chaos = inject ? new ChaosInjector(settings, rcon) : null;
  const interrupt = () => controller.abort(new Error('sandbox interrupted'));
  process.once('SIGINT', interrupt);
  process.once('SIGTERM', interrupt);
  try {
    await governor?.start();
    const report = await run({ ...settings,
      onTransition: chaos && (event => chaos.transition(event)),
      onSample: governor && (sample => governor.observe(sample)),
    }, signal ? AbortSignal.any([signal, controller.signal]) : controller.signal);
    if (governor) report.tickGovernor = governor.history;
    if (chaos) {
      const events = await chaos.finish();
      report.chaosEvents.push(...events);
      const failures = chaosErrors(report.players, events, settings);
      for (const [action, phases] of chaos.actions) {
        for (const phase of phases || []) {
          if (!events.some(e => e.action === action && e.phase === phase))
            failures.push(`missing ${action} injection in ${phase}`);
        }
      }
      if (failures.length) {
        report.success = report.validation.passed = false;
        report.validation.errors.push(...failures);
        report.fatalErrors.push(...failures.map(message => ({ message })));
      }
    }
    controller.signal.throwIfAborted();
    return report;
  } finally {
    process.removeListener('SIGINT', interrupt);
    process.removeListener('SIGTERM', interrupt);
    await governor?.stop();
  }
}

async function runCoreGame(settings, control, signal) {
  const poll = { timeoutMs: settings.coreTimeoutMs, intervalMs: settings.coreStatusIntervalMs, signal };
  await control.waitForReady(poll);
  if (!settings.coreAutoRun || settings.coreSessionMode === 'observe') return;
  signal.throwIfAborted();
  await control.run();
  const terminal = await control.waitForTerminal(poll);
  signal.throwIfAborted();
  fs.writeFileSync(settings.stopFile, JSON.stringify({
    state: terminal.state, at: new Date().toISOString(),
  }) + '\n', { flag: 'wx' });
}

async function prepareAccounts(settings, provision) {
  if (settings.identityMode !== 'cc-web' || settings.credentials) return;
  const provisioned = await provision(settings);
  settings.credentials = provisioned.credentials;
  settings.uuidMode = provisioned.uuidMode;
}

async function runWithCoreSession(settings, control = new CoreTestControl(settings), runBots = runBotProcesses,
  disable = disableBots, provision = provisionBots) {
  const controller = new AbortController();
  const pending = [];
  const failures = [];
  let owner;
  let report;
  try {
    owner = await control.start();
    await prepareAccounts(settings, provision);
    if (settings.identityMode === 'offline') await control.leaseOffline();
    else await control.leaseWeb();
    pending.push(runBots(settings, controller.signal));
    pending.push(runCoreGame(settings, control, controller.signal));
    [report] = await Promise.all(pending);
  } catch (error) {
    failures.push(error);
    controller.abort(error);
    if (pending.length && settings.stopFile) {
      try { fs.writeFileSync(settings.stopFile, error.message + '\n', { flag: 'wx' }); }
      catch (writeError) { if (writeError.code !== 'EEXIST') failures.push(writeError); }
    }
    await Promise.allSettled(pending);
  }
  if (owner && settings.coreAutoStop) {
    try { await control.stop(); } catch (error) { failures.push(error); }
  }
  if (owner && settings.webDisableOnFinish && settings.identityMode !== 'offline') {
    try {
      const current = await control.status();
      if (current.state !== 'NONE' && current.sessionId !== owner.sessionId)
        throw new Error('Refusing to disable accounts for a replacement session');
      await disable(settings);
    } catch (error) { failures.push(error); }
  }
  if (failures.length === 1) throw failures[0];
  if (failures.length) throw new AggregateError(failures, failures.map(error => error.message).join('; '));
  return report;
}

async function main() {
  if (process.argv.includes('--help')) { help(); return; }
  const settings = config();
  validateSettings(settings);
  applyMatrixExpectations(settings);
  if (settings.coreAutoSession) {
    const report = await runWithCoreSession(settings);
    writeReport(settings, report);
    if (!report.success) process.exitCode = 1;
    return;
  }
  await prepareAccounts(settings, provisionBots);
  let result;
  try {
    result = await runBotProcesses(settings);
    writeReport(settings, result);
  } finally {
    if (settings.webDisableOnFinish && settings.identityMode === 'cc-web')
      await disableBots(settings);
  }
  if (!result.success) process.exitCode = 1;
}

function writeReport(settings, result) {
  if (settings.report) {
    fs.mkdirSync(path.dirname(settings.report), { recursive: true });
    fs.writeFileSync(settings.report, `${JSON.stringify(result, null, 2)}\n`);
  }
  console.log(JSON.stringify(result));
}

if (require.main === module) main().catch(error => { console.error(error.stack || error); process.exitCode = 2; });

module.exports = { config, validateSettings, applyMatrixExpectations, runWithCoreSession, runBotProcesses };
