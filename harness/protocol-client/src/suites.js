// Only the game roster belongs here. Local venue names come from --maps.
const games = {
  battlebox: 8, lasershowdown: 8, buildmart: null, skyblockle: null,
  tntrun: null, tgttos: null, dodgebolt: 2, 'frostbite-showdown': 8,
  laserbox: 8, acerace: null, parkourwarrior: null, parkourtag: 8,
  hotycodydusky: null, 'frostbite-conquest': null, skywars: null, riptide: null,
  frosthunter: null, iamnotarobot: 8, craftingfeast: 8, bingo: null,
  sulfursoccer: 2, dragoneggcarnival: 2,
};

function planSuite(suite, only, maps = {}) {
  if (!maps || Array.isArray(maps) || typeof maps !== 'object'
      || Object.keys(maps).some(k => !Object.hasOwn(games,k))) throw Error('Invalid map overrides');
  const match = (game, kind = 'game', teams = games[game] ?? undefined, native = false) => {
    const map = Object.hasOwn(maps,game) ? maps[game] : game === 'bingo' ? 'bingo' : undefined;
    if (Object.hasOwn(maps, game) && (typeof map !== 'string' || !/^[\p{L}\p{N}_.-]+$/u.test(map))) throw Error('Invalid map');
    return { game, map, kind, teams: kind === 'game' ? teams : game === 'battlebox' ? 4 : undefined, native };
  };
  const event = g => match(g, 'event');
  const available = Object.keys(games).filter(g => g !== 'frosthunter' || Object.hasOwn(maps, g));
  const all = available.map(g => match(g));
  const paired = ['battlebox','parkourtag','laserbox'];
  const finals = ['dodgebolt','sulfursoccer','dragoneggcarnival'];
  const multi = available.filter(g => !paired.includes(g) && !finals.includes(g));
  const daily = players => ({ kind:'daily', game:'minehunt', players, remote:true, native:false });
  function matrix(sizes, short = false) {
    const n = sizes.length;
    const entry = (game,kind,extra) => ({ ...match(game,kind), sizes, teams:n, ...extra });
    const schedule = (short ? ['parkourtag'] : paired).map(g =>
      entry(g,'event',{ rounds:n%2 ? n : n-1, courts:Math.floor(n/2) }));
    if (n === 8 && short) return schedule;
    if (!short) schedule[0].vote = true;
    if (n === 5 && !short) schedule.unshift(entry('battlebox','game',{ rejectOdd:true }));
    const gamesToRun = short ? ['iamnotarobot','craftingfeast','hotycodydusky','tgttos','buildmart','bingo'] : multi;
    for (const game of gamesToRun) {
      // Six ranked results determine the top two. Additional games are standalone.
      const ranked = !short && ['acerace','frostbite-conquest','tntrun'].includes(game);
      schedule.push(entry(game, ranked ? 'event' : 'game', {
        faults: !short && n === 8 && game === 'lasershowdown',
        remote: game === 'bingo', short,
      }));
    }
    for (const g of finals) schedule.push(entry(g,'event',{ finale:true, finalists:short ? ['test04','test02'] : undefined }));
    return schedule;
  }
  function fullMatrix(teams) {
    const schedule = matrix(Array(teams).fill(4));
    // Keep launches, gliding and long falls on the native movement clock.
    const nativeMovement = ['acerace', 'dragoneggcarnival', 'tntrun', 'skyblockle', 'skywars'];
    for (const m of schedule) if (nativeMovement.includes(m.game)) m.native = true;
    return [...schedule, daily(16)];
  }
  const plans = {
    'four-teams': fullMatrix(4),
    'eight-teams': fullMatrix(8),
    'sixteen-teams': fullMatrix(16),
    'extreme-rosters': [...matrix(Array(5).fill(4)), ...matrix([4,3,2,1,4],true),
      ...matrix([4,3,2,1,4,3,2,1],true), ...[2,3,5,7].map(daily)],
    spectator: [...['battlebox', 'lasershowdown', 'buildmart', 'skyblockle', 'laserbox','bingo'].map(g => match(g)),
      ...['tntrun', 'tgttos', 'battlebox'].map(event), match('dodgebolt')],
    ux: [event('tntrun'), event('tgttos')],
    'all-games': [...all.map(m => m.game === 'bingo' ? { ...m, remote:true } : m), daily(5), match('lasershowdown', 'game', 12), ...['lasershowdown','battlebox'].map(game => ({ ...match(game, 'game', 10), uneven: true }))]
      .flatMap(m => [{ ...m, native: true }, m]),
    faults: [...all, event('tntrun'), event('tgttos')],
    championship: ['acerace', 'lasershowdown', 'frostbite-conquest', 'skywars', 'tntrun', 'tgttos', 'dodgebolt'].map(event),
  };
  plans.championship.splice(1, 0, { ...event('lasershowdown'), undo: true });
  if (suite === 'championship' && only) throw Error('Championship must run in full');
  if (!Object.hasOwn(plans, suite)) throw Error('Unknown suite');
  plans.championship[0].vote = true;
  const selected = plans[suite].filter(m => !only || only.split(',').includes(m.kind + '-' + m.game));
  if (!selected.length || (only && only.split(',').some(id => !selected.some(m => m.kind + '-' + m.game === id)))) throw Error('No matching scenarios');
  return selected;
}
module.exports = { games, planSuite };
