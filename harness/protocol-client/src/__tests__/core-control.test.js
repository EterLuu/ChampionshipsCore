const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const test = require('node:test');
const {
  CoreTestControl,
  RconClient,
  commandForStart,
  encodePacket,
  parseStatus,
} = require('../core-control');

test('RCON packets authenticate, execute one command and parse a response', async () => {
  class Socket extends EventEmitter {
    write(packet) {
      const id = packet.readInt32LE(4);
      const type = packet.readInt32LE(8);
      process.nextTick(() => {
        if (type === 3) this.emit('data', encodePacket(id, 2, ''));
        else {
          const response = encodePacket(id, 0, 'ok');
          this.emit('data', response.subarray(0, 7));
          this.emit('data', response.subarray(7));
          this.emit('close');
        }
      });
    }
    destroy() {}
  }
  const client = new RconClient({
    host: '127.0.0.1', port: 25575, password: 'secret', timeoutMs: 1000,
    netImpl: { createConnection() {
      const socket = new Socket();
      process.nextTick(() => socket.emit('connect'));
      return socket;
    } },
  });
  assert.equal(await client.execute('cc game test status'), 'ok');
});

test('RCON assembles large Paper draws and exact packet multiples without including the next reply', async () => {
  for (const reply of ['x'.repeat(4096), 'x'.repeat(8192), 'x'.repeat(4096) + 'final court']) {
    const socket = new EventEmitter();
    socket.destroy = () => {};
    let commandId;
    socket.write = packet => {
      const id = packet.readInt32LE(4);
      if (packet.readInt32LE(8) === 3) return socket.emit('data', encodePacket(id, 2, ''));
      if (commandId === undefined) {
        commandId = id;
        return socket.emit('data', encodePacket(id, 0, reply.slice(0,4096)));
      }
      assert.notEqual(id, commandId);
      const rest = Buffer.concat([
        ...(reply.length > 4096 ? [encodePacket(commandId, 0, reply.slice(4096))] : []),
        encodePacket(id, 0, 'query response'),
      ]);
      process.nextTick(() => {
        socket.emit('data', rest.subarray(0, 3));
        socket.emit('data', rest.subarray(3));
      });
    };
    const client = new RconClient({ password: 'secret', timeoutMs: 1000,
      netImpl: { createConnection: () => socket } });
    const result = client.execute('ccprobe draw battlebox');
    socket.emit('connect');
    assert.equal(await result, reply);
  }
});

test('Core command construction keeps single and event syntax aligned with Core', () => {
  assert.equal(commandForStart({
    coreSessionMode: 'single', coreGame: 'tntrun', coreMap: 'trial', coreProfile: 'idle',
  }), 'cc game test --json single start tntrun trial idle');
  assert.equal(commandForStart({
    coreSessionMode: 'event', coreEventProfile: 'smoke', coreDifficulty: 'HARD', coreRemix: 'NETHER',
  }), 'cc game test --json event start smoke HARD NETHER');
  assert.throws(() => commandForStart({
    coreSessionMode: 'single', coreGame: 'tntrun;stop', coreMap: 'trial', coreProfile: 'idle',
  }), /CC_TEST_CORE_GAME/);
});

const id = '10eab34d-4dce-4e55-b729-fc1fa21c4dfa';
const replacement = '21fbc45e-4dce-4e55-b729-fc1fa21c4dfa';
const prefix = 'cc game test --json';
const startCommand = `${prefix} event start bingo-return`;
const statusCommand = `${prefix} status`;
const created = { action: 'created', sessionId: id };
const lease = { action: 'lease', sessionId: id };
const stop = { action: 'stop', sessionId: id };
const none = { action: 'none' };
const status = (changes = {}) => ({
  action: 'status',
  session: {
    sessionId: id, mode: 'EVENT', state: 'AUTHENTICATING', bound: 0, transientTeams: 0,
    eventRound: -1, standings: 0, webLeases: 0, leaseFailed: false, cleanupFailed: false, ...changes,
  },
});

function eventControl(replies) {
  const calls = [];
  const settings = { coreSessionMode: 'event', coreEventProfile: 'bingo-return', coreAutoStop: true };
  const control = new CoreTestControl(settings, { execute: async command => {
    calls.push(command);
    assert.ok(replies.length, 'unexpected command ' + command);
    const reply = replies.shift();
    return typeof reply === 'string' ? reply : JSON.stringify(reply);
  } }, { setTimeout(resolve) { resolve(); } });
  return { calls, control, settings };
}

