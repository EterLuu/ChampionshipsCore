const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');

const MB = 1024 * 1024;

function readCgroupMemoryLimitBytes(fsImpl = fs) {
  const candidates = [
    '/sys/fs/cgroup/memory.max',
    '/sys/fs/cgroup/memory/memory.limit_in_bytes',
  ];
  for (const file of candidates) {
    try {
      const raw = String(fsImpl.readFileSync(file, 'utf8')).trim();
      if (!raw || raw === 'max') continue;
      const bytes = Number(raw);
      // Ignore kernel sentinel values (> 1 PiB).
      if (Number.isFinite(bytes) && bytes > 0 && bytes < 1e15) return bytes;
    } catch {}
  }
  return null;
}

function checkTcpConnectivity(host, port, timeoutMs = 3000) {
  return new Promise(resolve => {
    const socket = net.createConnection({ host, port });
    let settled = false;
    const finish = (ok, detail) => {
      if (settled) return;
      settled = true;
      try { socket.destroy(); } catch {}
      resolve({ ok, detail });
    };
    socket.setTimeout(timeoutMs);
    socket.once('connect', () => finish(true, `TCP ${host}:${port} reachable`));
    socket.once('timeout', () => finish(false, `TCP ${host}:${port} timed out after ${timeoutMs}ms`));
    socket.once('error', err => finish(false, `TCP ${host}:${port} failed: ${err.message}`));
  });
}

