const { distance } = require('./suite-spectator');

function aligned([a, external, internal, b]) {
  const between = s => s.world === a.world && s.world === b.world &&
    Math.abs(distance(a,s) + distance(s,b) - distance(a,b)) < 0.01 && distance(s,b) <= 0.52;
  return distance(a,b) <= 2.51 && distance(a,b) >= 2 && between(external) && between(internal)
    && external.mode === 'SPECTATOR' && internal.mode === 'SPECTATOR';
}

async function physical(f) {
  const { check, state, wait, until, drive, client, probe, bot } = f;
  const pair = [64, 1], seats = [0, ...pair, 4];
  const setup = operation => probe([operation,...pair.map(bot),bot(0),bot(4)].join(' '));
  const sample = () => Promise.all(seats.map(state));
  const done = () => until(async () => {
    const s = await probe('counts');
    return !s.remaining && s;
  }, 'physical sample', 16000);
  const bingo = f.m.game === 'bingo';
  await probe((bingo ? 'bingo-viewer ' : 'death ') + bot(1));
  await until(async () => (await state(1)).role === 'COMPETITOR_SPECTATING', 'elimination', 7000);
  await wait(500);
  if (!bingo) try {
    const { id, position } = await until(async () => {
      try { return await probe('back ' + [64,1,0,4,2].map(bot).join(' ')); }
      catch (e) { if (!e.message.includes('NoSuchElementException')) throw e; }
    }, 'team mount spawn', 24000);
    drive(2, { type: 'walk' });
    await wait(350);
    const viewers = pair.map(client);
    for (let i = 0; i < 18; i++) {
      drive(2, { type: 'steer', position: { ...position, z: position.z + (i+1)*0.11 } });
      drive(pair, { type: 'walk' });
      drive(pair, { type: 'mount', id });
      await wait(50);
    }
    const back = await done();
    const c = back.counts;
    check('P1 dorsal contact', c.backTicks === 120 && c.ridden === 120 && !c.passenger && !c.still && !c.unknownStill
      && back.distance > 0.5 && c.mountKilled && c.pilotCredit && !c.viewerCredit && !c.creditUnavailable && viewers.every(v => v.projectedMode === 2), { back, viewers });
  } catch (e) { check('P1 ' + e.message, false); }
  try {
    if (!await setup('platform')) throw Error('platform teleport denied');
    await wait(450);
    for (const kind of bingo ? [] : ['melee','arrow','snowball','ender_pearl']) {
      if (!await setup('line')) throw Error('line placement denied');
      await wait(700);
      const line = await sample();
      const [a, x, y, b] = line;
      const visible = client(0).players;
      const geometry = aligned(line);
      if (kind === 'melee') {
        check('P4 tracking', visible.includes(b.id) && !visible.includes(x.id) && !visible.includes(y.id), { visible,line });
        drive(0, { type: 'attack', id: b.id });
      } else await setup(kind);
      await wait(240);
      const after = await state(4);
      const { counts } = await probe('counts');
      const evidence = { line, after, counts };
      if (kind === 'melee') check('P4 melee', geometry && counts.melee === 1 && counts.meleeMilliDamage > 0 && distance(b,after) > 0.1, evidence);
      else check('P3 ' + kind, geometry && counts[kind.toUpperCase()] && !counts.blocked &&
        (kind !== 'arrow' || (counts.arrowDamage && counts.arrowMilliDamage > 0)), evidence);
      await wait(500);
    }
    const mobs = ['zombie','stray','blaze'];
    if (!bingo) mobs.push('ender_dragon');
    for (const mob of mobs) {
      const prev = (await probe('counts')).counts;
      await setup(mob);
      const result = await done();
      const diff = k => (result.counts[k] || 0) - (prev[k] || 0);
      check('P2 ' + mob, diff('mobTicks') >= 100 && diff('alone') === 30 &&
        (mob === 'ender_dragon' ? diff('dragonAcquired') > 0 && !diff('prematureAttack') : diff('pursuit') > 0)
        && !diff('aggro') && !diff('targetEvent') && !diff('spectatorDamage') && !diff('otherTarget'), result);
    }
  } finally { await probe('clean'); }
}

module.exports = { physical, aligned };

async function laser(f) {
  const { check, wait, state, until, probe, bot, use, client } = f;
  await wait(4300);
  await probe('death ' + bot(1));
  await until(async () => (await state(1)).role === 'COMPETITOR_SPECTATING', 'laser death wait');
  const ready = await probe('line ' + [64,1,0,4].map(bot).join(' '));
  await wait(210);
  const line = await Promise.all([0,64,1,4].map(state));
  await use(0,0);
  await wait(200);
  const after = await state(4);
  check('P3 laser', ready && aligned(line) && line[3].level > after.level, { line, after, shooter: client(0) });
}
module.exports.laser = laser;
