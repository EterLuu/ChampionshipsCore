const test = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const path = require('node:path');
const { runPreflight, readCgroupMemoryLimitBytes } = require('../competition/preflight');

test('readCgroupMemoryLimitBytes parses cgroup v2 finite values and ignores max/sentinels', () => {
  const bytes = readCgroupMemoryLimitBytes({
    readFileSync: p => (p === '/sys/fs/cgroup/memory.max' ? '3758096384\n' : ''),
  });
  assert.equal(bytes, 3758096384);

  const unlimited = readCgroupMemoryLimitBytes({
    readFileSync: () => 'max\n',
  });
  assert.equal(unlimited, null);
});

test('runPreflight passes on healthy container budget and never exposes secrets', async () => {
  const secretValue = 'super-secret-hmac-value-never-print-this-123456';
  const report = await runPreflight({
    squadCount: 16,
    requireRuntimeConfig: true,
    checkNetwork: true,
    env: {
      MALLOC_ARENA_MAX: '2',
      CC_BOT_VIEW_DISTANCE: '4',
      CC_BOT_MAX_CACHED_CHUNKS: '256',
      CC_BOT_WEB_BASE_URL: 'http://cc-web:3000',
      CC_BOT_WEB_KEY_ID: 'bot-runner-1',
      CC_BOT_WEB_HMAC_SECRET: secretValue,
      CC_BOT_MC_HOST: 'proxy',
      CC_BOT_MC_PORT: '25565',
    },
  }, {
    fs: { readFileSync: p => (p === '/sys/fs/cgroup/memory.max' ? String(3584 * 1024 * 1024) : '') },
    os: { totalmem: () => 16 * 1024 * 1024 * 1024, freemem: () => 8 * 1024 * 1024 * 1024, cpus: () => new Array(4).fill({}) },
    nodeVersion: '24.2.0',
    cryptoHash: () => 'ok',
    tcpCheck: async (host, port) => ({ ok: true, detail: `TCP ${host}:${port} ok` }),
  });

  assert.equal(report.ok, true);
  assert.equal(report.summary.fail, 0);
  assert.equal(JSON.stringify(report).includes(secretValue), false, 'preflight output must never leak secrets');
  assert.equal(report.checks.find(c => c.name === 'memory-budget').status, 'pass');
  assert.equal(report.checks.find(c => c.name === 'mc-proxy-tcp').status, 'pass');
});

test('runPreflight fails when cgroup memory budget or viewDistance or strict API config fails', async () => {
  const report = await runPreflight({
    squadCount: 16,
    requireRuntimeConfig: true,
    checkNetwork: true,
    env: {
      CC_BOT_VIEW_DISTANCE: '10',
    },
  }, {
    fs: { readFileSync: p => (p === '/sys/fs/cgroup/memory.max' ? String(512 * 1024 * 1024) : '') },
    os: { totalmem: () => 16 * 1024 * 1024 * 1024, freemem: () => 400 * 1024 * 1024, cpus: () => [{}] },
    nodeVersion: '24.2.0',
    tcpCheck: async () => ({ ok: false, detail: 'connection refused' }),
  });

  assert.equal(report.ok, false);
  assert.equal(report.checks.find(c => c.name === 'memory-budget').status, 'fail');
  assert.equal(report.checks.find(c => c.name === 'cpu-cores').status, 'fail');
  assert.equal(report.checks.find(c => c.name === 'view-distance').status, 'fail');
  assert.equal(report.checks.find(c => c.name === 'runtime-api-config').status, 'fail');
  assert.equal(report.checks.find(c => c.name === 'mc-proxy-tcp').status, 'fail');
});

test('cc-botctl preflight CLI outputs valid JSON without requiring a running supervisor socket', () => {
  const ctlPath = path.resolve(__dirname, '../../bin/cc-botctl');
  const out = execFileSync(process.execPath, [ctlPath, 'preflight', '--squads=4'], {
    env: { ...process.env, MALLOC_ARENA_MAX: '2', CC_BOT_VIEW_DISTANCE: '4' },
    encoding: 'utf8',
  });
  const parsed = JSON.parse(out);
  assert.equal(typeof parsed.ok, 'boolean');
  assert.equal(parsed.expectedSquads, 4);
  assert.ok(Array.isArray(parsed.checks));
});

test('M06 cgroup v2 limits available memory and fractional CPU even on a large host', async () => {
  const mb = 1024 * 1024;
  const values = { 'cpu.max': '150000 100000', 'memory.max': String(4096 * mb), 'memory.current': String(3700 * mb) };
  const report = await runPreflight({ squadCount: 4, env: {} }, {
    fs: { readFileSync: file => values[path.basename(file)] },
    os: { totalmem: () => 64000 * mb, freemem: () => 32000 * mb, cpus: () => new Array(32) },
  });
  const cpu = report.checks.find(c => c.name === 'cpu-cores');
  assert.equal(cpu.cpus, 1.5);
  assert.equal(cpu.status, 'fail');
  assert.equal(report.checks.find(c => c.name === 'memory-budget').freeMb, 396);
});
