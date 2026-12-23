const { full, seats, viewers: externalSeats, bot, names } = require('./suite-roster');
const { createHash } = require('node:crypto');
const fs = require('node:fs');
const { expectedChannel } = require('./virtual-map-probe');
const path = require('node:path');

const coefficients = [0,1,1.5,2,2.5,3,3];
const round = n => Math.sign(n) * Math.round(Math.abs(n) + Number.EPSILON);
function scores(order, rows) {
  const totals = {}, teams = {}, players = {}, weights = {};
  for (const { game, points } of rows) totals[game] = (totals[game] || 0) + points;
  for (const game of Object.keys(order))
    weights[game] = totals[game] ? round(150000000 / totals[game]) / 10000 || 1 : 1;
  for (const { game, team, username, points } of rows) {
    if (['Dodgebolt','SulfurSoccer','DragonEggCarnival'].includes(game)) continue;
    const weighted = (coefficients[order[game]] || 0) * (weights[game] || 1) * points;
    for (const [group, key] of [[teams,team],[players,username]]) {
      const row = group[key] ??= { total: 0, games: {} };
      row.total += weighted;
      row.games[game] = (row.games[game] || 0) + weighted;
    }
  }
  return { order, weights, teams, players, valid: rows.length,
    digest: createHash('sha256').update(JSON.stringify(rows)).digest('hex'),
    external: rows.filter(row => externalSeats.some(i => bot(i) === row.username)).length };
}

function audit(file) {
  const { DatabaseSync } = require('node:sqlite');
  const db = new DatabaseSync(file, { readOnly: true });
  try {
    db.exec('BEGIN');
    const order = Object.fromEntries(db.prepare('SELECT * FROM game_status ORDER BY "order"').all()
      .map(row => [row.game,row.order]));
    return scores(order, db.prepare('SELECT * FROM player_points WHERE valid = 1 ORDER BY id').all());
  } finally { db.close(); }
}

function reconcile(report, exported, sizes = full) {
  const errors = [];
  // ChampionshipArchiveBuilder rounds cells and totals independently, after summing.
  const exportedScore = value => round((value || 0)*10000)/10000;
  for (const [category, size] of [['players',seats(sizes).length],['teams',sizes.length]]) {
    const rows = exported[category] || [];
    if (new Set(rows.map(r => r.name)).size !== size) errors.push(category + ' count');
    for (const row of rows) {
      const expected = report[category][row.name];
      if (exportedScore(expected?.total) !== row.totalScore || !Number.isFinite(row.totalScore)) errors.push(row.name);
      for (const [game, index] of Object.entries(report.order)) {
        if (!coefficients[index]) continue;
        const cell = row.gameScores.find(c => c.gameKey === game && c.sortOrder === index);
        if (!Number.isFinite(cell?.score) || exportedScore(expected?.games[game]) !== cell.score)
          errors.push(row.name + '/' + game);
      }
    }
  }
  return errors;
}

