const fs = require('node:fs');
const path = require('node:path');
const { runClients } = require('./clients');
const { credentialsFor } = require('./roster');
const { runShards } = require('./shards');
const { provisionBots, disableBots } = require('./web-bots');
const { CoreTestControl } = require('./core-control');
const { gameContract } = require('./matrix');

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
  console.log(`Championships Core protocol harness\n\nEnvironment:\n  CC_TEST_HOST, CC_TEST_PORT, CC_TEST_VERSION, CC_TEST_VIEW_DISTANCE\n  CC_TEST_COUNT, CC_TEST_START_INDEX, CC_TEST_PREFIX, CC_TEST_INTERVAL_MS, CC_TEST_HOLD_MS\n  CC_TEST_CLIENTS_PER_PROCESS=8\n  CC_TEST_RECONNECT_ATTEMPTS, CC_TEST_RECONNECT_DELAY_MS\n  CC_TEST_MODE=window|resident (default: window)\n  CC_TEST_ACTION=idle|look|walk|game (bingo-walk is a legacy compatibility profile)\n  CC_TEST_VOTE_SLOT=0, CC_TEST_SUBMIT_SLOT=0 (window action slots)\n  CC_TEST_MENU_SLOT=0 (game equipment/weapon menu slot)\n  CC_TEST_ALLOW_WORLD_MUTATION=true (CI/window or Core automatic session only)\n  CC_TEST_GAME=<game-token> (optional override for game detection)\n  CC_TEST_IDENTITY_MODE=offline|cc-web\n  CC_TEST_WEB_BASE_URL, CC_TEST_WEB_KEY_ID, CC_TEST_WEB_HMAC_SECRET\n  CC_TEST_BOT_ALLOWED_CIDRS (required to provision accounts)\n  CC_TEST_BOT_CREDENTIALS (optional pre-provisioned per-account credentials)\n  CC_TEST_WEB_DISABLE_ON_FINISH=true (optional; disables the provisioned slots)\n  CC_TEST_REPORT=/tmp/.../bots.json\n  CC_TEST_STOP_FILE=/tmp/.../finished\n  CC_TEST_CORE_AUTO_SESSION=true
  CC_TEST_CORE_RCON_HOST, CC_TEST_CORE_RCON_PORT, CC_TEST_CORE_RCON_PASSWORD
  CC_TEST_CORE_SESSION_MODE=single|event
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
\nresident mode keeps idle Bot clients connected until the absolute stop file is created.\nIt is valid with CC_TEST_ACTION=idle or game and a new CC_TEST_STOP_FILE. The Bot\nhandles proxy/AuthMe/Core login, server teleports, respawn and keep-alive; Core\ncontinues to own teams, game rules, scoring and the normal match lifecycle.\n\nCore should obtain leases with "/cc game test lease web" after creating the session.\n`);
}

