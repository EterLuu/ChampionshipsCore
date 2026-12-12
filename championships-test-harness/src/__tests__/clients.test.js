const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const protocol = require('@wp2508/minecraft-protocol');
const { runClients } = require('../clients');

function windowWithReconnect(t) {
  const attempts = [];
  t.mock.method(protocol, 'createClient', () => {
    const connection = new EventEmitter();
    connection.state = 'play';
    connection.end = t.mock.fn(() => connection.emit('end', 'closed'));
    attempts.push(connection);
    return connection;
  });
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  const done = runClients({
    host: '127.0.0.1', version: '26.3', action: 'idle', mode: 'window', count: 1,
    prefix: 'autobot', startIndex: 0, intervalMs: 0, holdMs: 100,
    reconnectAttempts: 1, reconnectDelayMs: 20,
  });
  t.mock.timers.tick(1);
  assert.equal(attempts.length, 1);
  return { attempts, done };
}

test('closing the client window never closes a retired connection a second time', async t => {
  const { attempts, done } = windowWithReconnect(t);
  attempts[0].end();
  t.mock.timers.tick(20);
  assert.equal(attempts.length, 2);
  t.mock.timers.tick(100);
  const report = await done;
  assert.equal(report.reconnects, 1);
  assert.deepEqual(attempts.map(client => client.end.mock.callCount()), [1, 1]);
});

test('the end of the window cancels pending reconnects without counting them as attempts', async t => {
  const { attempts, done } = windowWithReconnect(t);
  t.mock.timers.tick(92);
  attempts[0].end();
  t.mock.timers.tick(8);
  const report = await done;
  t.mock.timers.tick(50);
  assert.equal(report.reconnects, 0);
  assert.equal(attempts.length, 1);
  assert.equal(attempts[0].end.mock.callCount(), 1);
});
