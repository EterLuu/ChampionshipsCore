const { full, seats } = require('./suite-roster');
const { checkpoint, verifyExport, audit } = require('./suite-audit');
const { recoveryErrors } = require('./validation');
const { trigger } = require('./chaos');

const phases = ['SCHEDULE_COUNTDOWN','LOADING','INTRODUCTION','PREPARATION','COUNTDOWN','PROGRESS','END','HELD_INTERMISSION'];

function faultFor(seat, frame, size) {
  const phase = trigger(frame);
  const i = phases.indexOf(phase);
  if (i < 0 || frame.round !== 1 || seat >= size) return;
  // The LOADING disconnect occupies seat 3 on an eight-seat final. It cannot
  // also receive the PREPARATION death before the connection has returned.
  const start = size === 8 && phase === 'PREPARATION' ? 0 : i * 3 % size;
  const action = ['disconnect','void','death'][(seat - start + size) % size];
  if (action) return { phase, action };
}

function injectFaults({ competitors, run, m, drive, probe, result, check, wait, client, state, bot, bus, command, until }) {
  const fired = new Set(), pending = [];
  let cooldownStart, spectatorAt, cooldownEnd;
  result.faults = [];
  const inject = async (seat, t, spec) => {
    const { action, phase } = spec;
    const key = [seat,action,phase].join('/');
    if (fired.has(key)) return;
    fired.add(key);
    const event = { seat, ...spec, transition: t };
    result.faults.push(event);
    if (action === 'combat') {
      await wait(2000);
      const credit = await probe('combat ' + bot(seat));
      event.credit = credit;
      await wait(1500);
      const after = await state(credit.attacker);
      const expected = m.game === 'battlebox' ? 15 : 6;
      check(key + ' opponent credit', after.points - credit.before === expected, {credit,after});
      return;
    }
    // On small finale rosters, let reused seats finish recovering from their
    // countdown fault before testing live elimination. Dodgebolt pauses on quit.
    if (phase === 'PROGRESS' && m.teams === 2 && action !== 'disconnect') {
      await until(() => result.refereeReady && !client(seat)?.faults?.some(f =>
        !f.closed && f.game === m.game && f.phase !== 'PROGRESS' && !f.play?.verified),
      'active finalist before ' + action,15000);
    }
    // The server can process an RCON command before a busy shard handles IPC.
    // Require the specific seat to snapshot its counters first.
    // Preparation chat and the countdown can share a tick. Close this
    // connection on Paper's thread so a broadcast cannot race a closed socket.
    const serverDisconnect = phase === 'PREPARATION' && action === 'disconnect';
    const id = ['armed',m.game,t.serverTick,key].join('/');
    await new Promise((resolve,reject) => {
      const ack = applied => {
        clearTimeout(timeout);
        if (applied) resolve();
        else reject(Error(key + ' client unavailable'));
      };
      const timeout = setTimeout(() => {
        bus.off(id,ack);
        reject(Error(key + ' missing worker acknowledgement'));
      },8000);
      bus.once(id,ack);
      drive(seat, { type:'fault', id, fault:action, transition:t, serverDisconnect });
    });
    if (serverDisconnect) {
      await command('minecraft:kick ' + bot(seat) + ' preparation disconnect');
    } else if (action !== 'disconnect') {
      const receipt = await probe(action + ' ' + bot(seat));
      check(key + ' injected', receipt);
      if (m.game.startsWith('laser') && seat === 17 && phase === 'PROGRESS' && action === 'death')
        cooldownStart = receipt.tick;
    } else if (m.game === 'dodgebolt' && phase === 'PROGRESS') {
      await until(() => client(seat)?.faults?.some(f => f.serverTick === t.serverTick &&
        f.action === action && f.landing), 'finalist rejoin', 10000);
      const resumed = await command('cc finale dodgebolt resume ' + m.map);
      check('referee resumed after rejoin',resumed.includes('resume'),resumed);
      result.refereeReady = resumed.includes('resume');
    } else if (m.teams === 2 && phase === 'PROGRESS') {
      result.refereeReady = true;
    }
  };
  run.transition = ({ name, transition: t }) => {
    if (t.game !== m.game || t.round !== 1) return;
    const seat = Number(name.slice(-2));
    const roster = competitors || seats(m.sizes || full.slice(0,m.teams));
    const index = roster.indexOf(seat);
    if (index < 0) return;
    const spec = faultFor(index, t, roster.length);
    const send = s => pending.push(inject(seat,t,s).catch(e => check(e.message, false)));
    if (spec) send(spec);
    if (seat === 1 && trigger(t) === 'PROGRESS' && t.role === 'PLAYER' &&
      ['battlebox','frostbite-showdown'].includes(m.game)) send({ phase: 'PROGRESS', action: 'combat' });
    // Seat 17 receives the live death injection. Reconnect during its 80-tick
    // death wait and time the first subsequent PLAYER frame on the server clock.
    if (seat === 17 && trigger(t) === 'PROGRESS' && m.game.startsWith('laser')) {
      if (t.role === 'SPECTATOR' && spectatorAt == null) {
        spectatorAt = t.serverTick;
        send({ phase: 'PROGRESS', action: 'disconnect', cooldown: true });
      } else if (spectatorAt != null && t.role === 'PLAYER') cooldownEnd ??= t.serverTick;
    }
  };
  return async () => {
    run.transition = null;
    await Promise.all(pending);
    const has = (phase, action) => result.faults.some(f => f.phase === phase && f.action === action);
    for (const phase of new Set(result.phases.filter(id => id.startsWith('1/')).map(id => id.slice(2)))) {
      if (phases.includes(phase))
        check(phase + ' fault coverage', ['disconnect','void','death'].every(a => has(phase, a)));
    }
    check('fault probes present', result.faults.length > 0);
    if (['battlebox','frostbite-showdown'].includes(m.game))
      check('combat and non-combat disconnects', has('PROGRESS','combat') && has('PROGRESS','disconnect'));
    if (m.game.startsWith('laser'))
      check('no early laser respawn', spectatorAt >= cooldownStart && cooldownEnd - cooldownStart >= 80,
        {cooldownStart,spectatorAt,cooldownEnd});
    for (const { seat, transition, phase, action } of result.faults) {
      if (action === 'combat') continue;
      const recovery = client(seat)?.faults?.find(f => f.game === m.game && f.serverTick === transition.serverTick &&
        f.phase === phase && f.action === action);
      const errors = recovery ? recoveryErrors(recovery) : ['missing evidence'];
      check([seat,phase,action].join('/'), !errors.length, { recovery,errors });
    }
  };
}