test('session status distinguishes no round, round zero and absence', () => {
  for (const n of [-1, 0, 1]) assert.equal(parseStatus(status({ eventRound: n })).eventRound, n);
  assert.deepEqual(parseStatus(none), { sessionId: null, state: 'NONE' });
  for (const malformed of [{ state: 'UNKNOWN' }, { sessionId: null }, { sessionId: [id] },
    { mode: 'DAILY' }, { eventRound: '0' }, { standings: -1 }, { webLeases: '64' }, { cleanupFailed: undefined }])
    assert.throws(() => parseStatus(status(malformed)), /Invalid/);
  assert.throws(() => parseStatus({}), /Invalid/);
});

test('creation requires a typed receipt before leases, clients or automatic cleanup', async () => {
  const { runWithCoreSession } = require('../cli');
  for (const reply of ['', 'unknown command', '§7[管理] 权限不足', 'no permission', status(), {},
    { action: 'created', sessionId: 'abc' }, { action: 'error', message: 'already active' }]) {
    const { control, settings, calls } = eventControl([reply]);
    await assert.rejects(runWithCoreSession(settings, control, () => assert.fail('cannot start clients')));
    assert.deepEqual(calls, [startCommand]);
  }
});

test('an automatic run waits for web leases and an authenticated roster, then polls through cleanup', async () => {
  const ready = status({ state: 'READY', bound: 64, transientTeams: 16, webLeases: 64 });
  const { calls, control } = eventControl([
    created, lease, status(), status({ webLeases: 63 }), status({ webLeases: 64 }),
    status({ state: 'READY', bound: 64 }), ready, { action: 'run', sessionId: id },
    status({ state: 'RUNNING' }), status({ state: 'COMPLETED' }),
    status({ state: 'COMPLETED' }), stop, status({ state: 'STOPPING' }), none,
  ]);
  await control.start();
  assert.equal((await control.leaseWeb()).webLeases, 64);
  assert.equal((await control.waitForReady({})).transientTeams, 16);
  await control.run();
  assert.equal((await control.waitForTerminal({})).state, 'COMPLETED');
  assert.equal((await control.stop()).state, 'NONE');
  assert.equal(control.sessionId, null);
  assert.deepEqual(calls, [
    startCommand, `${prefix} lease web ${id}`, ...Array(5).fill(statusCommand),
    `${prefix} run ${id}`, ...Array(3).fill(statusCommand),
    `${prefix} stop --confirm ${id}`, statusCommand, statusCommand,
  ]);
});

test('an unowned control request never reaches Core', async () => {
  const { calls, control } = eventControl([]);
  for (const method of ['leaseWeb', 'run', 'stop']) await assert.rejects(control[method](), /No confirmed/);
  assert.deepEqual(calls, []);
});

test('each action requires its own matching receipt including a session swap between status and stop', async () => {
  for (const method of ['leaseWeb', 'run', 'stop']) {
    for (const invalid of ['', '权限不足', { action: 'error', message: 'test session changed' },
      { action: method === 'leaseWeb' ? 'lease' : method, sessionId: replacement }, created]) {
      const { control, calls } = eventControl([created, ...(method === 'stop' ? [status()] : []), invalid]);
      await control.start();
      await assert.rejects(control[method](), /acknowledgement|test session changed/);
      assert.ok(calls.at(-1).endsWith(id));
    }
  }
});

test('status detects a replacement without sending a stop and accepts an already closed session', async () => {
  const { calls, control } = eventControl([created, status({ sessionId: replacement }), none]);
  await control.start();
  await assert.rejects(control.stop(), /different session/);
  assert.equal((await control.stop()).state, 'NONE');
  assert.deepEqual(calls, [startCommand, statusCommand, statusCommand]);
});

test('the game cannot pass after failure, an unowned terminal reply or a missing session', async () => {
  for (const result of [status({ state: 'FAILED' }), status({ state: 'CLOSED' }), none,
    status({ sessionId: replacement, state: 'COMPLETED' })]) {
    const { control } = eventControl([created, result]);
    await control.start();
    await assert.rejects(control.waitForTerminal({}), /unexpectedly|different/);
  }
});

test('a failed asynchronous lease request starts no clients and releases the owned Core session', async () => {
  const { runWithCoreSession } = require('../cli');
  const failed = status({ leaseFailed: true });
  const { calls, control, settings } = eventControl([created, lease, failed, failed, stop, none]);
  await assert.rejects(runWithCoreSession(settings, control, () => assert.fail('cannot start clients')), /web leases/);
  assert.equal(control.sessionId, null);
  assert.deepEqual(calls, [startCommand, `${prefix} lease web ${id}`, statusCommand, statusCommand,
    `${prefix} stop --confirm ${id}`, statusCommand]);
});

test('cleanup failure keeps the owner for a deliberate retry', async () => {
  const failed = status({ state: 'STOPPING', cleanupFailed: true });
  const { control } = eventControl([created, status(), stop, failed, failed, stop, none]);
  await control.start();
  await assert.rejects(control.stop(), /cleanup failed/);
  assert.equal(control.sessionId, id);
  assert.equal((await control.stop()).state, 'NONE');
});
