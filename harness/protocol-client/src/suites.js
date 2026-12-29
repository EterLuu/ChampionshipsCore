const games = {
  battlebox: ['test_court', 8], lasershowdown: ['test_first', 8], buildmart: ['area'], skyblockle: ['test_second'],
  tntrun: ['trial'], tgttos: ['trial_1'], dodgebolt: ['dodgebolt', 2],
  'frostbite-showdown': ['sample_a', 8], laserbox: ['test_laser', 8], acerace: ['sample_cloud'],
  parkourwarrior: ['test_track'], parkourtag: ['sample_bay', 8], hotycodydusky: ['trial_zone'],
  'frostbite-conquest': ['sample_port'], skywars: ['test_first'], riptide: ['test_water'],
  frosthunter: [], // No published default. Only schedule with an explicit map.
  iamnotarobot: ['trial', 8], craftingfeast: ['test_kitchen', 8], bingo: ['bingo'],
  sulfursoccer: ['sulfursoccer', 2], dragoneggcarnival: ['test_first', 2],
};

function planSuite(suite, only, maps = {}) {
  if (!maps || Array.isArray(maps) || typeof maps !== 'object'
      || Object.keys(maps).some(k => !Object.hasOwn(games,k))) throw Error('Invalid map overrides');
  const match = (game, kind = 'game', teams = games[game][1], native = false) => {
    const map = Object.hasOwn(maps,game) ? maps[game] : games[game][0];
    if (typeof map !== 'string' || !/^[\p{L}\p{N}_.-]+$/u.test(map)) throw Error('Invalid map');
    return { game, map, kind, teams: kind === 'game' ? teams : game === 'battlebox' ? 4 : undefined, native };
  };
  const event = g => match(g, 'event');
  const available = Object.keys(games).filter(g => games[g][0] || Object.hasOwn(maps, g));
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
    if (teams === 16 && !Object.hasOwn(maps, 'skywars'))
      schedule.find(m => m.game === 'skywars').map = 'sample_large';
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