function board(text) {
  return Object.fromEntries([...text.matchAll(/#\s*\d+\s+(\w+).*?•\s*(-?\d+)分/g)].map(([,k,v]) => [k, Number(v)]));
}

async function checkpoint({ command, db, check, log, m }) {
  const data = db && audit(db);
  const live = {}, sizes = m?.sizes ?? full;
  for (const [category, type, size] of [['teams','team',sizes.length],['players','player',Math.min(10,seats(sizes).length)]]) {
    const values = live[category] = board(await command('cc rank ' + type + 'board'));
    const shown = Object.values(values);
    const display = score => round(round(score * 10000) / 10000);
    const ranking = data && Object.values(data[category]).map(row => display(row.total))
      .concat(Array(Math.max(0, (category === 'teams' ? sizes.length : seats(sizes).length) - Object.keys(data[category]).length)).fill(0))
      .sort((a,b) => b-a);
    check(category + ' leaderboard', shown.length === size && shown.every((score,i) => i === 0 || shown[i-1] >= score)
      && (!data || Object.entries(values).every(([k,v],i) =>
        v === ranking[i] && v === display(data[category][k]?.total || 0))), values);
  }
  log({ data, live });
  return JSON.stringify({ live, data });
}

async function verifyExport(ctx) {
  const after = Date.now() - 1000;
  await ctx.command('cc event export');
  if (!ctx.exports) return;
  const file = await ctx.until(() => fs.readdirSync(ctx.exports).filter(f => f.endsWith('.json'))
    .map(f => path.join(ctx.exports, f)).find(f => fs.statSync(f).mtimeMs >= after), 'fresh export', 15000);
  const errors = reconcile(audit(ctx.db), JSON.parse(fs.readFileSync(file)), ctx.m?.sizes);
  ctx.check('export cells and totals', !errors.length, errors);
}

function protocolTotals(clients) {
  const totals = { player: 0, spectator: 0, dual: 0, slider: 0, leased: 0, frames: 0, errors: 0 };
  for (const { hud, maps } of clients.values()) {
    for (const key of ['player', 'spectator', 'dual']) totals[key] += hud?.[key] || 0;
    for (const key of ['slider', 'leased', 'frames']) totals[key] += maps?.[key] || 0;
    totals.errors += (hud?.errors.length || 0) + (maps?.errors.length || 0);
  }
  return totals;
}

function checkProtocol(clients, baseline, game, suite, check) {
  const delta = protocolTotals(clients);
  for (const key of Object.keys(delta)) delta[key] -= baseline[key];
  check('clean HUD and virtual map packets', delta.errors === 0, delta);
  check('active player sidebar', delta.player > 0, delta);
  if (suite === 'spectator') check('active spectator sidebar', delta.spectator > 0, delta);
  const channel = expectedChannel(game);
  if (channel) check(channel + ' 128x128 map', delta[channel] > 0, delta);
  return delta;
}

// Median arrival offsets tolerate packet batching on individual connections.
// Compare early and late rolls separately from the short final lock.
function decelerates(samples) {
  if (!samples.length || samples.some(times => times.length !== 9)) return false;
  const median = i => samples.map(t => t[i] - t[0]).sort((a,b) => a-b)[Math.floor(samples.length / 2)];
  const early = median(3), late = median(7) - median(4);
  return early > 0 && late > early * 1.4 && median(8) > median(7);
}

// Run the ballot at native speed after reset while all four choices are eligible.
function ballotCounts(n) {
  const other = [20,10,4].map(weight => Math.max(1,Math.round(weight*n/64)));
  return [n-other.reduce((a,b)=>a+b,0), ...other];
}

async function formalVote({ clients, command, until, chat, check, wait, sizes = full }) {
  const voters = seats(sizes), counts = ballotCounts(voters.length);
  const viewers = () => [...clients.values()];
  const before = protocolTotals(clients);
  await command('cc admin vote start');
  await until(() => viewers().every(p => p.hud?.vote), 'boards.voting', 10000);
  let seat = 0;
  for (const [index,game] of ['tntrun','battlebox','buildmart','parkourtag'].entries()) {
    chat(voters.slice(seat,seat+counts[index]), 'cc vote ' + game);
    seat += counts[index];
    await wait(1000);
  }
  await until(() => viewers().every(p => p.hud.lastVote?.lobby), 'formal vote reveal', 120000);
  const failures = viewers().filter(({ hud }) => {
    const v = hud.lastVote;
    return hud.errors.length || !v.blind || v.turnout !== '已投票 ' + voters.length + '/' + voters.length
      || v.counts.join() !== counts.join() || v.winner !== 'TNT飞跃';
  });
  check('formal vote turnout, blind counts and decelerating winner', !failures.length, failures.map(p => p.name));
  check('decelerating Title arrival times', decelerates(viewers().map(p => p.hud.lastVote.times)));
  check('dual-slot ActionBar toast', protocolTotals(clients).dual > before.dual);
}

// Compact observer frames contain one entry per registered player. Derive the
// actual draw from ownership, independently of the expected round-robin plan.
function auditDraw(sizes, frames) {
  const roster = names(sizes), n = sizes.length, total = n%2 ? n : n-1;
  const met = new Set(), byes = new Set(), errors = [];
  if (frames.length !== total) errors.push('round count');
  for (const [i,{ round, players, copies }] of frames.entries()) {
    const courts = new Map();
    let idle = 0;
    if (round !== i+1 || copies.length !== Math.floor(n/2) || new Set(copies).size !== copies.length)
      errors.push('courts round ' + round);
    for (const [team,members] of Object.entries(roster)) {
      const rows = members.map(id => players[id]);
      const first = rows[0];
      if (!first || rows.some(x => !x || x.copy !== first.copy || x.bye !== first.bye || x.held)) {
        errors.push('split or missing team ' + team);
        continue;
      }
      if (first.bye) {
        idle++;
        if (byes.has(team) || rows.some(x => !x.managed || x.mode !== 'SPECTATOR' ||
          x.points !== 0 || x.copy !== Math.min(...copies))) errors.push('invalid bye ' + team);
        byes.add(team);
      } else {
        if (rows.some(x => !x.competitor) || !copies.includes(first.copy)) errors.push('admission ' + team);
        const pair = courts.get(first.copy) || [];
        pair.push(team);
        courts.set(first.copy,pair);
      }
    }
    if (idle !== n%2 || courts.size !== Math.floor(n/2)) errors.push('occupancy round ' + round);
    for (const pair of courts.values()) {
      const key = pair.sort().join('/');
      if (pair.length !== 2 || met.has(key)) errors.push('pair ' + key);
      met.add(key);
    }
  }
  if (met.size !== n*(n-1)/2 || byes.size !== (n%2)*n) errors.push('incomplete draw');
  return errors;
}

module.exports = { auditDraw, ballotCounts, decelerates, protocolTotals, checkProtocol, formalVote, audit, scores, board, reconcile, checkpoint, verifyExport };
