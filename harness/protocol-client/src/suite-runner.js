const fs = require('node:fs');
const path = require('node:path');
const { setTimeout: sleep } = require('node:timers/promises');
const { AdaptiveTickGovernor } = require('./tick-governor');
const { username } = require('./roster');
const { observer } = require('./core-control');
const { protocolTotals, checkProtocol, formalVote } = require('./suite-audit');
const { trigger } = require('./chaos');
const bot = i => username('autobot', i);

function startCommand({ game, map, kind, teams }) {
  const args = Array.from({ length: teams || 0 }, (_, i) => 'test' + String(i + 1).padStart(2, '0'));
  return ['cc', kind, 'start', game, kind === 'game' ? map : teams && 'auto', ...args].filter(Boolean).join(' ');
}

// Exercise the same ten physical teams with repeating 2/3/4/1 player rosters.
async function resizeRoster(command, wait, restore) {
  const removed = [];
  for (let i = 0; i < 10; i++) {
    for (let j = [2,3,4,1][i % 4]; j < 4; j++) {
      const name = bot(4*i + j);
      removed.push(name);
      const team = 'test' + String(i+1).padStart(2,'0');
      await command(['cc team member', restore ? 'add' : 'delete', team, name].join(' '));
      await wait(200);
    }
  }
  await wait(2000);
  const listing = await command('cc team list');
  if (!listing.includes(bot(0)) || removed.some(name => listing.includes(name) !== restore))
    throw Error('Uneven team roster did not converge');
}

async function execute(ctx) {
  const { plan, signal, clients, log, command, ctl, run, bus, dir, suite } = ctx;
  const results = [];
  const save = () => fs.writeFileSync(path.join(dir, 'results.json'), JSON.stringify(results, null, 2));
  const wait = ms => sleep(ms, undefined, { signal });
  async function until(test, description, timeout = 4000) {
    const end = Date.now() + timeout;
    do {
      const value = await test();
      if (value) return value;
      await wait(100);
    } while (Date.now() < end);
    throw Error('Timeout waiting for ' + description);
  }
  const probe = request => observer(command, request);
  const client = i => clients.get(bot(i));
  const state = i => probe('state ' + bot(i));
  const drive = (i, action) => {
    const indices = Array.isArray(i) ? i : [i];
    log({ indices, action });
    bus.emit('drive', { indices, action });
  };
  const chat = (i, command) => drive(i, { type: 'command', command });
  const use = async (i, slot) => {
    drive(i, { type: 'select', slot });
    await wait(160);
    drive(i, { type: 'use', slot });
  };
  const click = async (i, slot, previous) => {
    const windowId = await until(() => {
      const id = client(i)?.windowId;
      return id !== previous && id;
    }, 'menu ' + i);
    await wait(180);
    drive(i, { type: 'click', slot, windowId });
    await wait(350);
    return windowId;
  };
  await until(() => [...clients.values()].filter(p => p.active && p.worldReady).length === 68, '68 play clients', 20000);
  if (suite === 'spectator') {
    for (let i = 64; i < 68; i++) {
      const s = await state(i);
      if (s.role !== 'LOBBY_IDLE') throw Error('Viewer already assigned');
      await command('minecraft:clear ' + bot(i));
      await command('minecraft:effect clear ' + bot(i));
      await command('minecraft:gamemode adventure ' + bot(i));
    }
  }
  if (suite === 'championship') {
    await command('cc event reset --confirm');
    await wait(2000);
    if ((await probe('counts')).round !== 0) throw Error('Event standings were not reset');
  }
  for (const m of plan) {
    const result = { ...m, checks: [], errors: [], phases: [] };
    results.push(result);
    const check = (label, ok, evidence) => {
      log({ label, ok: !!ok, evidence });
      console.log(ok ? 'PASS' : 'FAIL', label);
      (ok ? result.checks : result.errors).push(label);
    };
    if (m.vote) await formalVote({ clients, command, until, chat, check, wait });
    const baseline = protocolTotals(clients);
    const governor = run.governor = new AdaptiveTickGovernor(ctl.client, {
      pinned: m.native, minTps: 40, maxTps: suite === 'spectator' ? 60 : 100 });
    await governor.start();
    try {
      if (m.uneven) await resizeRoster(command, wait, false);
      await probe('reset');
      if (suite === 'spectator') await command('minecraft:item replace entity autobot64 inventory.0 with minecraft:amethyst_shard');
      const before = await probe('counts');
      const flow = { ...ctx, m, result, check, client, state, probe, wait, until, drive, use, chat, click, bot };
      const verifyFaults = suite === 'faults' && require('./suite-matches').injectFaults(flow);
      const start = startCommand(m);
      console.log(start, (await command(start)).slice(0, 110));
      const phase = () => [...clients.values()].filter(p => p.game === m.game && p.serverTick >= before.tick
        && p.name < 'autobot64' && p.stage && p.stage !== 'WAITING').sort((a, b) => b.serverTick - a.serverTick)[0];
      await until(phase, 'admission ' + m.game, 45000);
      const action = suite === 'spectator' ? require('./suite-spectator').scenario(flow) : require('./suite-matches').scenario(flow);
      let previous, settled = 0;
      const deadline = Date.now() + 3600000;
      while (Date.now() < deadline) {
        if (Date.now() > deadline - 3300000 && !result.phases.some(x => x.endsWith('/PROGRESS')))
          throw Error('No progress stage for ' + m.game);
        if (governor.failure) throw governor.failure;
        const p = phase();
        if (p) {
          const key = p.round + '/' + trigger(p);
          if (key !== previous) {
            previous = key;
            console.log(key, p.map, p.timerRemaining);
            result.phases.push(key);
            save();
            try { await action.phase(p, trigger(p)); }
            catch (error) { check(key + ' ' + error.message, false); }
          }
        }
        if (result.phases.some(x => x.endsWith('/PROGRESS'))) {
          const roster = Object.values(await probe('roster'));
          settled = roster.length === 68 && roster.every(x => x === 'LOBBY_IDLE') ? settled + 1 : 0;
          if (settled >= 4) break;
        }
        await wait(250);
      }
      check('settled', settled >= 4);
      result.server = await probe('counts');
      result.protocol = checkProtocol(clients, baseline, m.game, suite, check);
      await action.finish();
      if (verifyFaults) await verifyFaults();
      if (ctx.db) {
        const audit = require('./suite-audit').audit(ctx.db);
        check('no external score rows', audit.external === 0, audit);
      }
      if (!settled) throw Error('Unsettled ' + m.game);
    } finally {
      try {
        await governor.stop();
      } finally {
        result.tps = governor.history;
        save();
        if (m.uneven) await resizeRoster(command, ms => sleep(ms), true);
      }
    }
    await wait(1400);
  }
  if (results.some(r => r.errors.length)) throw Error('Suite failed, see results.json');
}
module.exports = { execute, startCommand, resizeRoster };