async function runPreflight(options = {}, deps = {}) {
  const env = options.env || process.env;
  const fsImpl = deps.fs || fs;
  const osImpl = deps.os || os;
  const tcpCheck = deps.tcpCheck || checkTcpConnectivity;

  const expectedSquads = Math.max(1, Number(options.squadCount ?? env.CC_BOT_EXPECTED_SQUADS) || 16);
  const perWorkerMb = Math.max(64, Number(options.perWorkerMb ?? env.CC_BOT_WORKER_BUDGET_MB) || 192);
  const supervisorMb = Math.max(64, Number(options.supervisorMb) || 128);
  const requiredMb = expectedSquads * perWorkerMb + supervisorMb;

  const hostTotalBytes = osImpl.totalmem();
  const cgroupBytes = readCgroupMemoryLimitBytes(fsImpl);
  const effectiveBytes = cgroupBytes ? Math.min(cgroupBytes, hostTotalBytes) : hostTotalBytes;
  const effectiveMb = Math.floor(effectiveBytes / MB);
  const cgroup = name => {
    try { return String(fsImpl.readFileSync('/sys/fs/cgroup/' + name, 'utf8')).trim(); }
    catch { return ''; }
  };
  const current = Number(cgroup('memory.current') || NaN);
  const available = cgroupBytes && Number.isFinite(current) && current >= 0
    ? Math.max(0, cgroupBytes - current) : Infinity;
  const freeMb = Math.floor(Math.min(osImpl.freemem(), available) / MB);

  const checks = [];
  const recommendations = [];
  const add = (name, status, detail, extra = {}) => {
    checks.push({ name, status, detail, ...extra });
  };

  // 1. Memory governance check
  if (effectiveMb < requiredMb) {
    add('memory-budget', 'fail',
      `Available memory limit (${effectiveMb} MiB) is below required budget (${requiredMb} MiB for ${expectedSquads} squads)`,
      { effectiveMb, requiredMb, freeMb, cgroupLimited: cgroupBytes != null });
    recommendations.push(`Increase container mem_limit to at least ${requiredMb} MiB or reduce expected squads.`);
  } else if (available < requiredMb * MB) {
    add('memory-budget', 'warn',
      `Only ${freeMb} MiB free under current cgroup usage (estimated ${requiredMb} MiB)`,
      { effectiveMb, requiredMb, freeMb, cgroupLimited: true });
  } else if (effectiveMb < Math.round(requiredMb * 1.1)) {
    add('memory-budget', 'warn',
      `Memory limit (${effectiveMb} MiB) is tight for ${expectedSquads} squads (estimated ${requiredMb} MiB)`,
      { effectiveMb, requiredMb, freeMb, cgroupLimited: cgroupBytes != null });
  } else {
    add('memory-budget', 'pass',
      `Memory limit (${effectiveMb} MiB) covers ${expectedSquads} squads (estimated ${requiredMb} MiB)`,
      { effectiveMb, requiredMb, freeMb, cgroupLimited: cgroupBytes != null });
  }

  // 2. CPU core count check
  const [quota, period] = cgroup('cpu.max').split(/\s+/).map(Number);
  const hostCpus = osImpl.cpus()?.length || 1;
  const cpus = quota > 0 && period > 0 ? Math.min(hostCpus, quota / period) : hostCpus;
  if (cpus < 2) {
    add('cpu-cores', 'fail', `Only ${cpus} CPU core visible; fleet supervisor + workers require >= 2 cores`, { cpus });
  } else if (cpus < 4 && expectedSquads >= 8) {
    add('cpu-cores', 'warn', `${cpus} CPU cores visible for ${expectedSquads} squads (recommend >= 4)`, { cpus });
  } else {
    add('cpu-cores', 'pass', `${cpus} CPU cores available`, { cpus });
  }

  // 3. Node.js runtime & one-shot crypto.hash check
  const nodeVersion = deps.nodeVersion || process.versions.node;
  const major = Number(String(nodeVersion).split('.')[0]) || 0;
  const hasOneShotHash = typeof (deps.cryptoHash ?? crypto.hash) === 'function';
  if (major < 20) {
    add('node-runtime', 'fail', `Node.js ${nodeVersion} is unsupported (requires >= 20)`, { nodeVersion, hasOneShotHash });
  } else if (!hasOneShotHash) {
    add('node-runtime', 'warn', `Node.js ${nodeVersion} lacks one-shot crypto.hash (Node 24+ recommended)`, { nodeVersion, hasOneShotHash });
  } else {
    add('node-runtime', 'pass', `Node.js ${nodeVersion} with one-shot crypto.hash`, { nodeVersion, hasOneShotHash });
  }

  // 4. MALLOC_ARENA_MAX governance check
  const arenaMax = Number(env.MALLOC_ARENA_MAX);
  if (!Number.isFinite(arenaMax) || arenaMax <= 0) {
    add('malloc-arena-max', 'warn', 'MALLOC_ARENA_MAX is unset (recommend MALLOC_ARENA_MAX=2 to curb glibc RSS bloat)');
    recommendations.push('Set MALLOC_ARENA_MAX=2 in container/host environment.');
  } else if (arenaMax > 2) {
    add('malloc-arena-max', 'warn', `MALLOC_ARENA_MAX=${arenaMax} exceeds recommended cap of 2`, { arenaMax });
  } else {
    add('malloc-arena-max', 'pass', `MALLOC_ARENA_MAX=${arenaMax}`, { arenaMax });
  }

  // 5. View distance & chunk cache caps
  const viewDistance = Number(env.CC_BOT_VIEW_DISTANCE) || 4;
  if (viewDistance > 6) {
    add('view-distance', 'fail', `CC_BOT_VIEW_DISTANCE=${viewDistance} exceeds safe cap (<= 6, recommend 4)`, { viewDistance });
  } else if (viewDistance > 4) {
    add('view-distance', 'warn', `CC_BOT_VIEW_DISTANCE=${viewDistance} (recommend 4 for 64-bot events)`, { viewDistance });
  } else {
    add('view-distance', 'pass', `CC_BOT_VIEW_DISTANCE=${viewDistance}`, { viewDistance });
  }

  const maxCachedChunks = Number(env.CC_BOT_MAX_CACHED_CHUNKS) || 256;
  if (maxCachedChunks > 512) {
    add('chunk-cache-cap', 'warn', `CC_BOT_MAX_CACHED_CHUNKS=${maxCachedChunks} exceeds recommended cap of 256`, { maxCachedChunks });
  } else {
    add('chunk-cache-cap', 'pass', `CC_BOT_MAX_CACHED_CHUNKS=${maxCachedChunks}`, { maxCachedChunks });
  }

  // 6. Runtime API configuration presence (never inspect/print secret text!)
  const webBaseUrl = env.CC_BOT_WEB_BASE_URL || env.CC_TEST_WEB_BASE_URL || '';
  const webKeyId = env.CC_BOT_WEB_KEY_ID || env.CC_TEST_WEB_KEY_ID || '';
  const secretLen = Buffer.byteLength(String(env.CC_BOT_WEB_HMAC_SECRET || env.CC_TEST_WEB_HMAC_SECRET || ''), 'utf8');
  if (options.requireRuntimeConfig) {
    if (!webBaseUrl || !webKeyId || secretLen < 32) {
      add('runtime-api-config', 'fail', 'Missing CC_BOT_WEB_BASE_URL, CC_BOT_WEB_KEY_ID, or >=32-byte HMAC secret');
    } else {
      add('runtime-api-config', 'pass', `Configured runtime API endpoint ${webBaseUrl} (keyId=${webKeyId})`);
    }
  } else if (webBaseUrl && webKeyId && secretLen >= 32) {
    add('runtime-api-config', 'pass', `Configured runtime API endpoint ${webBaseUrl} (keyId=${webKeyId})`);
  } else {
    add('runtime-api-config', 'warn', 'Runtime API env vars not fully set in this shell');
  }

  // 7. Optional Minecraft proxy TCP probe
  if (options.checkNetwork === true) {
    const mcHost = options.mcHost || env.CC_BOT_MC_HOST || env.CC_TEST_HOST || 'proxy';
    const mcPort = Number(options.mcPort || env.CC_BOT_MC_PORT || env.CC_TEST_PORT) || 25565;
    const probe = await tcpCheck(mcHost, mcPort, Number(options.tcpTimeoutMs) || 3000);
    add('mc-proxy-tcp', probe.ok ? 'pass' : 'fail', probe.detail, { host: mcHost, port: mcPort });
  }

  const summary = {
    pass: checks.filter(c => c.status === 'pass').length,
    warn: checks.filter(c => c.status === 'warn').length,
    fail: checks.filter(c => c.status === 'fail').length,
  };
  return {
    ok: summary.fail === 0,
    checkedAt: new Date().toISOString(),
    expectedSquads,
    summary,
    checks,
    recommendations,
  };
}

module.exports = { runPreflight, readCgroupMemoryLimitBytes, checkTcpConnectivity };
