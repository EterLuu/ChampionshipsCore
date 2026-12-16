const { createHash } = require('node:crypto');
const fs = require('node:fs');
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
    external: rows.filter(row => /^autobot6[4-7]$/.test(row.username)).length };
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

function reconcile(report, exported) {
  const errors = [];
  for (const [category, size] of [['players',64],['teams',16]]) {
    const rows = exported[category] || [];
    if (new Set(rows.map(r => r.name)).size !== size) errors.push(category + ' count');
    for (const row of rows) {
      const expected = report[category][row.name];
      if (Math.abs((expected?.total || 0) - row.totalScore) > 1e-5 || !Number.isFinite(row.totalScore)) errors.push(row.name);
      for (const [game, index] of Object.entries(report.order)) {
        if (!coefficients[index]) continue;
        const cell = row.gameScores.find(c => c.gameKey === game && c.sortOrder === index);
        if (!Number.isFinite(cell?.score) || Math.abs((expected?.games[game] || 0) - cell.score) > 1e-5)
          errors.push(row.name + '/' + game);
      }
    }
  }
  return errors;
}

function board(text) {
  return Object.fromEntries([...text.matchAll(/#\s*\d+\s+(\w+).*?•\s*(-?\d+)分/g)].map(([,k,v]) => [k, Number(v)]));
}

async function checkpoint({ command, db, check, log }) {
  const data = db && audit(db);
  const live = {};
  for (const [category, type, size] of [['teams','team',16],['players','player',10]]) {
    const values = live[category] = board(await command('cc rank ' + type + 'board'));
    const shown = Object.values(values);
    const display = score => round(round(score * 10000) / 10000);
    const ranking = data && Object.values(data[category]).map(row => display(row.total))
      .concat(Array(Math.max(0, (category === 'teams' ? 16 : 64) - Object.keys(data[category]).length)).fill(0))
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
  const errors = reconcile(audit(ctx.db), JSON.parse(fs.readFileSync(file)));
  ctx.check('export cells and totals', !errors.length, errors);
}
module.exports = { audit, scores, board, reconcile, checkpoint, verifyExport };
