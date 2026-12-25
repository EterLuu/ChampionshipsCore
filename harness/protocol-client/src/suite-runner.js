const fs = require('node:fs');
const path = require('node:path');
const { setTimeout: sleep } = require('node:timers/promises');
const { AdaptiveTickGovernor } = require('./tick-governor');
const { bot, seats, full, viewers, withRosters, teamName } = require('./suite-roster');
const { observer } = require('./core-control');
const { protocolTotals, checkProtocol, formalVote } = require('./suite-audit');
const { trigger } = require('./chaos');


function startCommand({ game, map, kind, teams, sizes, finalists }) {
  if (kind === 'daily') return 'cc play join ' + game;
  if (finalists) return ['cc',kind,'start',game,map || 'auto',...finalists].join(' ');
  if (sizes) return ['cc',kind,'start',game,map,...(finalists || ['all'])].join(' ');
  const args = Array.from({ length: teams || 0 }, (_, i) => teamName(i));
  return ['cc', kind, 'start', game, kind === 'game' ? map : teams && 'auto', ...args].filter(Boolean).join(' ');
}

// Exercise the same ten physical teams with repeating 2/3/4/1 player rosters.
async function resizeRoster(command, wait, restore) {
  const removed = [];
  for (let i = 0; i < 10; i++) {
    for (let j = [2,3,4,1][i % 4]; j < 4; j++) {
      const name = bot(4*i + j);
      removed.push(name);
      const team = teamName(i);
      await command(['cc team member', restore ? 'add' : 'delete', team, name].join(' '));
      await wait(200);
    }
  }
  await wait(2000);
  const listing = await command('cc team list');
  if (!listing.includes(bot(0)) || removed.some(name => listing.includes(name) !== restore))
    throw Error('Uneven team roster did not converge');
}

function matchPhase(frames, courts) {
  const latest = frames.sort((a,b) => (b.frameTime||0)-(a.frameTime||0) || b.serverTick-a.serverTick)[0];
  // A solo-vs-solo court can send END just after the other courts start.
  // Keep reporting live play in that round without reviving a previous round.
  if (courts > 1 && latest)
    return frames.find(p => p.round === latest.round && trigger(p) === 'PROGRESS') || latest;
  return latest;
}

async function awaitWorkerRelease(game, probe, until, wait) {
  // Proxy returns are visible in the lobby before the Worker releases its roster.
  return until(async () => {
    if (await probe('released ' + game) === true) return true;
    await wait(400);
    return false;
  }, game + ' Worker release', 120000);
}

