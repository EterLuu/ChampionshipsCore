const { auditDraw, protocolTotals } = require('./suite-audit');
const { full, names, seats, teamName } = require('./suite-roster');

const grids = new Set(['lasershowdown','frostbite-showdown','hotycodydusky']);
const lanes = new Set(['iamnotarobot','craftingfeast']);

function topologyMatches(m, { playable, active, copies, seats: played, byeTeam }) {
  const sizes = m.sizes || Array.from({length:m.teams}, (_,i) => m.uneven ? [2,3,4,1][i%4] : 4);
  const n = sizes.length;
  let players = seats(sizes).length;
  if (['battlebox','laserbox','parkourtag'].includes(m.game)) {
    if (n%2) {
      if (m.kind !== 'event') return false;
      const idle = byeTeam ? names(sizes)[byeTeam]?.length : new Set(sizes).size===1 ? sizes[0] : null;
      if (!idle) return false;
      players -= idle;
    }
    return played === players && copies.length === Math.floor(n/2) && new Set(copies).size === copies.length;
  }
  const count = lanes.has(m.game) ? n : Math.max(1,Math.ceil(n * playable.length / full.length));
  return played === players && active.length === count && active.every((id,i)=>id===playable[i]);
}

async function playRobot(ctx) {
  const history = ctx.result.rooms = [];
  let sawSlider = false;
  // Only the isolated observer can inject these inputs. Stop before settlement removes the lanes.
  await ctx.until(async () => {
    const rooms = await ctx.probe('robot ' + ctx.bot(ctx.competitors[0]));
    if (rooms.length !== ctx.m.teams) throw Error('Missing verification lane');
    if (history.at(-1)?.join() !== rooms.join()) history.push(rooms);
    if (!sawSlider && rooms.includes('SLIDER')) {
      // The first probe in the hall positions the players. Allow the map publisher
      // to send this match's pixels before the next probe solves the rails.
      await ctx.until(() => protocolTotals(ctx.clients).slider > ctx.baseline.slider,
        'fresh slider map', 12000);
      sawSlider = true;
    }
    return rooms.every(room => ['SPRINT','DONE'].includes(room));
  }, 'verification room transitions', 60000);
  const order = ['ENTRY','WAREHOUSE','SLIDER','JOINT','PARK','SPRINT'];
  ctx.check('all verification lanes advance', history[0].every((_,i) => {
    const path = history.map(rooms=>rooms[i]).filter((room,index,all)=>room!==all[index-1]);
    if (path.at(-1)==='DONE') path.pop();
    return path.join() === order.join();
  }), history);
}

async function readDraw(ctx, round) {
  const { m, probe, until, bot } = ctx;
  const members = seats(m.sizes).map(bot);
  // The first PROGRESS frame can precede another court's start, particularly
  // when one of the matches immediately clears both cages.
  return until(async () => {
    const frame = await probe('draw ' + m.game);
    if (frame.round !== round || frame.copies.length !== m.courts ||
        members.some(id => !frame.players[id] || frame.players[id].held)) return false;
    const solo = m.game === 'parkourtag' ? m.sizes.flatMap((n,t) =>
      n === 1 && !frame.players[bot(t*4)].bye ? [teamName(t)] : []) : [];
    if (!solo.every(name => frame.clears.includes(name))) return false;
    return frame;
  }, 'all court assignments and solo clears for round ' + round, 8000);
}

async function teamFinishes({ m, probe, bot, check }) {
  let place = 0;
  for (const [rank,size] of [1,2,3].entries()) {
    const team = m.sizes.indexOf(size);
    for (let j=0; j<size; j++,place++) {
      const evidence = await probe('arrival ' + bot(4*team+j));
      const left = size-j-1;
      const bonus = left ? 0 : size*(24-6*rank);
      check('TGTTOS ' + size + ' players, arrival ' + (j+1),
        evidence.stable && evidence.remaining === left && evidence.delta === 64-place+80-5*place+bonus, evidence);
    }
  }
}

async function finale(ctx, map) {
  const { qualified, competitors, bot, m, chat, viewers, until, probe, check } = ctx;
  const roster = names(m.sizes);
  const leaders = qualified.flatMap(team => roster[team] || []);
  const outside = competitors.filter(i => !leaders.includes(bot(i))).concat(viewers);
  chat(outside,'cc spectate ' + m.game + ' ' + map + ' 1');
  const roles = await until(async () => {
    const roles = await probe('roster');
    return outside.every(i=>roles[bot(i)] === 'EXTERNAL_SPECTATOR') && roles;
  },'strict finalist viewers',8000);
  const active = Object.keys(roles).filter(k=>roles[k].startsWith('COMPETITOR'));
  check('only qualified teams compete',qualified.length === 2 && new Set(qualified).size === 2 &&
    active.length === leaders.length && leaders.every(name=>active.includes(name)),{qualified,active});
}

