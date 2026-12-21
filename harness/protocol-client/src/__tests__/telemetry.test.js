const test = require('node:test');
const assert = require('node:assert/strict');
const { telemetryFrame, TELEMETRY_CHANNEL, registerTelemetry } = require('../packets');
const { PhaseTracker } = require('../phase');

function packet(overrides = {}) {
  return { channel: TELEMETRY_CHANNEL, data: Buffer.from(JSON.stringify({
    v: 1, game: 'bingo', map: 'snow ☃', source: 'core', phase: 'PROGRESS',
    role: 'PLAYER', round: 1, ts: 1700000000000, ...overrides,
  })) };
}

test('telemetry registration and strict UTF-8 framing', () => {
  registerTelemetry({ write(name, payload) {
    assert.equal(name, 'custom_payload');
    assert.equal(payload.channel, 'minecraft:register');
    assert.equal(payload.data.toString(), 'cc:test_telemetry');
  } });
  assert.equal(telemetryFrame(packet()).map, 'snow ☃');
  for (const invalid of [null, {}, { ...packet(), channel: 'other:data' }, packet({ v: 2 }),
    packet({ round: -1 }), packet({ role: 'ADMIN' }), packet({ phase: 'INVALID' }),
    ...[Buffer.from('{'), Buffer.from('null'), Buffer.from([255]), Buffer.alloc(33000), 'text']
      .map(data => ({ ...packet(), data }))]) assert.equal(telemetryFrame(invalid), null);
});

test('telemetry supersedes inference including same-stage round and role changes', () => {
  const tracker = new PhaseTracker();
  const feed = frame => tracker.observe('custom_payload', packet(frame));
  tracker.observe('custom_payload', packet({ v: 2 }));
  assert.equal(tracker.observe('system_chat', { text: 'countdown' }).to, 'COUNTDOWN');
  assert.equal(feed().source, 'telemetry');
  assert.equal(feed(), null);
  assert.equal(feed({ round: 2 }).round, 2);
  assert.equal(feed({ round: 2, role: 'SPECTATOR' }).role, 'SPECTATOR');
  assert.equal(tracker.observe('system_chat', { text: 'winner round 33' }), null);
  assert.equal(tracker.round, 2);
  assert.equal(tracker.phase, 'PROGRESS');
  assert.equal(feed({ source: 'bingo', phase: 'PREPARATION', map: 'new' }).to, 'PREPARATION');
  assert.equal(tracker.map, 'new');
  assert.equal(tracker.game, 'bingo');
  tracker.reset();
  assert.equal(tracker.observe('system_chat', { text: 'Round 4' }).to, 'PROGRESS');
  assert.equal(tracker.round, 4);
});

test('worker frames take over after Core lobby telemetry', () => {
  for (const source of ['bingo', 'world', 'minehunt']) {
    const tracker = new PhaseTracker();
    tracker.observe('custom_payload', packet({ phase: 'WAITING' }));
    assert.equal(tracker.observe('custom_payload', packet({ source, game: 'minehunt' })).to, 'PROGRESS');
  }
  assert.equal(telemetryFrame(packet({ source: 'unknown' })), null);
});

test('MineHunt start messages describe the objective before announcing a win', () => {
  for (const text of ['你是速通者，击败末影龙即可获胜！', '你是猎人，解冻后追踪并淘汰所有速通者！', '猎人已出发']) {
    const tracker = new PhaseTracker();
    assert.equal(tracker.observe('system_chat', { text }).to, 'PROGRESS');
    assert.equal(tracker.observe('system_chat', { text: text.includes('你是速通者') ? '速通者获胜！' : '猎人获胜！' }).to, 'END');
  }
});