const { topology, topologyMatches } = require('./suite-topology');

function scenario(ctx) {
  const { suite, check, command, m, result, run, clients, wait, db } = ctx;
  const matrix = (m.sizes || m.remote || m.kind === 'daily' || m.game === 'iamnotarobot' && ['all-games','faults'].includes(suite))
    && topology(ctx);
  return {
    async phase(p, stage) {
      if (m.game === 'iamnotarobot' && suite === 'faults' && stage === 'PROGRESS') {
        // The room fixture teleports the whole lane. Wait for the live drop,
        // death and reconnect to recover before moving any of those players.
        await ctx.until(() => ['disconnect','void','death'].every(action =>
          ctx.competitors.some(i => ctx.client(i)?.faults?.some(f =>
            f.game === m.game && f.phase === stage && f.action === action && f.play?.verified))),
        'verification lane members recovered',15000);
      }
      if (matrix) await matrix.phase(p, stage);
      if (m.game === 'dragoneggcarnival' && stage === 'PROGRESS' && !result.advancement) {
        // A tied clock enters sudden death. Exercise the real advancement
        // listener on an admitted finalist, leaving the other side untouched.
        await wait(4500);
        const roster = await ctx.probe('roster');
        const player = ctx.competitors.map(ctx.bot).find(name => roster[name] === 'COMPETITOR_ALIVE');
        if (!player) throw Error('No active Dragon Egg finalist');
        result.advancement = await command('minecraft:advancement grant ' + player + ' only minecraft:end/kill_dragon');
        check('dragon advancement fixture', result.advancement.includes(player),result.advancement);
      }
      if (stage === 'PROGRESS' && suite === 'all-games' && ['lasershowdown','battlebox'].includes(m.game)) {
        const topology = await ctx.probe('topology ' + ctx.bot(0));
        check('physical slots and roster', topologyMatches(m,topology), topology);
      }
      if (p.round > 1 && stage === 'COUNTDOWN' && suite === 'ux')
        check('17s round ' + p.round, p.timerRemaining === 17, p);
      if (stage === 'PROGRESS' && suite === 'championship' && m.game === 'dodgebolt') {
        const roster = await ctx.probe('roster');
        const finalists = Object.keys(roster).filter(k => roster[k].startsWith('COMPETITOR'));
        const leaders = Object.keys(JSON.parse(run.previous).live.teams).slice(0,2);
        const qualified = leaders.flatMap(team => {
          const t = Number(team.slice(4))-1;
          return Array.from({ length:(m.sizes || full)[t] },(_,i)=>ctx.bot(4*t+i));
        });
        check('two qualified teams', leaders.length === 2 && finalists.length === qualified.length &&
          qualified.every(name => finalists.includes(name)), { finalists, qualified });
      }
    },
    async finish() {
      if (matrix) matrix.finish();
      if (suite === 'ux') {
        const samples = ctx.competitors.map(ctx.client);
        const survivors = samples.flatMap(p => p.survivors || []).filter(h => h.game === m.game && h.roleAfter);
        check('free survivor movement and single arrival', survivors.length && survivors.every(h =>
          h.holdDistance > 0 && h.arrivals.length === 1), survivors);
        check('no UX alarms', samples.every(p => p.alarms === 0));
        check('round 2 observed', result.phases.includes('2/PROGRESS') && result.phases.includes('2/COUNTDOWN'));
      }
      if (suite === 'championship') {
        const current = await checkpoint(ctx);
        if (m.undo) {
          await command('cc event undo --confirm');
          await wait(3000);
          check('undo restores standings and score rows', await checkpoint(ctx) === run.previous);
        } else run.previous = current;
        if (m.game === 'tgttos') {
          check('six recorded', result.server.round === 6 && (!db || Object.keys(audit(db).order).length === 6));
          await verifyExport(ctx);
        }
        if (m.game === 'dodgebolt') await verifyExport(ctx);
      }
    },
  };
}
module.exports = { scenario, faultFor, injectFaults, topologyMatches };
