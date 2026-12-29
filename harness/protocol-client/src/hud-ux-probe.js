const { textOf } = require('./phase');

// Joining without spaces also catches tokens split over adjacent NBT components.
const content = value => textOf(value).join('');
const visible = value => content(value).trim();
const rolling = '正在揭晓本轮游戏';
// VoteManager.STEPS = 0,4,8,13,19,26,35,46 then lock at 50.
// Title stay is the next delay + 1. This works at accelerated tick rates too.
const stays = [5, 5, 6, 7, 8, 10, 12, 5];

function sidebarErrors(title, rows, { stage, role }) {
  const errors = [];
  if (rows.length > 15) errors.push(`sidebar has ${rows.length} lines`);
  for (const line of [title, ...rows]) {
    if (/\{[^{}]+\}/.test(line)) errors.push('raw placeholder: ' + line);
    if (/<\/?(?:accent|highlight|muted|primary|success|danger)>/i.test(line)) errors.push("raw style: " + line);
    if (/§|&(?:[0-9a-fk-orx]|#[0-9a-f]{6})/i.test(line)) errors.push('legacy color: ' + line);
  }
  if (stage === 'PROGRESS' && role === 'SPECTATOR') {
    for (const line of rows)
      if (/(?:^|[：:\s])(?:无|—)$/.test(line.trim())) errors.push('dead spectator row: ' + line);
  }
  return errors;
}

function trackHud(client, state, diagnostics = true) {
  const hud = diagnostics && (state.hud ??= { boards: 0, player: 0, spectator: 0, maxLines: 0,
    actions: 0, dual: 0, ballots: 0, reveals: 0, errors: [] });
  const scores = new Map(), titles = new Map(), teams = new Map(), members = new Map();
  let current, timer, previous, stay, snapshot;
  function fail(message) {
    if (hud.errors.length < 10) hud.errors.push(message.slice(0, 200));
  }

  function voting(rows) {
    const vote = hud.vote ??= { open: 0, blind: 0, candidates: [], steps: [], times: [] };
    const entries = rows.map(line => line.match(/^\d+\s+(.+?)\s*·\s*(\?|\d+)\s*票$/)).filter(Boolean);
    if (rows.some(line => /封盘|正在揭晓/.test(line)) || vote.blind) {
      if (rows.some(line => line.includes('封盘'))) vote.blind++;
      if (entries.length < vote.candidates.length || entries.some(m => m[2] !== '?')
          || rows.some(line => /\d+\s*票/.test(line))) fail('unmasked or missing blind vote count');
    } else if (entries.length) {
      if (entries.some(m => m[2] === '?')) fail('premature vote mask');
      vote.open++;
      vote.candidates = entries.map(m => m[1]);
      vote.counts = entries.map(m => Number(m[2]));
      vote.turnout = rows.find(line => line.startsWith('已投票'));
    }
  }

  function board(title, rows) {
    // A remote Worker can render the board before the first telemetry packet.
    // Infer only the displayed layout, without changing gameplay state.
    const stage = state.stage ?? (rows.includes('场地状态：进行中') ? 'PROGRESS' : null);
    const role = state.role ?? (rows.some(line => /全场总览|• 观战/.test(line)) ? 'SPECTATOR'
      : rows.some(line => line.startsWith('本局得分')) ? 'PLAYER' : null);
    const signature = JSON.stringify([current, title, rows, stage, role]);
    if (signature === previous) return;
    previous = signature;
    hud.boards++;
    hud.maxLines = Math.max(hud.maxLines, rows.length);
    sidebarErrors(title, rows, { stage, role }).forEach(issue =>
      fail([state.game, stage, role, issue].filter(Boolean).join(' ')));
    if (stage === 'PROGRESS' && rows.some(line => line.includes('当前游戏') || line.includes('最终对决') || (state.game === 'minehunt' && line.includes('猎人')))) {
      if (role === 'PLAYER') hud.player++;
      if (role === 'SPECTATOR') hud.spectator++;
    }
    if (hud.lastVote && rows.some(line => line.includes('赛程轮次'))) hud.lastVote.lobby = true;
    if (rows.includes('本轮票选')) {
      hud.ballots++;
      voting(rows);
    }
  }

  function title(text) {
    const vote = hud.vote;
    if (text === rolling) {
      if (!vote?.blind || !vote.open) return fail('reveal missing open or blind vote board');
      if (vote.steps.length >= stays.length || stay !== stays[vote.steps.length])
        fail('incorrect vote reveal pacing');
      if (vote.steps.length <= stays.length) {
        vote.steps.push(stay);
        vote.times.push(performance.now());
      }
    } else if (vote?.steps.length) {
      if (vote.steps.length !== stays.length || !vote.candidates.includes(text) || stay !== 60)
        fail('invalid vote winner or reveal length');
      else hud.reveals++;
      vote.times.push(performance.now());
      hud.lastVote = { ...vote, winner: text };
      delete hud.vote;
    }
  }

  function render([key, score]) {
    const team = teams.get(members.get(key));
    // FastBoard uses invisible legacy-only keys for uniqueness, including blank rows.
    const name = /^(?:§.)+$/.test(key) ? '' : key;
    const components = score.display_name ?? (team ? [team.prefix, name, team.suffix] : name);
    return { text: visible(components), components };
  }
  // Decisions need the latest visible rows even between diagnostic samples.
  function sidebar() {
    return snapshot ??= [...(scores.get(current) || [])].sort((a, b) => b[1].value - a[1].value).map(render);
  }
  function flush() {
    clearTimeout(timer);
    timer = null;
    if (!current || !scores.has(current)) return;
    const rows = sidebar().map(row => row.text);
    board(titles.get(current) || '', rows);
  }
  // Sample a complete refresh, not the intermediate remove/add sequence.
  function changed() {
    snapshot = null;
    if (diagnostics) timer ??= setTimeout(flush, 35);
  }
  client.on('login', () => {
    current = snapshot = null;
    scores.clear();
    titles.clear();
    teams.clear();
    members.clear();
  });
  client.on('scoreboard_display_objective', p => {
    if (p.position === 1) { current = p.name; changed(); }
  });
  client.on('scoreboard_objective', p => {
    if (p.action === 1) {
      scores.delete(p.name);
      titles.delete(p.name);
      if (current === p.name) current = null;
    } else titles.set(p.name, visible(p.displayText));
    changed();
  });
  client.on('scoreboard_score', p => {
    if (!scores.has(p.scoreName)) scores.set(p.scoreName, new Map());
    scores.get(p.scoreName).set(p.itemName, p);
    changed();
  });
  client.on('reset_score', p => {
    for (const [name, entries] of scores)
      if (!p.objective_name || name === p.objective_name) entries.delete(p.entity_name);
    changed();
  });
  client.on('teams', p => {
    if (p.mode === 'remove') {
      teams.delete(p.team);
      for (const [key, team] of members) if (team === p.team) members.delete(key);
    } else if (p.prefix != null) teams.set(p.team, { prefix: p.prefix, suffix: p.suffix });
    for (const key of p.players || []) {
      if (p.mode === 'leave') members.delete(key);
      else members.set(key, p.team);
    }
    changed();
  });
  if (!diagnostics) return { sidebar, flush() {} };
  client.on('action_bar', p => {
    hud.actions++;
    const slots = visible(p.text ?? p.content).split('│').map(s => s.trim());
    if (slots.length === 1) return;
    if (slots.length !== 2 || !slots.every(Boolean)) return fail('invalid ActionBar composition');
    hud.dual++;
    hud.lastDual = slots;
  });
  client.on('set_title_time', p => { stay = p.stay; });
  client.on('set_title_text', p => {
    title(visible(p.text));
    stay = undefined;
  });
  client.once('end', flush);
  return { flush, board, sidebar };
}

module.exports = { trackHud, sidebarErrors };