function numberEnv(name, fallback, minimum) {
  const value = process.env[name];
  if (value == null || value === '') return fallback;
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < minimum) throw new Error(`invalid ${name}: ${value}`);
  return parsed;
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
    identityMode: process.env.CC_TEST_IDENTITY_MODE || DEFAULTS.identityMode,
    webBaseUrl: process.env.CC_TEST_WEB_BASE_URL || null,
    webKeyId: process.env.CC_TEST_WEB_KEY_ID || null,
    webHmacSecret: process.env.CC_TEST_WEB_HMAC_SECRET || null,
    allowInsecureWebHttp: process.env.CC_TEST_WEB_ALLOW_INSECURE_HTTP === 'true',
    botAllowedCidrs: (process.env.CC_TEST_BOT_ALLOWED_CIDRS || '')
      .split(',').map(value => value.trim()).filter(Boolean),
    botPersistent: process.env.CC_TEST_BOT_PERSISTENT !== 'false',
    webDisableOnFinish: process.env.CC_TEST_WEB_DISABLE_ON_FINISH === 'true',
    webRequestTimeoutMs: numberEnv('CC_TEST_WEB_REQUEST_TIMEOUT_MS', DEFAULTS.webRequestTimeoutMs, 1000),
    webProvisionSettleMs: numberEnv('CC_TEST_WEB_PROVISION_SETTLE_MS', DEFAULTS.webProvisionSettleMs, 0),
    credentials: parseCredentials(process.env.CC_TEST_BOT_CREDENTIALS),
    report: process.env.CC_TEST_REPORT || null,
    stopFile: process.env.CC_TEST_STOP_FILE || null,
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
  if (!['window', 'resident'].includes(settings.mode))
    throw new Error(`unsupported mode: ${settings.mode}`);
  if (!['idle', 'look', 'walk', 'game', 'bingo-walk'].includes(settings.action))
    throw new Error(`unsupported action: ${settings.action}`);
  if (settings.action === 'game' && settings.game) {
    try { gameContract(settings.game); }
    catch { throw new Error(`unsupported CC_TEST_GAME: ${settings.game}`); }
  }
  if (settings.mode === 'resident' && !['idle', 'game'].includes(settings.action))
    throw new Error('resident mode requires CC_TEST_ACTION=idle or game');
  if (settings.mode === 'resident' && !settings.stopFile)
    throw new Error('resident mode requires CC_TEST_STOP_FILE');
  const disconnectPhases = settings.disconnectPhases || (settings.disconnectPhase ? [settings.disconnectPhase.toUpperCase()] : []);
  if (disconnectPhases.some(phase => !['WAITING', 'VOTING', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'END'].includes(phase)))
    throw new Error(`unsupported disconnect phase: ${disconnectPhases.find(phase => !['WAITING', 'VOTING', 'PREPARATION', 'COUNTDOWN', 'PROGRESS', 'END'].includes(phase))}`);
  if (settings.identityMode !== undefined && !['offline', 'cc-web'].includes(settings.identityMode))
    throw new Error(`unsupported identity mode: ${settings.identityMode}`);
  if (settings.stopFile && (!path.isAbsolute(settings.stopFile) || exists(settings.stopFile)))
    throw new Error('stop file must be an absolute path which does not already exist');
  if (![settings.count, settings.startIndex, settings.clientsPerProcess].every(Number.isSafeInteger))
    throw new Error('count, start index and clients per process must be integers');
  if ([settings.voteSlot, settings.submitSlot, settings.menuSlot].some(value => value != null
      && (!Number.isSafeInteger(value) || value > 53)))
    throw new Error('window action slots must be integers between 0 and 53');
  if (settings.credentials) credentialsFor(settings, settings);
  if (settings.allowWorldMutation && settings.mode === 'resident' && !settings.coreAutoSession)
    throw new Error('CC_TEST_ALLOW_WORLD_MUTATION requires a window or Core automatic session');
  if (settings.coreAutoSession) {
    if (settings.mode !== 'resident') throw new Error('Core auto session requires CC_TEST_MODE=resident');
    if (!['idle', 'game'].includes(settings.action))
      throw new Error('Core auto session requires CC_TEST_ACTION=idle or game');
    if (settings.identityMode !== 'cc-web') throw new Error('Core auto session requires CC_TEST_IDENTITY_MODE=cc-web');
    if (settings.count !== 64 || settings.startIndex !== 0 || settings.prefix !== 'autobot')
      throw new Error('Core auto session requires the default 64-seat autobot00..autobot63 roster');
    if (!['single', 'event'].includes(settings.coreSessionMode))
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

async function runBotProcesses(settings, signal) {
  if (settings.count > settings.clientsPerProcess)
    return runShards(settings, signal);
  return runClients(settings, signal);
}

async function runCoreGame(settings, control, signal) {
  const poll = { timeoutMs: settings.coreTimeoutMs, intervalMs: settings.coreStatusIntervalMs, signal };
  await control.waitForReady(poll);
  if (!settings.coreAutoRun) return;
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
    await control.leaseWeb();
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
  if (owner && settings.webDisableOnFinish) {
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

module.exports = { config, validateSettings, applyMatrixExpectations, runWithCoreSession };
