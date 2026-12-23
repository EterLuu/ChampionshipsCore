const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const { attachConsole } = require('../console');

test('operator lines are sent once by the named Bot and replies are logged', t => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'cc-console-'));
  t.after(() => fs.rmSync(directory, { recursive: true }));
  const file = path.join(directory, 'commands'), sent = [];
  const client = Object.assign(new EventEmitter(), { state: 'play', write: (name, data) => sent.push([name, data]) });
  const states = [{ name: 'autobot00', active: true, client, feastLog: [{ event: 'made', item: 'blue_ice' }] },
    { name: 'autobot01', active: false }];
  let poll;
  const stop = attachConsole(states, file, { setInterval: f => { poll = f; }, clearInterval() {} });
  poll();
  fs.writeFileSync(file, 'autobot00 cc team list\nautobot01 /cc help\nautobot00 cc te');
  poll();
  poll();
  assert.deepEqual(sent, [['chat_command', { command: 'cc team list' }]]);
  fs.appendFileSync(file, 'am info demo\n');
  client.emit('system_chat', { content: '队伍列表' });
  stop();
  assert.deepEqual(sent[1], ['chat_command', { command: 'cc team info demo' }]);
  const log = fs.readFileSync(file + '.log', 'utf8');
  for (const text of ['"item":"blue_ice"', '> /cc team list', 'autobot01 ! not in game: cc help', '< 队伍列表']) assert.ok(log.includes(text), text);
  assert.equal(log.match(/blue_ice/g).length, 1);
});
