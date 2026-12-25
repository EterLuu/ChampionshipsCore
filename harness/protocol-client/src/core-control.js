const { signLease } = require('./lease-token');
const { names } = require('./roster');
const net = require('node:net');

const CONTROL = 'cc game test --json';
const SESSION_ID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;
const STATES = new Set(['CREATED', 'AUTHENTICATING', 'READY', 'RUNNING', 'STOPPING', 'COMPLETED', 'FAILED', 'CLOSED']);
const validId = id => typeof id === 'string' && SESSION_ID.test(id);

async function observer(command, request) {
  const reply = await command('ccprobe ' + request);
  let result;
  try {
    result = JSON.parse(reply);
  } catch {
    throw Error('Missing SuiteObserver JSON for ' + request.split(' ')[0]);
  }
  if (result?.error) throw Error(result.error);
  return result;
}

function parseReply(text) {
  let reply;
  try {
    reply = JSON.parse(text);
  } catch {
    throw new Error('Missing Core JSON acknowledgement. Check cc.test.automation and the deployed Core version.');
  }
  if (reply?.action === 'error') throw new Error(`Core rejected the test command: ${reply.message}`);
  if (!reply || typeof reply.action !== 'string') throw new Error('Invalid Core test acknowledgement');
  return reply;
}

function parseStatus(reply) {
  if (reply.action === 'none') return { sessionId: null, state: 'NONE' };
  const s = reply.session;
  if (reply.action !== 'status' || !s || !validId(s.sessionId) || !STATES.has(s.state)
    || !['EVENT', 'SINGLE_GAME', 'OBSERVE'].includes(s.mode)
    || !Number.isSafeInteger(s.eventRound) || s.eventRound < -1
    || ['bound', 'transientTeams', 'standings', 'webLeases'].some(key => !Number.isSafeInteger(s[key]) || s[key] < 0)
    || typeof s.leaseFailed !== 'boolean' || typeof s.cleanupFailed !== 'boolean')
    throw new Error('Invalid Core test status');
  return s;
}

function requireToken(value, name) {
  if (!value || !/^[A-Za-z0-9_.:-]+$/.test(value))
    throw new Error(`${name} must contain only letters, numbers, dot, underscore, colon or hyphen`);
  return value;
}

function delay(ms, timers = globalThis) {
  return new Promise(resolve => timers.setTimeout(resolve, ms));
}

class RconClient {
  constructor({ host, port, password, timeoutMs = 10000, netImpl = net }) {
    this.host = host;
    this.port = port;
    this.password = password;
    this.timeoutMs = timeoutMs;
    this.netImpl = netImpl;
    this.nextId = 1;
  }

  execute(command) {
    if (!command || typeof command !== 'string') throw new Error('RCON command must not be blank');
    const authId = this.nextId++;
    const commandId = this.nextId++;
    return new Promise((resolve, reject) => {
      const socket = this.netImpl.createConnection({ host: this.host, port: this.port });
      let buffer = Buffer.alloc(0);
      let authenticated = false;
      let boundaryId;
      const parts = [];
      let settled = false;
      let timer = null;
      const finish = (error, result) => {
        if (settled) return;
        settled = true;
        if (timer != null) clearTimeout(timer);
        socket.removeAllListeners();
        socket.destroy();
        if (error) reject(error);
        else resolve(result);
      };
      const timeout = () => finish(new Error(`RCON command timed out after ${this.timeoutMs} ms`));
      timer = setTimeout(timeout, this.timeoutMs);
      const send = (id, type, body) => socket.write(encodePacket(id, type, body));
      const handlePacket = packet => {
        const id = packet.readInt32LE(4);
        const type = packet.readInt32LE(8);
        const body = packet.subarray(12, packet.length - 2).toString('utf8');
        if (id === -1) return finish(new Error('RCON authentication rejected'));
        if (!authenticated) {
          if (id !== authId || type !== 2) return finish(new Error('unexpected RCON authentication response'));
          authenticated = true;
          send(commandId, 2, command);
          return;
        }
        if (type !== 0 && type !== 2) return;
        if (id === boundaryId) return finish(null, parts.join(''));
        if (id !== commandId) return;
        // Paper splits replies at 4096 Java String units, with no final marker
        // for exact multiples. A read-only query on this socket delimits the reply.
        if (boundaryId === undefined && body.length < 4096) return finish(null, body);
        parts.push(body);
        if (boundaryId === undefined) {
          boundaryId = this.nextId++;
          send(boundaryId, 2, 'minecraft:time query gametime');
        }
      };
      socket.on('connect', () => send(authId, 3, this.password));
      socket.on('data', chunk => {
        buffer = Buffer.concat([buffer, chunk]);
        while (buffer.length >= 4) {
          const size = buffer.readInt32LE(0);
          if (size < 10 || size > 1024 * 1024) return finish(new Error('invalid RCON packet length'));
          if (buffer.length < size + 4) return;
          const packet = buffer.subarray(0, size + 4);
          buffer = buffer.subarray(size + 4);
          handlePacket(packet);
          if (settled) return;
        }
      });
      socket.on('error', error => finish(error));
      socket.on('close', () => {
        if (!settled) finish(new Error('RCON connection closed before a response'));
      });
    });
  }
}

function encodePacket(id, type, body) {
  const payload = Buffer.from(String(body), 'utf8');
  const packet = Buffer.alloc(payload.length + 14);
  packet.writeInt32LE(payload.length + 10, 0);
  packet.writeInt32LE(id, 4);
  packet.writeInt32LE(type, 8);
  payload.copy(packet, 12);
  packet.writeInt16LE(0, packet.length - 2);
  return packet;
}

