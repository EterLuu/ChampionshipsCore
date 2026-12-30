const { parseArgs } = require('node:util');
const path = require('node:path');
const fs = require('node:fs');
const { EventEmitter } = require('node:events');
const { config } = require('./cli');
const { CoreTestControl, observer } = require('./core-control');
const { runShards } = require('./shards');
const { full, viewers, seats } = require('./suite-roster');
const { planSuite } = require('./suites');

function options(args, base = config()) {
  const strings = ['suite', 'host', 'port', 'rcon-host', 'rcon-port',
    'report-dir', 'sqlite-db', 'only', 'maps', 'export-dir'];
  const { values: v } = parseArgs({ args, options: {
    ...Object.fromEntries(strings.map(k => [k, { type: 'string' }])), 'dry-run': { type: 'boolean' },
  } });
  const port = value => {
    if (!Number.isInteger(+value) || +value < 1 || +value > 65535) throw Error('Invalid port');
    return +value;
  };
  const host = v.host || base.host;
  const settings = { ...base, host, port: port(v.port ?? base.port), count: seats(full).length + viewers.length, startIndex: 0, prefix: 'autobot',
    mode: 'resident', action: v.suite === 'spectator' ? 'idle' : 'game', coreSessionMode: 'observe',
    intervalMs: 160, reconnectAttempts: 10, reconnectDelayMs: 450, verifyUxProbes: v.suite === 'ux',
    leaseTtl: Math.max(7200, base.leaseTtl),
    coreRcon: { ...base.coreRcon, host: v['rcon-host'] || base.coreRcon.host || host,
      port: port(v['rcon-port'] ?? base.coreRcon.port) } };
  if (v['export-dir'] && !v['sqlite-db']) throw Error('--export-dir requires --sqlite-db');
  const dir = path.resolve(v['report-dir'] || 'suite-' + Date.now());
  const maps = v.maps ? JSON.parse(fs.readFileSync(v.maps, 'utf8')) : {};
  const plan = planSuite(v.suite, v.only, maps);
  if (plan.some(m => m.game === 'craftingfeast') && !settings.feast) {
    const kitchen = path.resolve(__dirname,'../../../core/core-games/src/main/resources/craftingfeast');
    const files = process.env.CC_TEST_FEAST_MENU?.split(',').map(file=>file.trim()).filter(Boolean);
    const defaultFiles = ['map.yml','order-pool.yml'].map(file=>path.join(kitchen,file));
    if (files?.length) {
      settings.feast = require('./feast-menu').loadFeast(files);
    } else if (defaultFiles.every(file => fs.existsSync(file))) {
      settings.feast = require('./feast-menu').loadFeast(defaultFiles);
    } else {
      settings.feast = { dishes: { ...require('./profiles/feast-zh-dictionary').ZH_DISH_DICTIONARY }, practice: [] };
    }
  }
  return { settings, plan, dir, dry: v['dry-run'], suite: v.suite, db: v['sqlite-db'], exports: v['export-dir'] };
}

async function main(args) {
  const run = options(args);
  if (run.dry) return console.log(JSON.stringify(run.plan, null, 2));
  const missing = new Set(run.plan.filter(m => (m.kind === 'game' || m.sizes) && !m.map).map(m => m.game));
  if (missing.size) throw Error('Supply --maps for: ' + [...missing].join(', '));
  const robot = run.plan.find(m => m.game === 'iamnotarobot');
  if (robot && require('./profiles/venue-maps').robot?.name !== robot.map)
    throw Error('CC_ROBOT_MAP must match the IAmNotARobot map selected by --maps');
  const conquest = run.plan.find(m => m.game === 'frostbite-conquest' && m.map);
  if (conquest && require('./profiles/venue-maps').conquest?.name !== conquest.map)
    throw Error('CC_CONQUEST_MAP must match the FrostbiteConquest map selected by --maps');
  const { settings, dir } = run;
  if (!settings.coreRcon.password || Buffer.byteLength(settings.leaseSecret || '') < 32)
    throw Error('Set CC_TEST_CORE_RCON_PASSWORD and CC_CORE_HMAC_SECRET');
  fs.mkdirSync(dir, { recursive: true, mode: 0o700 });
  for (const file of ['finished','events.jsonl','results.json','clients.json'])
    if (fs.existsSync(path.join(dir,file))) throw Error('Use a fresh report directory');
  const fd = fs.openSync(path.join(dir, 'events.jsonl'), 'wx', 0o600);
  const log = data => fs.writeSync(fd, JSON.stringify({ at: Date.now(), ...data }) + '\n');
  settings.stopFile = path.join(dir, 'finished');
  const clients = new Map();
  const bus = new EventEmitter();
  settings.bus = bus;
  settings.onViewers = rows => rows.forEach(row => clients.set(row.name, row));
  settings.onSample = sample => run.governor?.observe(sample);
  settings.onTransition = event => {
    if (event.transition.source === 'telemetry') {
      log(event);
      run.transition?.(event);
    }
  };
  const ctl = new CoreTestControl(settings);
  const controller = new AbortController();
  const signal = controller.signal;
  const abort = () => controller.abort();
  process.once('SIGINT', abort);
  process.once('SIGTERM', abort);
  let workers;
  try {
    const preflight = await observer(c => ctl.client.execute(c), 'counts');
    if (!Number.isInteger(preflight.tick)) throw Error('SuiteObserver unavailable');
    if ((run.suite === 'spectator' || run.plan.some(m=>m.finale)) && await observer(c => ctl.client.execute(c), 'strict') !== true)
      throw Error('Enable strict-spectator-rule on the test server');
    await ctl.start();
    await ctl.leaseOffline();
    settings.deferShutdown = run.plan.some(m => m.sizes || m.uneven);
    workers = runShards(settings, settings.deferShutdown ? undefined : signal);
    await ctl.waitForReady({ signal, timeoutMs: 90000 });
    console.log(settings.count, 'signed clients ready');
    const command = async c => {
      const reply = (await ctl.client.execute(c)).replace(/§./g, '').trim();
      log({ c, reply });
      return reply;
    };
    if (!run.plan.some(m=>m.sizes)) {
      await command('cc team test --confirm');
      await new Promise(resolve => setTimeout(resolve, 2000));
    }
    await require('./suite-runner').execute({ ...run, clients, bus, signal, log, command, ctl, run });
  } finally {
    fs.writeFileSync(settings.stopFile, '');
    try {
      if (workers) {
        const report = await workers;
        fs.writeFileSync(path.join(dir, 'clients.json'), JSON.stringify(report), { mode: 0o600 });
        if (!report.success || report.activeAtFinish !== settings.count || report.players.some(p => !p.worldReady || p.deadAtFinish))
          throw Error('Client validation failed, see clients.json');
      }
    } finally {
      fs.closeSync(fd);
      if (ctl.sessionId) await ctl.stop();
      process.off('SIGINT', abort);
      process.off('SIGTERM', abort);
    }
  }
}
if (require.main === module) main(process.argv.slice(2)).catch(error => { console.error(error); process.exitCode = 1; });
module.exports = { options, main };
