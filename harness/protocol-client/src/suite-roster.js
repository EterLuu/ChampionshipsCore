const { username } = require('./roster');
const { setTimeout: sleep } = require('node:timers/promises');
const full = Array(16).fill(4);
const seats = sizes => sizes.flatMap((n,t) => Array.from({length:n}, (_,i) => 4*t+i));
const viewers = Array.from({length:4}, (_,i) => seats(full).length + i);
const teamName = i => username('test', i+1);
const bot = i => username('autobot', i);
const names = sizes => Object.fromEntries(sizes.map((n,t) =>
  [teamName(t), Array.from({length:n}, (_,i) => bot(4*t+i))]));

function matchesRoster(actual, sizes) {
  return actual && Object.keys(actual).length === sizes.length &&
    Object.entries(names(sizes)).every(([team, players]) =>
      Array.isArray(actual[team]) && actual[team].toSorted().join() === players.join());
}

async function shapeRoster(command, probe, sizes, wait = sleep) {
  if (!sizes.length || sizes.length > full.length || sizes.some(n => !Number.isInteger(n) || n < 1 || n > 4))
    throw Error('Invalid team sizes');
  async function converge(expected) {
    for (let i = 0; i < 60; i++) {
      if (matchesRoster(await probe('teams'), expected)) return;
      await wait(150);
    }
    throw Error('Team roster did not converge to ' + expected.join(','));
  }
  // The import needs every resident online and clears the isolated event scores.
  await command('cc team test --confirm');
  await wait(1000);
  await converge(full);
  const current = full.slice();
  while (current.length > sizes.length) {
    current.pop();
    await command('cc team delete ' + teamName(current.length));
    await converge(current);
  }
  for (const [t,n] of sizes.entries()) while (current[t] > n) {
    await command('cc team member delete ' + teamName(t) + ' ' + bot(4*t + --current[t]));
    await converge(current);
  }
}

// Restore with a fresh wait even after SIGINT or a partially applied edit.
async function withRosters(command, probe, run, wait = sleep) {
  let current;
  try {
    await run(async sizes => {
      if (current === sizes.join()) return;
      current = sizes.join();
      await shapeRoster(command, probe, sizes, wait);
    });
  } finally {
    if (current) {
      let error;
      for (let attempt = 0; attempt < 3; attempt++) {
        try { await shapeRoster(command, probe, full, wait); error = null; break; }
        catch (e) { error = e; }
      }
      if (error) throw error;
    }
  }
}
module.exports = { bot, full, viewers, seats, teamName, names, matchesRoster, shapeRoster, withRosters };