function topology(ctx) {
  const { m, probe, result, check, chat, viewers, bot, competitors, client } = ctx;
  const frames = result.draws = [];
  const observed = new Set();
  let joined = false;
  return {
    async phase(p, stage) {
      if (stage !== 'PROGRESS' || observed.has(p.round)) return;
      observed.add(p.round);
      if (m.remote) {
        const dailyHunt = m.kind === 'daily' && m.game === 'minehunt';
        const arriving = () => ctx.until(() => {
          const records = competitors.map(i=>client(i));
          return records.every(c => c?.game === m.game && [m.game,'world'].includes(c.server)
            && (!dailyHunt || c.stage === 'PROGRESS') && c.frameTime > (ctx.prior.get(c.name) || 0)) && records;
        },'Worker telemetry for entire roster',15000);
        const verifyPlayers = async () => {
          const sources = await arriving();
          check('worker players',sources.length === (m.players || seats(m.sizes || full).length),sources.map(c=>c.name));
        };
        if (dailyHunt) {
          try {
            await verifyPlayers();
            await ctx.wait(5500);
            const before = competitors.map(i=>client(i).hunt);
            result.tracking = await ctx.until(() => {
              const hunters = competitors.filter(i=>client(i)?.hotbar?.includes('compass'));
              const evidence = hunters.map(i=>{
                const start = before[competitors.indexOf(i)], current = client(i).hunt;
                return {name:bot(i),moves:current.moves-start.moves,uses:current.uses-start.uses,
                  tracking:current.tracking-start.tracking,scores:current.scores-start.scores};
              });
              return evidence.length && evidence.every(e=>e.moves>0 && e.uses>0 && e.tracking>0 && e.scores>0) && evidence;
            },'unfrozen hunters using their compass',45000);
            check('hunter movement, tracking and scoreboard',true,result.tracking);
          } finally {
            // Keep runners connected to observe settlement and the automatic proxy return.
            const hunters = competitors.filter(i=>client(i)?.hotbar?.includes('compass'));
            chat(hunters.length ? hunters : competitors,'cc play leave');
          }
        }
        if (!dailyHunt) await verifyPlayers();
        if (m.sizes && !joined) {
          // Remote copies use match tokens. Select the live preset by name and
          // verify the proxy transfer independently of the participant leases.
          chat(viewers,'cc spectate ' + m.game + ' ' + m.map);
          let lastSample;
          const transferred = await ctx.until(async () => {
            const roles = await probe('roster');
            const samples = viewers.map(i => {
              const { active, worldReady, world, projectedMode } = client(i) || {};
              return { name:bot(i), onCore:Object.hasOwn(roles,bot(i)), active, worldReady, world, projectedMode };
            });
            const key = JSON.stringify(samples);
            if (key !== lastSample) ctx.log?.({ remoteViewers:samples });
            lastSample = key;
            // Wait for terrain in the same generation as the competitors. A stale lobby
            // sample can still be active and in Adventure when Core drops a connection.
            const worlds = new Set(competitors.map(i => client(i)?.world)
              .filter(world => /^(?:minecraft:)?bingo_g[0-9]+$/.test(world)));
            return samples.every(p => !p.onCore && p.active && p.worldReady &&
              p.projectedMode === 2 && worlds.has(p.world));
          }, 'remote spectator transfers', 45000);
          check('worker external viewers',transferred,viewers.map(bot));
          joined = true;
        }
        return;
      }
      if (m.finale) {
        if (!joined) await finale(ctx,p.map);
        joined = true;
        return;
      }
      if (m.courts) {
        const frame = await readDraw(ctx,p.round);
        frames.push(frame);
        check('draw round ' + p.round,frame.round === p.round && frame.copies.length === m.courts,frame);
      }
      if (!joined && m.sizes) {
        // With two solo teams court one can already be at END. Let Core choose
        // the first live court for the four external viewers.
        chat(viewers,'cc spectate ' + m.game + ' ' + p.map + (m.courts ? '' : ' 1'));
        joined = true;
        const roster = await ctx.until(async () => {
          const roles = await probe('roster');
          return viewers.every(i=>roles[bot(i)] === 'EXTERNAL_SPECTATOR') && roles;
        },'four external spectators');
        check('designated viewers admitted',viewers.every(i=>roster[bot(i)] === 'EXTERNAL_SPECTATOR'),roster);
        if (!m.courts && !m.faults)
          check('registered players admitted',competitors.every(i=>roster[bot(i)]?.startsWith('COMPETITOR')),roster);
      }
      if (m.sizes && (grids.has(m.game) || lanes.has(m.game))) {
        const grid = await probe('topology ' + bot(competitors[0]));
        check('active physical arenas and seats',topologyMatches(m,grid),grid);
      }
      if (m.game === 'iamnotarobot') await playRobot(ctx);
      if (m.game === 'tgttos' && m.short) await teamFinishes(ctx);
    },
    finish() {
      if (m.courts) {
        const errors = auditDraw(m.sizes,frames);
        check('complete repeat-free schedule and bye rotation',!errors.length,errors);
        check('no viewer points or wrong modes',!result.server.counts.viewerPoints && !result.server.counts.wrongMode,result.server);
      }
      if (m.sizes) check('clean lobby return', !result.server.counts.dirtyLobby,result.server);
    },
  };
}
module.exports = { topology, topologyMatches };
