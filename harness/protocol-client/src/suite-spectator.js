const external = 'EXTERNAL_SPECTATOR';
const idle = 'LOBBY_IDLE';
const { lobby, viewer } = require('./validation');
function distance(a, b) {
  return a.world !== b.world ? Infinity : Math.hypot(...a.xyz.map((n, i) => n - b.xyz[i]));
}

function scenario(f) {
  const { m, check, result, state, wait, until, chat, client, drive, click, use, probe, bot } = f;
  const join = (i, copy = 1, map = m.map) => chat(i, 'cc spectate ' + m.game + ' ' + map + ' ' + copy);
  async function inspect(i, label) {
    await wait(550);
    const s = await state(i), c = client(i);
    check(label, viewer(s,c), { s,c });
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
    check((hotbar ? 'hotbar' : 'command') + ' lobby ' + i, lobby(s) && (i !== 64 || s.kit.includes('AMETHYST_SHARD')), s);
  }
  async function battle() {
    await inspect(67, 'survived countdown to progress');
    await leave(67, false);
    join(65);
    await inspect(65, 'mid-game join');
    await leave(65, true);
    join(65);
    await inspect(65, 'rejoin');
    const attempts = client(65).attempts;
    drive(65, { type: 'disconnect' });
    await until(() => client(65)?.attempts > attempts && client(65).worldReady && client(65).active, 'reconnect', 12000);
    await wait(900);
    const restored = await settledLobby(65);
    check('reconnect lobby', lobby(restored) && client(65).projectedMode === 2, { restored, client: client(65) });
    chat(64, 'cc spectate');
    await click(64, 9);
    const a = await inspect(64, 'GUI entry');
    await use(64, 0);
    await wait(400);
    await use(64, 7);
    await wait(450);
    const changed = await state(64);
    check('night vision and speed', a.night !== changed.night && a.speed !== changed.speed, changed);
    await use(64, 1);
    await click(64, 0);
    const teleported = await state(64);
    check('player teleport', distance(await state(0), teleported) < 4, teleported);
    const target = await state(0);
    drive(64, { type: 'select', slot: 3 });
    drive(64, { type: 'attack', id: target.id });
    const [x,y,z] = target.xyz.map(Math.floor);
    drive(64, { type: 'dig', location: { x, y: y-1, z } });
    await wait(300);
    const after = await state(0);
    check('spectator interference', target.hp === after.hp && (await state(64)).points === 0, {target,after});
    const beforeSwitch = client(64).sidebarPackets;
    join(64, 2);
    const b = await inspect(64, 'copy 2');
    await use(64, 8);
    await click(64, 11);
    const c = await inspect(64, 'copy 3');
    check('copies', [a,b,c].every((seat,i) => seat.copy === i+1 && seat.routes.length === 1
      && seat.routes[0] === seat.copy) && distance(a,b) > 1 && distance(b,c) > 1, [a,b,c]);
    const switched = client(64);
    check('copy visibility and sidebar', switched.players.length > 0 && switched.sidebarPackets > beforeSwitch, switched);
    for (const i of [1,2,3]) join(64, i);
    await wait(850);
    const rapid = await state(64);
    check('rapid switch', rapid.copy === 3 && rapid.routes.length === 1 && rapid.routes[0] === 3
      && await probe('near ' + bot(64)), rapid);
    await leave(64, false);
    join(64);
    await inspect(64, 'settlement viewer');
  }
  let followed = false;
  const rounds = [];
  async function follow(p, stage) {
    if (!followed && p.round === 1 && ['INTRODUCTION','PREPARATION','COUNTDOWN','PROGRESS'].includes(stage)) {
      followed = true;
      join(64, 1, p.map);
      await inspect(64, 'first round entry');
    }
    if (stage !== 'PROGRESS') return;
    const s = await inspect(64, 'follow ' + p.round);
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
        join(64);
        await inspect(64, 'laser viewer');
        await require('./suite-physics').laser(f);
      }
      if (stage === 'PROGRESS' && m.game === 'bingo') {
        join(64);
        await wait(700);
        const s = await state(64);
        check('local Bingo viewer', s.role === external && s.mode === 'SPECTATOR' && client(64).projectedMode === 2, s);
        await require('./suite-physics').physical(f);
        await leave(64, false);
      }
      if (stage === 'PROGRESS' && m.game === 'skyblockle') {
        join(64);
        await inspect(64, 'mount viewer');
        await require('./suite-physics').physical(f);
      }
      if (m.kind === 'event') return follow(p, stage);
      if (stage === 'PROGRESS' && ['lasershowdown','buildmart'].includes(m.game)) {
        join(64);
        await inspect(64, m.game);
        const positions = [];
        for (const slot of [9,10]) {
          await use(64, 8);
          const menu = await click(64, 9);
          await click(64, slot, menu);
          positions.push(await inspect(64, 'destination ' + slot));
        }
        check('destination changed', distance(...positions) > 1, positions);
      }
      if (stage === 'PROGRESS' && m.game === 'dodgebolt') {
        const outsiders = Array.from({ length: 56 }, (_, i) => i + 8);
        if (p.round === 1) join(outsiders);
        join(0);
        if (p.round === 1) join(64);
        await wait(1800);
        const roster = await probe('roster');
        check('56 non-finalists', outsiders.every(i => roster[bot(i)] === external), roster);
        check('active finalist rejected', roster[bot(0)] === 'COMPETITOR_ALIVE', roster);
        await inspect(64, 'finale');
        for (const i of [4,5,6,7]) await probe('death ' + bot(i));
      }
      if (m.game === 'battlebox') {
        if (stage === 'PREPARATION' || stage === 'INTRODUCTION') {
          join(67);
          join(60);
          join(66);
          await inspect(66, stage);
          const s = await state(60);
          check('regular strict rejection', s.role === idle, s);
          await leave(66, false);
        }
        if (stage === 'COUNTDOWN') {
          join(66);
          await inspect(66, stage);
          const carried = await state(67);
          check('survived preparation to countdown', viewer(carried,client(67)), carried);
          await leave(66, true);
          join(66);
        }
        if (stage === 'PROGRESS') await battle();
        if (stage === 'END') await leave(66, false);
      }
    },
    async finish() {
      const s = await settledLobby(64);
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
