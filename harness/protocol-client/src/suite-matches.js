const { checkpoint, verifyExport, audit } = require('./suite-audit');
const { recoveryErrors } = require('./validation');
const { trigger } = require('./chaos');

const phases = ['SCHEDULE_COUNTDOWN','LOADING','INTRODUCTION','PREPARATION','COUNTDOWN','PROGRESS','END','HELD_INTERMISSION'];

function faultFor(seat, frame, size) {
  const phase = trigger(frame);
  const i = phases.indexOf(phase);
  if (i < 0 || frame.round !== 1 || seat >= size) return;
  const action = ['disconnect','void','death'][(seat - i * 3 % size + size) % size];
  if (action) return { phase, action };
}

function injectFaults({ run, m, drive, probe, result, check, wait, client, state, bot }) {
  const fired = new Set(), pending = [];
  let cooldownStart, cooldownEnd;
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
    drive(seat, { type: 'fault', fault: action, transition: t });
    if (action !== 'disconnect') check(key + ' injected', await probe(action + ' ' + bot(seat)));
  };
  run.transition = ({ name, transition: t }) => {
    if (t.game !== m.game || t.round !== 1) return;
    const seat = Number(name.slice(-2));
    const spec = faultFor(seat, t, (m.teams || 16) * 4);
    const send = s => pending.push(inject(seat,t,s).catch(e => check(e.message, false)));
    if (spec) send(spec);
    if (seat === 1 && trigger(t) === 'PROGRESS' && t.role === 'PLAYER' &&
      ['battlebox','frostbite-showdown'].includes(m.game)) send({ phase: 'PROGRESS', action: 'combat' });
    // Seat 17 receives the live death injection. Reconnect during its 80-tick
    // death wait and time the first subsequent PLAYER frame on the server clock.
    if (seat === 17 && trigger(t) === 'PROGRESS' && m.game.startsWith('laser')) {
      if (t.role === 'SPECTATOR' && cooldownStart == null) {
        cooldownStart = t.serverTick;
        send({ phase: 'PROGRESS', action: 'disconnect', cooldown: true });
      } else if (cooldownStart != null && t.role === 'PLAYER') cooldownEnd ??= t.serverTick;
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
      check('no early laser respawn', cooldownEnd - cooldownStart >= 80, {cooldownStart,cooldownEnd});
    for (const { seat, transition, phase, action } of result.faults) {
      if (action === 'combat') continue;
      const recovery = client(seat)?.faults?.find(f => f.game === m.game && f.serverTick === transition.serverTick &&
        f.phase === phase && f.action === action);
      const errors = recovery ? recoveryErrors(recovery) : ['missing evidence'];
      check([seat,phase,action].join('/'), !errors.length, { recovery,errors });
    }
  };
}

function topologyMatches(m, { playable, active, copies, seats }) {
  const players = m.uneven ? Array.from({length:m.teams}, (_,i) => [2,3,4,1][i%4])
    .reduce((a,b) => a+b, 0) : m.teams * 4;
  if (seats !== players) return false;
  if (m.game === 'battlebox')
    return copies.length === m.teams / 2 && new Set(copies).size === copies.length;
  const count = Math.max(1, Math.ceil(m.teams * playable.length / 16));
  return playable.length > 0 && active.length === count && active.every((id,i) => id === playable[i]);
}

function scenario(ctx) {
  const { suite, check, command, m, result, run, clients, wait, db } = ctx;
  return {
    async phase(p, stage) {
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
        const qualified = leaders.flatMap(team => Array.from({ length: 4 },
          (_,seat) => ctx.bot((Number(team.slice(4))-1)*4 + seat)));
        check('two qualified teams', finalists.length === 8 && qualified.length === 8 &&
          qualified.every(name => finalists.includes(name)), { finalists, qualified });
      }
    },
    async finish() {
      if (suite === 'ux') {
        const samples = [...clients.values()].filter(p => p.name < 'autobot64');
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