class CoreTestControl {
  constructor(settings, client = null, timers = globalThis) {
    this.settings = settings;
    this.client = client || new RconClient(settings.coreRcon);
    this.timers = timers;
    this.sessionId = null;
  }

  async execute(command) {
    return parseReply(await this.client.execute(command));
  }

  async start() {
    if (this.sessionId) throw new Error('This controller already owns a session');
    const reply = await this.execute(commandForStart(this.settings));
    if (reply.action !== 'created' || !validId(reply.sessionId))
      throw new Error('Core did not confirm creation of a test session');
    this.sessionId = reply.sessionId;
    return reply;
  }

  async status() {
    const status = parseStatus(await this.execute(`${CONTROL} status`));
    if (this.sessionId && status.sessionId && status.sessionId !== this.sessionId)
      throw new Error('Core reported a different session. Refusing to control it.');
    return status;
  }

  async submit(action, option = '') {
    const id = this.sessionId;
    if (!id) throw new Error('No confirmed Core test session');
    const reply = await this.execute([CONTROL, action, option, id].filter(Boolean).join(' '));
    if (reply.action !== action || reply.sessionId !== id)
      throw new Error(`Missing matching Core acknowledgement for ${action}`);
  }

  async leaseWeb() {
    await this.submit('lease', 'web');
    const count = this.settings.count ?? 64;
    return this.waitFor(status => status.webLeases === count, { description: `registration of all ${count} Core leases` });
  }

  async leaseToken(token) {
    if (!/^v1\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(token)) throw new Error('invalid signed token');
    await this.submit('lease-token', token);
  }

  async leaseOffline() {
    const { leaseSecret, leaseServerId, leaseTtl } = this.settings;
    for (const username of names(this.settings, this.settings))
      await this.leaseToken(signLease({ username, secret: leaseSecret, serverId: leaseServerId,
        sessionId: this.sessionId, ttl: leaseTtl }));
  }

  async run() {
    await this.submit('run');
  }

  async stop() {
    if (!this.sessionId) throw new Error('No confirmed Core test session');
    let status = await this.status();
    if (status.state !== 'NONE') {
      await this.submit('stop', '--confirm');
      status = await this.waitFor(result => result.state === 'NONE', {
        stopping: true,
        description: 'Core test session cleanup',
      });
    }
    this.sessionId = null;
    return status;
  }

  async waitForReady({ timeoutMs, intervalMs, expectedSeats = this.settings.count ?? 64,
    expectedTeams = this.settings.coreSessionMode === 'observe' ? 0 : 16, signal } = {}) {
    return this.waitFor(status => status.state === 'READY'
      && status.bound >= expectedSeats && status.transientTeams >= expectedTeams,
    { timeoutMs, intervalMs, signal, description: 'Core test session READY' });
  }

  async waitForTerminal({ timeoutMs, intervalMs, signal }) {
    return this.waitFor(status => status.state === 'COMPLETED',
      { timeoutMs, intervalMs, signal, description: 'Core test session terminal state' });
  }

  async waitFor(predicate, {
    timeoutMs = this.settings.coreTimeoutMs || 180000,
    intervalMs = this.settings.coreStatusIntervalMs || 1000,
    description, stopping = false, signal,
  }) {
    const started = Date.now();
    let last = null;
    while (Date.now() - started <= timeoutMs) {
      signal?.throwIfAborted();
      last = await this.status();
      signal?.throwIfAborted();
      if (last.cleanupFailed) throw new Error('Core test cleanup failed');
      if (!stopping) {
        if (last.leaseFailed) throw new Error('Core could not register web leases');
        if (['NONE', 'FAILED', 'STOPPING', 'CLOSED'].includes(last.state))
          throw new Error(`Core test session ended unexpectedly: ${last.state}`);
      }
      if (predicate(last)) return last;
      await delay(intervalMs, this.timers);
    }
    throw new Error(`${description} timed out after ${timeoutMs} ms; last state: ${last?.state || 'unavailable'}`);
  }
}

function commandForStart(settings) {
  if (settings.coreSessionMode === 'observe') {
    const { count = 64, prefix = 'autobot', startIndex = 0 } = settings;
    if (!Number.isSafeInteger(count) || count < 1 || count > 1024 || !Number.isSafeInteger(startIndex)
        || startIndex < 0 || !/^[a-z0-9_]+$/.test(prefix)) throw new Error('invalid observation roster');
    return `${CONTROL} observe start ${count} ${prefix} ${startIndex}`;
  }
  const args = settings.coreSessionMode === 'event'
    ? [CONTROL, 'event', 'start', requireToken(settings.coreEventProfile, 'CC_TEST_CORE_EVENT_PROFILE')]
    : [CONTROL, 'single', 'start', requireToken(settings.coreGame, 'CC_TEST_CORE_GAME'),
      requireToken(settings.coreMap, 'CC_TEST_CORE_MAP'), requireToken(settings.coreProfile, 'CC_TEST_CORE_PROFILE')];
  if (settings.coreDifficulty) args.push(requireToken(settings.coreDifficulty, 'CC_TEST_CORE_DIFFICULTY'));
  if (settings.coreRemix) args.push(requireToken(settings.coreRemix, 'CC_TEST_CORE_REMIX'));
  return args.join(' ');
}

module.exports = {
  observer,
  CoreTestControl,
  RconClient,
  encodePacket,
  parseStatus,
  commandForStart,
};
