const os = require('node:os');

function cpuSnapshot(host) {
  const cpus = host.cpus();
  let idle = 0, total = 0;
  for (const { times } of cpus) {
    idle += times.idle;
    total += Object.values(times).reduce((a, b) => a + b, 0);
  }
  return { idle, total, load: host.loadavg()[0] / Math.max(1, cpus.length) };
}

// Paper reports avg/min/max for the last 5, 10 and 60 seconds. Use the shortest average.
function parseMspt(output) {
  const text = String(output).replace(/§./g, '');
  const match = text.match(/(?:^|[\s•◴])([\d.]+)\s*\/\s*[\d.]+\s*\/\s*[\d.]+/m)
    || text.match(/(?:avg|mspt)\s*[:=]\s*([\d.]+)/i) || text.match(/([\d.]+)\s*ms\b/i);
  const value = Number(match?.[1]);
  return Number.isFinite(value) && value > 0 ? value : null;
}

class AdaptiveTickGovernor {
  constructor(rcon, { ladder = [20, 40, 60, 80, 100], minTps = 20, maxTps = 100,
    pinned = false, intervalMs = 5000, host = os, timers = globalThis, onFailure } = {}) {
    this.ladder = pinned ? [20] : [...new Set(ladder)].filter(t => Number.isFinite(t)
      && t > 0 && t >= minTps && t <= maxTps).sort((a, b) => a - b);
    if (!this.ladder.length) throw new Error('empty TPS ladder');
    this.targetTps = this.ladder[0];
    this.rcon = rcon;
    this.timers = timers;
    this.intervalMs = intervalMs;
    this.host = host;
    this.onFailure = onFailure;
    this.history = [];
  }

  observe({ serverTick, ts, server }) {
    if (server !== 'core' || !Number.isSafeInteger(serverTick) || !Number.isSafeInteger(ts)) return;
    if (!this.latest || serverTick > this.latest.serverTick) this.latest = { serverTick, ts };
  }

  async start() {
    this.previous = cpuSnapshot(this.host);
    await this.rcon.execute(`tick rate ${this.targetTps}`);
    this.timer = this.timers.setInterval(() => {
      if (this.pending || this.failure) return;
      this.pending = this.sample().catch(error => { this.failure = error; this.onFailure?.(error); })
        .finally(() => { this.pending = null; });
    }, this.intervalMs);
  }

  async sample() {
    const now = cpuSnapshot(this.host);
    const total = now.total - this.previous.total;
    const active = total > 0 ? 1 - (now.idle - this.previous.idle) / total : 1;
    this.previous = now;
    const start = this.baseline, end = this.latest;
    this.baseline = end;
    const achievedTps = start && end.ts > start.ts
      ? 1000 * (end.serverTick - start.serverTick) / (end.ts - start.ts) : null;
    const mspt = parseMspt(await this.rcon.execute('mspt'));
    await this.adjust({ cpuUsage: Math.max(active, now.load), active, load: now.load, mspt, achievedTps });
  }

  async adjust(sample) {
    const { cpuUsage, mspt, achievedTps } = sample;
    const target = this.targetTps, budget = 1000 / target;
    const slow = (mspt != null && mspt > budget * 0.88) || (achievedTps != null && achievedTps < target * 0.80);
    const fast = (mspt != null && mspt < budget * 0.70) || achievedTps >= target * 0.92;
    const delta = cpuUsage > 0.88 || slow ? -1 : cpuUsage < 0.72 && fast ? 1 : 0;
    const next = this.ladder[this.ladder.indexOf(target) + delta] ?? target;
    if (next !== target) {
      await this.rcon.execute(`tick rate ${next}`);
      this.targetTps = next;
      this.baseline = null;
    }
    this.history.push({ ...sample, target, next, at: Date.now() });
    if (this.history.length > 512) this.history.shift();
    return next;
  }

  async stop() {
    if (this.timer != null) this.timers.clearInterval(this.timer);
    try {
      await this.pending;
      if (this.failure) throw this.failure;
    } finally {
      await this.rcon.execute('tick rate 20');
      this.targetTps = 20;
    }
  }
}

module.exports = { AdaptiveTickGovernor, parseMspt };