async function execute(ctx) {
  const { plan, signal, clients, log, command, ctl, run, bus, dir, suite } = ctx;
  const results = [];
  const save = () => fs.writeFileSync(path.join(dir, 'results.json'), JSON.stringify(results, null, 2));
  const wait = ctx.wait || (ms => sleep(ms, undefined, { signal }));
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
  const online = ctx.settings?.count ?? (clients.size || seats(full).length + viewers.length);
  await until(() => [...clients.values()].filter(p => p.active && p.worldReady).length === online, 'play clients', 20000);
  if (suite === 'spectator') {
    for (const i of viewers) {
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
  await withRosters(command, probe, async shape => {
    for (const m of plan) {
      signal?.throwIfAborted();
      await play(m,shape);
    }
  }, ctx.wait);
  if (results.some(r => r.errors.length)) throw Error('Suite failed, see results.json');

  async function play(m,shape) {
    if (m.sizes) await shape(m.sizes);
    const sizes = m.sizes || full.slice(0,m.teams).map((n,i)=>m.uneven ? [2,3,4,1][i%4] : n);
    const competitors = m.players ? Array.from({length:m.players}, (_,i)=>i) : seats(sizes);
    const playing = new Set(competitors.map(bot));
    const result = { ...m, checks: [], errors: [], phases: [] };
    results.push(result);
    const check = (label, ok, evidence) => {
      log({ label, ok: !!ok, evidence });
      console.log(ok ? 'PASS' : 'FAIL', label);
      (ok ? result.checks : result.errors).push(label);
    };
    if (m.vote) await formalVote({ clients, command, until, chat, check, wait, sizes:m.sizes });
    const baseline = protocolTotals(clients);
    const governor = run.governor = new AdaptiveTickGovernor(ctl.client, {
      pinned: m.native || (suite === 'faults' && m.kind === 'event' && m.game === 'tntrun'), minTps: 40, maxTps: suite === 'faults' && m.kind === 'event' ? 40 :
        suite === 'spectator' || suite === 'faults' || m.faults ? 60 : 100 });
    let mode, launched = false, completed = false;
    try {
      await governor.start();
      if (m.uneven) await resizeRoster(command, wait, false);
      await probe('reset');
      if (suite === 'spectator') await command('minecraft:item replace entity ' + bot(viewers[0]) + ' inventory.0 with minecraft:amethyst_shard');
      const before = await probe('counts');
      const flow = { ...ctx, m, viewers, competitors, baseline, result, check, client, state, probe, wait, until, drive, use, chat, click, bot };
      const verifyFaults = (suite === 'faults' || m.faults) && require('./suite-matches').injectFaults(flow);
      let start = startCommand(m);
      if (m.finale || (suite === 'championship' && m.game === 'dodgebolt')) {
        if (m.finale && !await probe('strict')) throw Error('Strict spectators required');
        const board = m.finalists ? [] : await probe('qualification');
        flow.qualified = m.finalists || board.slice(0,2).map(row=>row.team);
        if (flow.qualified.length !== 2 || flow.qualified.some(t=>!/^test\d\d$/.test(t)))
          throw Error('Missing qualified test teams');
        // FinaleStart requires an explicit ruling for a tie at the cut. Retain
        // the order of the published standings for this isolated fixture only.
        if (board.length > 2 && board[1].points === board[2].points) {
          result.tieBreak = { board, selected:flow.qualified };
          start = startCommand({ ...m, finalists:flow.qualified });
        }
      }
      const prior = flow.prior = new Map([...clients.values()].map(p=>[p.name,p.frameTime]));
      if (m.kind === 'daily') {
        mode = await probe('mode');
        if (!['DAILY','CHAMPIONSHIP'].includes(mode)) throw Error('Unknown lobby mode');
        await command('cc switch daily');
        chat(competitors,start);
      } else {
        let response = await command(start);
        // The previous Worker generation drains after the last player returns.
        // Retry only an explicit rejection, never an ambiguous admission.
        if (m.remote && m.game === 'bingo' && response.includes('Bingo 执行端拒绝启动')) {
          await until(async () => {
            await wait(2000);
            response = await command(start);
            return !response.includes('Bingo 执行端拒绝启动');
          }, 'Bingo generation release',90000);
        }
        console.log(start, response.slice(0,110));
        if (m.rejectOdd) {
          check('manual odd rejection',response.includes('双队比赛需要双数队伍'),response);
          check('no leaked reservations',await probe('free '+m.game+' '+m.map));
          launched = !result.checks.includes('no leaked reservations');
          completed = result.errors.length === 0;
          if (!completed) throw Error('Invalid manual odd rejection');
          return;
        }
      }
      launched = true;
      const phase = () => matchPhase([...clients.values()].filter(p => playing.has(p.name) && p.game === m.game
        && p.stage && p.stage !== 'WAITING' && (p.server === 'core' || !p.server ?
          p.serverTick >= before.tick : p.frameTime > (prior.get(p.name) || 0))), m.courts);
      await until(phase, 'admission ' + m.game, m.kind === 'daily' || m.game === 'bingo' ? 180000 : 45000);
      const action = suite === 'spectator' ? require('./suite-spectator').scenario(flow) : require('./suite-matches').scenario(flow);
      let previous, settled = 0, returnDeadline = Infinity;
      const deadline = Date.now() + 3600000;
      while (Date.now() < deadline) {
        if (Date.now() > deadline - 3300000 && !result.phases.some(x => x.endsWith('/PROGRESS')))
          throw Error('No progress stage for ' + m.game);
        if (Date.now() > returnDeadline) throw Error('Worker did not return DAILY participants');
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
            if (m.kind === 'daily' && trigger(p) === 'PROGRESS') returnDeadline = Date.now() + 90000;
          }
        }
        if (result.phases.some(x => x.endsWith('/PROGRESS'))) {
          const roster = Object.values(await probe('roster'));
          settled = roster.length === online && roster.every(x => x === 'LOBBY_IDLE') ? settled + 1 : 0;
          if (settled >= 4) break;
        }
        await wait(250);
      }
      check('settled', settled >= 4);
      completed = settled >= 4;
      if (completed && m.remote)
        check('Worker release acknowledged', await awaitWorkerRelease(m.game, probe, until, wait));
      result.server = await probe('counts');
      result.protocol = checkProtocol(clients, baseline, m.game, suite, check);
      await action.finish();
      if (verifyFaults) await verifyFaults();
      if (ctx.db) {
        const audit = require('./suite-audit').audit(ctx.db);
        check('no external score rows', audit.external === 0, audit);
      }
      if (!completed) throw Error('Unsettled ' + m.game);
    } finally {
      run.transition = null;
      try {
        if (launched && !completed && m.kind === 'event') await command('cc event stop ' + m.game);
        if (launched && !completed && m.kind === 'game' && m.sizes)
          await command('cc game stop ' + m.game + ' ' + m.map + ' 1 --confirm');
        if (mode && !completed) chat(competitors,'cc play leave');
      } finally {
        try {
          if (mode) {
            await command('cc switch ' + mode.toLowerCase());
            if (await probe('mode') !== mode) throw Error('Lobby mode restoration failed');
          }
        } finally { await governor.stop(); }
      }
      try {
        result.tps = governor.history;
        save();
      } finally {
        if (m.uneven) await resizeRoster(command, ms => sleep(ms), true);
      }
    }
    await wait(1400);
    // Core releases the roster before all clients have received lobby terrain.
    let stable = 0;
    await until(() => {
      const ready = [...clients.values()].filter(p=>p.active && p.worldReady &&
        (!p.world || p.world === p.lobbyWorld)).length === online;
      stable = ready ? stable + 1 : 0;
      return stable >= 5;
    }, 'lobby terrain after ' + m.game, 20000);
  }
}
module.exports = { execute, startCommand, resizeRoster, matchPhase, awaitWorkerRelease };
