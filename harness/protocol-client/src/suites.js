const games = {
  battlebox: ['test_court', 8], lasershowdown: ['test_first', 8], buildmart: ['area'], skyblockle: ['test_second'],
  tntrun: ['trial'], tgttos: ['trial_1'], dodgebolt: ['dodgebolt', 2],
  'frostbite-showdown': ['sample_a', 8], laserbox: ['test_laser', 8], acerace: ['sample_cloud'],
  parkourwarrior: ['test_track'], parkourtag: ['sample_bay', 8], hotycodydusky: ['trial_zone'],
  'frostbite-conquest': ['frost_junction'], skywars: ['test_first'], riptide: ['test_water'],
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
  const all = Object.keys(games).map(g => match(g));
  const plans = {
    spectator: [...['battlebox', 'lasershowdown', 'buildmart', 'skyblockle', 'laserbox','bingo'].map(g => match(g)),
      ...['tntrun', 'tgttos', 'battlebox'].map(event), match('dodgebolt')],
    ux: [event('tntrun'), event('tgttos')],
    'all-games': [...all, match('lasershowdown', 'game', 12), ...['lasershowdown','battlebox'].map(game => ({ ...match(game, 'game', 10), uneven: true }))]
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
