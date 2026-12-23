const { viewers, full, seats } = require('./suite-roster');
const external = 'EXTERNAL_SPECTATOR';
const idle = 'LOBBY_IDLE';
const { lobby, viewer } = require('./validation');
function distance(a, b) {
  return a.world !== b.world ? Infinity : Math.hypot(...a.xyz.map((n, i) => n - b.xyz[i]));
}

function scenario(f) {
  const { m, check, result, state, wait, until, chat, client, drive, click, use, probe, bot } = f;
  const [primary, second, third, fourth] = f.viewers || viewers;
  const join = (i, copy = 1, map = m.map) => chat(i, 'cc spectate ' + m.game + ' ' + map + ' ' + copy);
  async function inspect(i, label) {
    await wait(550);
    // RCON observes the new admission before the client has necessarily
    // processed the dimension transfer, role frame and spectator inventory.
    const { s,c } = await until(async () => {
      const s = await state(i), c = client(i);
      return viewer(s,c,f.clients?.size) && { s,c };
    }, label + ' spectator state', 3000);
    check(label, viewer(s,c,f.clients?.size), { s,c });
    return s;
  }
  async function settledLobby(i) {
    // Paper protects the player while the client acknowledges the dimension change.
    // Preserve the initial sample and require the raw Bukkit flag to clear too.
    let s = await state(i);
    if (s.invulnerable && !s.permanent)
      s = await until(async () => {
        const next = await state(i);
        return !next.invulnerable && next;
      }, 'client world acknowledgement ' + i, 2500);
    return s;
  }
  async function leave(i, hotbar) {
    if (hotbar) await use(i, 5);
    else chat(i, 'cc spectate leave');
    await wait(350);
    const s = await settledLobby(i);
    check((hotbar ? 'hotbar' : 'command') + ' lobby ' + i, lobby(s) && (i !== primary || s.kit.includes('AMETHYST_SHARD')), s);
  }
  async function battle() {
    await inspect(fourth, 'survived countdown to progress');
    await leave(fourth, false);
    join(second);
    await inspect(second, 'mid-game join');
    await leave(second, true);
    join(second);
    await inspect(second, 'rejoin');
    const attempts = client(second).attempts;
    drive(second, { type: 'disconnect' });
    await until(() => client(second)?.attempts > attempts && client(second).worldReady && client(second).active, 'reconnect', 12000);
    await wait(900);
    const restored = await settledLobby(second);
    check('reconnect lobby', lobby(restored) && client(second).projectedMode === 2, { restored, client: client(second) });
    chat(primary, 'cc spectate');
    await click(primary, 9);
    const a = await inspect(primary, 'GUI entry');
    await use(primary, 0);
    await wait(400);
    await use(primary, 7);
    await wait(450);
    const changed = await state(primary);
    check('night vision and speed', a.night !== changed.night && a.speed !== changed.speed, changed);
    await use(primary, 1);
    await click(primary, 0);
    const teleported = await state(primary);
    check('player teleport', distance(await state(0), teleported) < 4, teleported);
    const target = await state(0);
    drive(primary, { type: 'select', slot: 3 });
    drive(primary, { type: 'attack', id: target.id });
    const [x,y,z] = target.xyz.map(Math.floor);
    drive(primary, { type: 'dig', location: { x, y: y-1, z } });
    await wait(300);
    const after = await state(0);
    check('spectator interference', target.hp === after.hp && (await state(primary)).points === 0, {target,after});
    const beforeSwitch = client(primary).sidebarPackets;
    join(primary, 2);
    const b = await inspect(primary, 'copy 2');
    await use(primary, 8);
    await click(primary, 11);
    const c = await inspect(primary, 'copy 3');
    check('copies', [a,b,c].every((seat,i) => seat.copy === i+1 && seat.routes.length === 1
      && seat.routes[0] === seat.copy) && distance(a,b) > 1 && distance(b,c) > 1, [a,b,c]);
    const switched = client(primary);
    check('copy visibility and sidebar', switched.players.length > 0 && switched.sidebarPackets > beforeSwitch, switched);
    for (const i of [1,2,3]) join(primary, i);
    await wait(850);
    const rapid = await state(primary);
    check('rapid switch', rapid.copy === 3 && rapid.routes.length === 1 && rapid.routes[0] === 3
      && await probe('near ' + bot(primary)), rapid);
    await leave(primary, false);
    join(primary);
    await inspect(primary, 'settlement viewer');
  }
  let followed = false;
  const rounds = [];
  async function follow(p, stage) {
    if (!followed && p.round === 1 && ['INTRODUCTION','PREPARATION','COUNTDOWN','PROGRESS'].includes(stage)) {
      followed = true;
      join(primary, 1, p.map);
      await inspect(primary, 'first round entry');
    }
    if (stage !== 'PROGRESS') return;
    const s = await inspect(primary, 'follow ' + p.round);
    const previous = rounds.at(-1);
    if (previous && ['tntrun','tgttos'].includes(m.game))
      check('new cell ' + p.round, distance(previous.state,s) > 1, [previous.state,s]);
    rounds.push({ round: p.round, map: p.map, state: s });
    check('active destination ' + p.round, !s.held && s.world === s.arena && s.map === p.map, s);
    if (m.game === 'battlebox') {
      if (p.round === 1) {
        await probe('death ' + bot(1));
        await until(async () => (await state(1)).role === 'COMPETITOR_SPECTATING', 'internal viewer');
        await wait(450);
        const internal = await state(1);
        check('eliminated compass', internal.mode === 'SPECTATOR' && client(1).projectedMode === 2
          && client(1).hotbar[8] === 'compass' && client(1).role === 'SPECTATOR', {internal, client:client(1)});
        await use(1, 8);
        await click(1, 0);
        const teammate = await state(0);
        const dest = await state(1);
        check('teammate first', distance(teammate, dest) < 5, {teammate,dest});
      } else if (p.round === 2) {
        const alive = await state(1);
        check('participant resumed', alive.role === 'COMPETITOR_ALIVE' && client(1).role === 'PLAYER', alive);
      }
    }
  }
  return {
    async phase(p, stage) {
      if (stage === 'PROGRESS' && m.game === 'laserbox') {
        join(primary);
        await inspect(primary, 'laser viewer');
        await require('./suite-physics').laser(f);
      }
      if (stage === 'PROGRESS' && m.game === 'bingo') {
        join(primary);
        await wait(700);
        const s = await state(primary);
        check('local Bingo viewer', s.role === external && s.mode === 'SPECTATOR' && client(primary).projectedMode === 2, s);
        await require('./suite-physics').physical(f);
        await leave(primary, false);
      }
      if (stage === 'PROGRESS' && m.game === 'skyblockle') {
        join(primary);
        await inspect(primary, 'mount viewer');
        await require('./suite-physics').physical(f);
      }
      if (m.kind === 'event') return follow(p, stage);
      if (stage === 'PROGRESS' && ['lasershowdown','buildmart'].includes(m.game)) {
        join(primary);
        await inspect(primary, m.game);
        const positions = [];
        for (const slot of [9,10]) {
          await use(primary, 8);
          const menu = await click(primary, 9);
          await click(primary, slot, menu);
          positions.push(await inspect(primary, 'destination ' + slot));
        }
        check('destination changed', distance(...positions) > 1, positions);
      }
      if (stage === 'PROGRESS' && m.game === 'dodgebolt') {
        const outsiders = seats(m.sizes || full).filter(i => i >= 8);
        if (p.round === 1) join(outsiders);
        join(0);
        if (p.round === 1) join(primary);
        await wait(1800);
        const roster = await probe('roster');
        check(outsiders.length + ' non-finalists', outsiders.every(i => roster[bot(i)] === external), roster);
        check('active finalist rejected', roster[bot(0)] === 'COMPETITOR_ALIVE', roster);
        await inspect(primary, 'finale');
        for (const i of [4,5,6,7]) await probe('death ' + bot(i));
      }
      if (m.game === 'battlebox') {
        if (stage === 'PREPARATION' || stage === 'INTRODUCTION') {
          join(fourth);
          join(60);
          join(third);
          await inspect(third, stage);
          const s = await state(60);
          check('regular strict rejection', s.role === idle, s);
          await leave(third, false);
        }
        if (stage === 'COUNTDOWN') {
          join(third);
          await inspect(third, stage);
          const carried = await state(fourth);
          check('survived preparation to countdown', viewer(carried,client(fourth)), carried);
          await leave(third, true);
          join(third);
        }
        if (stage === 'PROGRESS') await battle();
        if (stage === 'END') await leave(third, false);
      }
    },
    async finish() {
      const s = await settledLobby(primary);
      check('inventory restoration', lobby(s) && s.kit.includes('AMETHYST_SHARD'), s);
      const counts = result.server.counts;
      if (m.game === 'battlebox' && m.kind === 'game') {
        check('phase coverage', ['LOADING','PREPARATION','COUNTDOWN','PROGRESS','END']
          .every(stage => result.phases.includes('1/' + stage)), result.phases);
      }
      if (m.kind === 'event') {
        check('three rounds without re-entry', rounds.length >= 3 && rounds.every((r,i) => r.round === i+1), rounds);
        check('protected intermission', counts['EXTERNAL_SPECTATOR.HELD_INTERMISSION'] > 0, counts);
      }
      check('every tick', counts.returnedTicks > 0 && !counts.dirtyLobby && !counts.wrongMode && !counts.spectatorDamage && !counts.spectatorBlock && !counts.spectatorLaunch, counts);
    },
  };
}
module.exports = { scenario, viewer, lobby, distance };
