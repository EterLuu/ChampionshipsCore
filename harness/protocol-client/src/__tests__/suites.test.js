const test = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const { options } = require('../suite-cli');
const { planSuite, games } = require('../suites');
const { startCommand, execute, resizeRoster, matchPhase } = require('../suite-runner');
const { scenario, viewer, lobby, distance } = require('../suite-spectator');
const { faultFor } = require('../suite-matches');
const { aligned } = require('../suite-physics');
const { board, scores, reconcile } = require('../suite-audit');
const { driveViewer } = require('../profiles/spectator-probe');

test('CLI dry-run is offline and never prints connection secrets', () => {
  for (const suite of ['ux','all-games','spectator','faults','championship','four-teams','eight-teams','sixteen-teams','extreme-rosters']) {
    const out = spawnSync(process.execPath, [require.resolve('../suite-cli'), '--suite='+suite, '--dry-run'], {
      encoding: 'utf8', env: { ...process.env, CC_CORE_HMAC_SECRET: 'hidden'.repeat(8), CC_TEST_CORE_RCON_PASSWORD: 'hidden' },
    });
    assert.equal(out.status, 0, out.stderr);
    assert.doesNotMatch(out.stdout+out.stderr, /hidden/);
    assert.ok(JSON.parse(out.stdout).length > 1);
  }
});

test('missing venue names stop a live suite before any connection', async () => {
  await assert.rejects(require('../suite-cli').main(['--suite=faults', '--only=game-tntrun']), /Supply --maps for: tntrun/);
});

test('CLI validates the endpoint and maps without opening an RCON session', () => {
  const r = options(['--suite','spectator','--only','game-battlebox','--port=35565','--host=stage',
    '--rcon-port','35575','--rcon-host=control','--sqlite-db=x']);
  assert.equal(r.settings.port, 35565);
  assert.equal(r.settings.coreRcon.host, 'control');
  assert.equal(r.settings.coreRcon.port, 35575);
  assert.equal(r.settings.leaseServerId, 'cc-core');
  assert.equal(r.db, 'x');
  assert.equal(r.plan.length, 1);
  for (const bad of ['--port=0','--rcon-port=65536','--only=bad','--typo','--export-dir=x'])
    assert.throws(() => options(['--suite=ux',bad]));
  assert.throws(() => planSuite('constructor'));
  assert.throws(() => planSuite('ux',null,{tntrun:'x\nstop'}));
});

test('matrix covers all games at both rates and a complete tournament replay', () => {
  const all = planSuite('all-games');
  for (const native of [true,false]) {
    assert.equal(new Set(all.filter(m => m.native === native).map(m => m.game)).size, 22);
    assert.deepEqual(all.filter(m => m.native === native && m.game === 'lasershowdown').map(m => m.teams), [8,12,10]);
  }
  const tournament = planSuite('championship');
  assert.deepEqual(tournament.filter(m => m.undo).map(m => m.game), ['lasershowdown']);
  assert.equal(tournament[2].game, tournament[1].game);
  assert.equal(tournament.at(-1).game, 'dodgebolt');
  assert.throws(() => planSuite('championship','event-dodgebolt'));
  assert.equal(Object.keys(games).length, 22);
  assert.equal(Object.hasOwn(games, 'minehunt'), false, 'MineHunt requires DAILY admission');
  assert.equal(startCommand(planSuite('spectator', 'event-battlebox')[0]), 'cc event start battlebox auto test01 test02 test03 test04');
});

test('FrostHunter needs an explicit map in every suite that schedules multi-team games', () => {
  const maps = { frosthunter: 'test_ring' };
  for (const suite of ['all-games', 'faults', 'four-teams', 'eight-teams', 'sixteen-teams', 'extreme-rosters']) {
    assert.ok(!planSuite(suite).some(m => m.game === 'frosthunter'));
    assert.throws(() => planSuite(suite, 'game-frosthunter'), /No matching/);
    const matches = planSuite(suite, 'game-frosthunter', maps);
    assert.deepEqual(matches.map(m => m.native), suite === 'all-games' ? [true, false] : [false]);
    for (const match of matches)
      assert.equal(startCommand(match), 'cc game start frosthunter test_ring' + (match.sizes ? ' all' : ''));
  }
  assert.equal(new Set(planSuite('all-games', null, maps).map(m => m.game)).size, 23);
  for (const map of ['', null, 'x\nstop']) assert.throws(() => planSuite('faults', null, { frosthunter: map }));
});

test('all eight fault phases select three distinct seats even on a two-team roster', () => {
  for (const stage of ['SCHEDULE_COUNTDOWN','LOADING','INTRODUCTION','PREPARATION','COUNTDOWN','PROGRESS','END','HELD_INTERMISSION']) {
    const actions = Array.from({length:8}, (_,i) => faultFor(i,{stage,round:1},8)?.action).filter(Boolean);
    assert.deepEqual(actions.sort(), ['death','disconnect','void']);
    assert.equal(faultFor(0,{stage,round:2},8),undefined);
  }
});

const view = {mode:'SPECTATOR',role:'EXTERNAL_SPECTATOR', world:'run',arena:'run',xyz:[0,0,0]};
const lobbyState = {mode:'ADVENTURE',role:'LOBBY_IDLE',world:'world',kit:['AMETHYST_SHARD'],collidable:true};
const client = {role:"SPECTATOR",tab:68,projectedMode:2, hotbar:['coal','compass',null,null,null,'red_dye',null,'feather','spyglass']};

test('server mode, Tab, projection, item and lobby flag failures cannot pass', () => {
  assert.ok(viewer(view,client));
  for (const delta of [{tab:67},{projectedMode:3},{hotbar:[]}]) assert.ok(!viewer(view,{...client,...delta}));
  assert.ok(!viewer({...view, mode:'ADVENTURE'}, client));
  assert.ok(lobby(lobbyState));
  for (const delta of [{mode:'SURVIVAL'},{world:'arena'},{flight:true},{flying:true},{invulnerable:true},
    {collidable:false},{role:view.role},{kit:['SPYGLASS']}]) assert.ok(!lobby({...lobbyState,...delta}));
});

test('collinearity requires both bodies between attacker and target in the same world', () => {
  const at = z => ({...view,xyz:[0,0,z]});
  assert.ok(aligned([at(0),at(2),at(2),at(2.5)]));
  for (const wrong of [at(3),at(1),{...at(2),world:'other'},{...at(2),mode:'SURVIVAL'}])
    assert.ok(!aligned([at(0),at(2),wrong,at(2.5)]));
  assert.equal(distance(at(1),at(4)),3);
});

test('stale inventory clicks are rejected and hotbar selection precedes main hand use', () => {
  const sent = [];
  const state = {active:true,window:{windowId:8,stateId:5},
    client:{state:'play',write:(name,payload)=>sent.push({name,payload})}};
  assert.equal(driveViewer(state,{type:'click',windowId:7,slot:11}),false);
  for (const action of [{type:'click',windowId:8,slot:11},{type:'select',slot:5},{type:'use',slot:5}])
    assert.ok(driveViewer(state,action));
  assert.deepEqual(sent.map(p=>p.name),['window_click','held_item_slot','use_item']);
  assert.equal(sent[0].payload.stateId,5);
  assert.equal(sent[0].payload.slot,11);
});

test('event verifier follows three maps with one admission, flags stale destination', async () => {
  const commands = [], errors = [];
  let current = view, delayed = true;
  const flow = scenario({m:{game:'tgttos',kind:'event'}, result:{server:{counts:{
    returnedTicks:10,'EXTERNAL_SPECTATOR.HELD_INTERMISSION':100}}},
    client:()=>({...client,map:current.map,role:delayed ? 'PLAYER' : 'SPECTATOR'}),
    until:async fn=>{
      if (delayed) {
        assert.equal(await fn(),false);
        delayed=false;
      }
      return fn();
    },
    state:async()=>current, wait:async()=>{},chat:(_,c)=>commands.push(c),
    check:(key,ok)=>{if(!ok) errors.push(key);} });
  for (const round of [1,2,3]) {
    current = {...view,map:'map'+round,xyz:[4096*round,0,0],held:round===2};
    await flow.phase({round,map:current.map},'PROGRESS');
  }
  current = lobbyState;
  await flow.finish();
  assert.deepEqual(commands,['cc spectate tgttos map1 1']);
  assert.deepEqual(errors,['active destination 2']);
});

test('mock RCON match waits for all 68 returns and restores native tick rate', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(),'suite-test-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
  const commands = [];
  const clients = new Map(Array.from({length:68},(_,i)=>['seat'+i,{name:'autobot00',active:true,
    worldReady:true,game:'tntrun',serverTick:11,stage:'PROGRESS',round:1}]));
  const command = async c => {
    commands.push(c);
    if (c === 'ccprobe counts') return '{"tick":10}';
    if (c === 'ccprobe roster') {
      clients.get('seat0').hud = { player: 1, errors: [] };
      return JSON.stringify(Array(68).fill('LOBBY_IDLE'));
    }
    return 'true';
  };
  await execute({dir,clients,command,run:{},bus:new EventEmitter(),log:()=>{},
    ctl:{client:{execute:command}},plan:[{kind:'game',game:'tntrun',map:'trial',native:true}],suite:'all-games'});
  assert.ok(commands.includes('cc game start tntrun trial'));
  assert.equal(commands.at(-1),'tick rate 20');
  assert.equal(commands.filter(c=>c==='ccprobe roster').length,4);
});

test('weighted board and export audit use per-game normalization and exclude finals', () => {
  const data = scores({a:1,b:2,Dodgebolt:7},['a','b','Dodgebolt'].map(game=>({game,points:100,team:'test01',username:'autobot64'})));
  assert.equal(data.teams.test01.total,37500);
  assert.equal(data.external,3);
  assert.deepEqual(board('# 1 test01 • 37500分'),{test01:37500});
  assert.deepEqual(reconcile(data,{teams:[],players:[]}),['players count','teams count']);
});

test('mixed team sizes are observed and restored for both speed passes', async () => {
  const roster = new Set(Array.from({length:64},(_,i)=>'autobot'+String(i).padStart(2,'0')));
  const command = async text => {
    if (text === 'cc team list') return [...roster].join(' ');
    const [, , , action,team, name] = text.split(' ');
    assert.equal(+team.slice(4),Math.floor(+name.slice(7)/4)+1);
    roster[action](name);
  };
  await resizeRoster(command,async()=>{},false);
  assert.equal(roster.size,49);
  await resizeRoster(command,async()=>{},true);
  assert.equal(roster.size,64);
  await assert.rejects(resizeRoster(async()=>'',async()=>{},false), /converge/);
});

test('listed UUIDs survive entity destruction, leave on disconnect and reset on login', () => {
  const { trackViewerPackets } = require('../probes');
  const c = new EventEmitter(), state = {};
  trackViewerPackets(c,state);
  c.emit('player_info',{ data: [{uuid:'a',listed:true},{uuid:'b',listed:true}] });
  c.emit('entity_destroy',{entityIds:[1]});
  c.emit('player_info',{ data: [{uuid:'b',latency:20}] });
  assert.equal(state.tab.size,2);
  c.emit('player_remove',{players:['a']});
  assert.deepEqual([...state.tab],['b']);
  c.emit('respawn',{worldState:{gamemode:'adventure'}});
  assert.equal(state.projectedMode,2);
  trackViewerPackets(new EventEmitter(), state);
  assert.equal(state.tab.size,0);
  assert.equal(state.projectedMode,null);
});

test('observer rejects missing fixture and explicit errors, preserves false', async () => {
  const { observer } = require('../core-control');
  await assert.rejects(observer(async()=> 'Unknown command','counts'), /SuiteObserver/);
  await assert.rejects(observer(async()=> '{"error":"lease expired"}','state x'), /lease expired/);
  assert.equal(await observer(async c=>{assert.equal(c,'ccprobe strict');return 'false';},'strict'),false);
});

test('auto scaling preserves sparse physical indices and distinguishes team sizes from team counts', () => {
  const { topologyMatches } = require('../suite-matches');
  const grid = {game:'lasershowdown',teams:8};
  const topology = {playable:[1,3,4,8],active:[1,3],seats:32};
  assert.ok(topologyMatches(grid,topology));
  assert.ok(!topologyMatches(grid,{...topology,active:[0,1]}));
  assert.ok(topologyMatches({...grid,teams:12},{...topology,active:[1,3,4],seats:48}));
  const uneven = {game:'battlebox',teams:10,uneven:true};
  assert.ok(topologyMatches(uneven,{copies:[1,2,3,4,5],seats:25}));
  assert.ok(!topologyMatches(uneven,{copies:[1,1,3,4,5],seats:25}));
  assert.ok(!topologyMatches(uneven,{copies:[1,2,3,4,5],seats:40}));
});

test('a protected dimension change must end before the lobby is accepted', async () => {
  const samples = [{...lobbyState,invulnerable:true,permanent:false},lobbyState];
  const checks = [];
  const flow = scenario({m:{game:'bingo',kind:'game'}, result:{server:{counts:{returnedTicks:2}}},
    state:async()=>samples.shift(),until:async fn=>fn(),check:(label,ok)=>checks.push([label,ok])});
  await flow.finish();
  assert.deepEqual(checks,[['inventory restoration',true],['every tick',true]]);
  assert.equal(samples.length,0);
});

test('an incomplete handoff or a single wrong server mode tick fails the scenario', async () => {
  const failures = [];
  const flow = scenario({m:{game:'tntrun',kind:'event'},result:{server:{counts:{returnedTicks:1,wrongMode:1}}},
    state:async()=>lobbyState,check:(label,ok)=>{if(!ok) failures.push(label);}});
  await flow.finish();
  assert.deepEqual(failures,['three rounds without re-entry','protected intermission','every tick']);
});

test('the championship compares actual finalist names against the top two teams', async () => {
  const {scenario} = require('../suite-matches');
  const checks = [];
  const roster = Object.fromEntries(Array.from({length:8},(_,i)=>['bot'+(i+8),'COMPETITOR_ALIVE']));
  const flow = scenario({suite:'championship',m:{game:'dodgebolt'},
    run:{previous:JSON.stringify({live:{teams:{test04:450,test03:410,test02:402}}})},
    bot:n=>'bot'+n,probe:async()=>roster,check:(k,ok)=>checks.push(ok)});
  await flow.phase({},'PROGRESS');
  roster.bot8='LOBBY_IDLE';
  roster.bot0='COMPETITOR_ALIVE';
  await flow.phase({},'PROGRESS');
  assert.deepEqual(checks,[true,false]);
});

const { bot, full, seats, names, matchesRoster, withRosters } = require('../suite-roster');
const { auditDraw, formalVote } = require('../suite-audit');
const { topology } = require('../suite-topology');

test('full, odd and short matrices use the correct admission surfaces and physical capacity', () => {
  for (const [suite,n] of [['four-teams',4],['eight-teams',8],['sixteen-teams',16],['extreme-rosters',5]]) {
    const plan = planSuite(suite, null, { battlebox: 'arena', parkourtag: 'lane', laserbox: 'room' });
    const group = plan.filter(m=>m.sizes?.every(x=>x===4));
    assert.deepEqual(new Set(group.map(m=>m.game)),new Set(Object.keys(games).filter(g => g !== 'frosthunter')));
    assert.equal(group.filter(m=>m.vote).length,1);
    assert.equal(group.filter(m=>m.finale).length,3);
    const paired = group.filter(m=>m.courts);
    assert.equal(paired.length,3);
    for (const m of paired) {
      assert.equal(m.rounds,n%2?n:n-1);
      assert.equal(m.courts,Math.floor(n/2));
      assert.equal(startCommand(m),'cc event start '+m.game+' '+m.map+' all');
    }
    assert.equal(group.some(m=>m.faults),n===8);
    assert.equal(seats(group[0].sizes).length,4*n);
  }
  for (const suite of ['four-teams','eight-teams','sixteen-teams']) {
    const plan = planSuite(suite);
    assert.equal(plan.length,22);
    assert.deepEqual(plan.at(-1),{kind:'daily',game:'minehunt',players:16,remote:true,native:false});
    assert.equal(plan.find(m=>m.game==='bingo').remote,true);
    assert.deepEqual(new Set(plan.filter(m=>m.native).map(m=>m.game)),
      new Set(['acerace','dragoneggcarnival','tntrun','skyblockle','skywars']));
    assert.equal(plan.find(m=>m.game==='skywars').map,undefined);
  }
  assert.equal(planSuite('sixteen-teams','game-skywars',{skywars:'custom'})[0].map,'custom');
  const extreme = planSuite('extreme-rosters', null, { battlebox: 'arena' });
  assert.equal(startCommand(extreme[0]),'cc game start battlebox arena all');
  assert.ok(extreme[0].rejectOdd);
  const short = extreme.filter(m=>m.sizes?.includes(1));
  assert.deepEqual(short.filter(m=>m.game==='parkourtag').map(m=>[m.rounds,seats(m.sizes).length]),[[5,14],[7,20]]);
  assert.equal(short.filter(m=>m.finale).length,3);
  for (const m of short.filter(m=>m.finale)) assert.match(startCommand(m),/test04 test02$/);
  const daily = extreme.filter(m=>m.kind==='daily');
  assert.deepEqual(daily.map(m=>m.players),[2,3,5,7]);
  assert.ok(daily.every(m=>startCommand(m)==='cc play join minehunt'));
});

test('mock RCON reshapes real team membership and restores 16 by 4 even on failure', async () => {
  let teams, calls = 0;
  const command = async text => {
    if (text === 'cc team test --confirm') { teams = names(full); calls++; return; }
    const words = text.split(' ');
    if (words[2] === 'delete') delete teams[words[3]];
    else {
      assert.match(text,/^cc team member delete test\d\d autobot\d\d$/);
      assert.equal(teams[words[4]].pop(),words[5]);
    }
  };
  const probe = async q => { assert.equal(q,'teams'); return teams; };
  await assert.rejects(withRosters(command,probe,async shape => {
    for (const sizes of [Array(4).fill(4),Array(8).fill(4),Array(5).fill(4),[4,3,2,1,4],[4,3,2,1,4,3,2,1]]) {
      await shape(sizes);
      await shape(sizes);
      assert.ok(matchesRoster(teams,sizes));
    }
    throw Error('abort during roster scenario');
  },async()=>{}),/abort during/);
  assert.equal(calls,6);
  assert.deepEqual(teams,names(full));
});

function drawFrames(sizes) {
  const ring = Object.values(names(sizes));
  if (sizes.length%2) ring.push(null);
  return Array.from({length:ring.length-1},(_,r)=>{
    const players = {}, copies = [], clears = [];
    for (let i=0; i<ring.length/2; i++) {
      const sides = [ring[i],ring[ring.length-1-i]];
      const bye = sides.includes(null);
      const copy = bye ? 1 : copies.push(copies.length+1);
      for (const name of sides.flat().filter(Boolean)) players[name] =
        {copy,bye,competitor:!bye,managed:bye,held:false,points:0,mode:bye?'SPECTATOR':'ADVENTURE'};
    }
    ring.splice(1,0,ring.pop());
    return {round:r+1,players,copies,clears};
  });
}

test('mock RCON paired probes audit all rounds including spectator ownership and rejection cases',async()=>{
  for (const suite of ['four-teams','eight-teams','sixteen-teams','extreme-rosters']) {
    const m = planSuite(suite,'event-battlebox')[0];
    const frames = drawFrames(m.sizes);
    const failures = [], result = {server:{counts:{}}};
    let step = 0;
    const viewers = [64,65,66,67];
    const flow = topology({m,result,bot,viewers,until:async fn=>fn(),check:(k,ok)=>{if(!ok) failures.push(k);},chat:()=>{},
      probe:async q=>{
        if (q==='roster') return Object.fromEntries(viewers.map(i=>[bot(i),'EXTERNAL_SPECTATOR']));
        assert.equal(q,'draw battlebox'); return frames[step++];
      }});
    for (const frame of frames) await flow.phase({round:frame.round,map:m.map},'PROGRESS');
    flow.finish();
    assert.deepEqual(failures,[]);
    assert.notDeepEqual(auditDraw(m.sizes,frames.slice(1)),[]);
    if (m.teams===5) {
      for (const patch of [{points:1},{held:true},{managed:false},{copy:2},{mode:'ADVENTURE'}]) {
        const bad = structuredClone(frames);
        Object.assign(Object.values(bad[0].players).find(x=>x.bye),patch);
        assert.ok(auditDraw(m.sizes,bad).length);
      }
      frames[1].players = frames[0].players;
      assert.ok(auditDraw(m.sizes,frames).some(e=>e.includes('invalid bye')));
    }
  }
});

test('mock ballots use registered competitors only, including sparse seats',async()=>{
  for (const sizes of [Array(4).fill(4),Array(5).fill(4),Array(8).fill(4),Array(16).fill(4),[4,3,2,1,4]]) {
    const voters = [], counts = [];
    const hud = { errors:[],vote:{},dual:0 };
    const clients = new Map([['watch',{hud}]]);
    await formalVote({ sizes,clients,command:async c=>assert.equal(c,'cc admin vote start'),
      chat:(ids,c)=>{assert.match(c,/^cc vote /); voters.push(...ids); counts.push(ids.length);},
      wait:async()=>{},until:async fn=>{
        if (voters.length) {
          hud.dual++;
          hud.lastVote = {lobby:true,blind:true,winner:'TNT飞跃',counts,
            turnout:'已投票 '+voters.length+'/'+voters.length,times:[0,1,2,3,4,8,13,20,30]};
        }
        assert.ok(fn());
      },check:(label,pass)=>assert.ok(pass,label) });
    assert.deepEqual(voters,seats(sizes));
  }
});

test('mock RCON runner restores each topology after admission, rejection and partial setup failures', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(),'suite-test-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
  for (const suite of ['four-teams','eight-teams','sixteen-teams','extreme-rosters']) {
    const plan = planSuite(suite, suite === 'extreme-rosters' ? 'game-battlebox' : 'game-buildmart');
    const m = plan[0];
    const clients = new Map(Array.from({length:68},(_,i)=>[bot(i),{name:bot(i),active:true,worldReady:true}]));
    const commands = [], bus = new EventEmitter();
    let teams, started = false, observing = false;
    bus.on('drive', ({indices,action})=>{
      if (action.command?.startsWith('cc spectate ')) {
        assert.deepEqual(indices,[64,65,66,67]);
        observing = true;
      }
    });
    const command = async c => {
      commands.push(c);
      if (c === 'cc team test --confirm') teams = names(full);
      if (c.startsWith('cc team delete ')) delete teams[c.split(' ').at(-1)];
      if (c === 'ccprobe teams') return JSON.stringify(teams);
      if (c === 'ccprobe counts') return JSON.stringify({tick:10,counts:{}});
      if (c.startsWith('ccprobe free ')) return 'true';
      if (c === startCommand(m)) {
        assert.ok(matchesRoster(teams,m.sizes));
        if (m.rejectOdd) return '双队比赛需要双数队伍';
        started = true;
        Object.assign(clients.get(bot(0)), {game:m.game,map:m.map,round:1,stage:'PROGRESS',serverTick:11,
          hud:{player:1,errors:[]}, maps:{leased:1,errors:[]}});
      }
      if (c === 'ccprobe roster') {
        const active = new Set(seats(m.sizes).map(bot));
        const roles = Object.fromEntries([...clients.keys()].map(name=>[name,
          observing && active.has(name) ? 'COMPETITOR_ALIVE' :
            observing && Number(name.slice(-2))>=64 ? 'EXTERNAL_SPECTATOR' : 'LOBBY_IDLE']));
        observing = false;
        return JSON.stringify(roles);
      }
      return 'true';
    };
    await execute({dir,clients,command,run:{},bus,log:()=>{},wait:async()=>{},
      ctl:{client:{execute:command}},plan,suite});
    assert.equal(started,!m.rejectOdd);
    assert.deepEqual(teams,names(full));
    assert.ok(commands.includes('tick rate 20'));
    assert.equal(commands.at(-1),'ccprobe teams');
    const fail = async c => {
      if (c===(suite==='sixteen-teams' ? 'ccprobe reset' : 'cc team delete test15')) throw Error('transport interrupted');
      return command(c);
    };
    await assert.rejects(execute({dir,clients,command:fail,run:{},bus,log:()=>{},wait:async()=>{},
      ctl:{client:{execute:fail}},plan,suite}),/transport interrupted/);
    assert.deepEqual(teams,names(full));
  }
});

test('short rosters and lane shortages use observed seat and court counts',()=>{
  const {topologyMatches} = require('../suite-matches');
  const sizes = [4,3,2,1,4];
  for (const game of ['iamnotarobot','craftingfeast']) {
    const data = {seats:14,active:[0,1,2,3,4],playable:[0,1,2,3,4,5,6,7]};
    assert.ok(topologyMatches({game,sizes},data));
    assert.ok(!topologyMatches({game,sizes},{...data,active:[0,1,2,3]}));
  }
  for (const game of ['battlebox','laserbox','parkourtag']) {
    const m = {game,sizes,kind:'event'};
    assert.ok(topologyMatches(m,{seats:13,byeTeam:'test04',copies:[1,2]}));
    assert.ok(!topologyMatches(m,{seats:13,byeTeam:'test01',copies:[1,2]}));
  }
});

function shortFlow(m) {
  const competitors = seats(m.sizes), viewers = [64,65,66,67];
  const roles = Object.fromEntries(competitors.map(i=>[bot(i),'COMPETITOR_ALIVE']));
  const result = {server:{counts:{}}};
  const clients = new Map([...competitors,...viewers].map(i=>[bot(i),{
    name:bot(i),active:true,worldReady:true,projectedMode:2,maps:{slider:0,errors:[]},
  }]));
  return {m,competitors,viewers,roles,result,clients,bot,client:i=>clients.get(bot(i)),
    check:(label,ok)=>assert.ok(ok,label),
    chat:(ids,command)=>{
      assert.ok(command.startsWith('cc spectate ' + m.game + ' ' + m.map));
      for (const id of ids) roles[bot(id)] = 'EXTERNAL_SPECTATOR';
    },
    until:async (fn,label)=>{
      for (let i=0;i<12;i++) {
        const result = await fn();
        if (result) return result;
      }
      assert.fail(label);
    }};
}

test('an instant solo court finish cannot mask another court in the same round', () => {
  const live = {round:2,stage:'PROGRESS',frameTime:10};
  const solo = {round:2,stage:'END',frameTime:11};
  const next = {round:3,stage:'SCHEDULE_COUNTDOWN',frameTime:12};
  assert.equal(matchPhase([live,solo],4),live);
  assert.equal(matchPhase([solo],4),solo);
  assert.equal(matchPhase([live,solo,next],4),next);
  assert.equal(matchPhase([live,solo],1),solo);
  assert.equal(matchPhase([],4),undefined);
});

test('asymmetric ParkourTag reads all seven draws even when solo cages resolve on different ticks',async()=>{
  const m = planSuite('extreme-rosters','event-parkourtag').at(-1);
  const ctx = shortFlow(m);
  let frame, calls = 0;
  ctx.probe = async q => {
    if (q==='roster') return ctx.roles;
    assert.equal(q,'draw parkourtag');
    calls++;
    return {...frame,clears:calls%2 ? ['test04'] : ['test04','test08']};
  };
  const flow = topology(ctx);
  for (frame of drawFrames(m.sizes)) await flow.phase({round:frame.round,map:m.map},'PROGRESS');
  flow.finish();
  assert.equal(calls,14);
});

test('short verification lanes wait for fresh slider pixels and allow staggered finishes',async()=>{
  const m = planSuite('extreme-rosters','game-iamnotarobot').at(-1);
  const ctx = shortFlow(m);
  ctx.baseline = {slider:1};
  ctx.client(0).maps.slider = 1;
  const rooms = ['ENTRY','WAREHOUSE','SLIDER','JOINT','PARK','SPRINT','DONE'];
  let step = 0;
  ctx.probe = async q => {
    if (q==='roster') return ctx.roles;
    if (q.startsWith('topology ')) return {seats:14,active:[0,1,2,3,4],playable:[0,1,2,3,4]};
    assert.equal(q,'robot autobot00');
    if (step>2) assert.equal(ctx.client(0).maps.slider,2);
    const current = step++;
    return m.sizes.map((_,i)=>rooms[i===4 ? Math.max(0,current-1) : current]);
  };
  const until = ctx.until;
  ctx.until = async (fn,label)=>{
    if (label==='fresh slider map') {
      assert.equal(fn(),false);
      ctx.client(0).maps.slider++;
    }
    return until(fn,label);
  };
  const flow = topology(ctx);
  await flow.phase({round:1,map:m.map},'PROGRESS');
  assert.equal(step,7);
  flow.finish();
});

test('strict short finals admit one vs three and route every eliminated team to the audience',async()=>{
  for (const m of planSuite('extreme-rosters').filter(m=>m.finalists)) {
    const ctx = shortFlow(m);
    ctx.qualified = m.finalists;
    ctx.probe = async q => { assert.equal(q,'roster'); return ctx.roles; };
    const flow = topology(ctx);
    await flow.phase({round:1,map:m.map},'PROGRESS');
    assert.deepEqual(Object.keys(ctx.roles).filter(id=>ctx.roles[id]==='COMPETITOR_ALIVE'),
      [4,5,6,12].map(bot));
    assert.equal(Object.values(ctx.roles).filter(role=>role==='EXTERNAL_SPECTATOR').length,14);
    flow.finish();
  }
});

test('lobby settlement waits for the matching Worker slot to release its players',async()=>{
  const { awaitWorkerRelease } = require('../suite-runner');
  for (const game of ['bingo', 'minehunt']) {
    const probes = [];
    const probe = async command => probes.push(command) === 2;
    const until = async check => {
      assert.equal(await check(),false);
      return check();
    };
    assert.equal(await awaitWorkerRelease(game,probe,until,async()=>{}),true);
    assert.deepEqual(probes,['released '+game,'released '+game]);
  }
});

test('remote Bingo requires fresh Worker frames and four connected viewers leaving Core',async()=>{
  const m = planSuite('extreme-rosters','game-bingo').at(-1);
  const ctx = shortFlow(m);
  ctx.prior = new Map([...ctx.clients.keys()].map(name=>[name,10]));
  for (const i of ctx.competitors)
    Object.assign(ctx.client(i),{game:'bingo',server:'bingo',frameTime:11,world:'minecraft:bingo_g42'});
  let reads = 0;
  ctx.probe = async q => {
    assert.equal(q,'roster');
    reads++;
    for (const i of ctx.viewers) Object.assign(ctx.client(i),{
      world:reads===2 ? 'minecraft:overworld' : reads===3 ? 'minecraft:bingo_g41' : 'minecraft:bingo_g42',
      worldReady:reads!==4, projectedMode:reads===5 ? 3 : 2,
    });
    return reads===1 ? ctx.roles : {};
  };
  await topology(ctx).phase({round:1,map:m.map},'PROGRESS');
  assert.equal(reads,6);
  ctx.client(0).frameTime = 10;
  await assert.rejects(topology(ctx).phase({round:1,map:m.map},'PROGRESS'),/Worker telemetry/);
});

test('DAILY MineHunt waits for fresh progress and compass use before the hunters leave',async()=>{
  const m = planSuite('extreme-rosters','daily-minehunt')[1];
  const ctx = shortFlow({...m,sizes:[3]});
  const baseline = {moves:10,uses:2,tracking:7,scores:5};
  ctx.prior = new Map();
  ctx.m = m;
  for (const i of ctx.competitors) Object.assign(ctx.client(i),{
    game:'minehunt', server:'minehunt', frameTime:1, stage:i ? 'PROGRESS' : 'COUNTDOWN',
    hotbar:i ? ['compass'] : [], hunt:baseline,
  });
  const calls = [];
  ctx.until = async fn=>{
    assert.equal(await fn(),false);
    if (!calls.length) ctx.client(0).stage = 'PROGRESS';
    else for (const i of [1,2]) ctx.client(i).hunt={moves:12,uses:3,tracking:8,scores:6};
    return fn();
  };
  ctx.wait = async ms=>calls.push(ms);
  ctx.chat = (ids,cmd)=>calls.push([ids,cmd]);
  await topology(ctx).phase({round:1},'PROGRESS');
  assert.deepEqual(calls,[5500,[[1,2],'cc play leave']]);
  assert.equal(ctx.result.tracking.length,2);
});

test('suite loader preserves map-specific clues when the default menu is absent',t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'custom-'));
  const previous=process.env.CC_TEST_FEAST_MENU;
  t.after(()=>{
    fs.rmSync(dir,{recursive:true,force:true});
    if (previous==null) delete process.env.CC_TEST_FEAST_MENU;
    else process.env.CC_TEST_FEAST_MENU=previous;
  });
  const files=['Custom.yml','pool.yml'].map((file,i)=>{
    const target=path.join(dir,file);
    fs.writeFileSync(target,'  name: '+['Custom','Pool'][i]+'\n  material: STONE\n');
    return target;
  });
  process.env.CC_TEST_FEAST_MENU=files.join(', ');
  const settings=options(['--suite=four-teams','--only=game-craftingfeast'],{host:'localhost',
    port:35565,leaseTtl:7200,coreRcon:{port:35575}}).settings;
  assert.deepEqual(settings.feast.dishes,{Custom:['stone'],Pool:['stone']});
});

test('championship export compares independently rounded cells and totals at four decimals',()=>{
  const expected = { total:1848.75124, games:{ FrostbiteConquest:536.79104 } };
  const data = {order:{FrostbiteConquest:3},teams:{test01:expected},players:{autobot00:expected}};
  const row = name=>({name,totalScore:1848.7512,gameScores:[{gameKey:'FrostbiteConquest',sortOrder:3,score:536.791}]});
  const exported = {players:[row('autobot00')],teams:[row('test01')]};
  assert.deepEqual(reconcile(data,exported,[1]),[]);
  exported.players[0].gameScores[0].score=536.7911;
  assert.deepEqual(reconcile(data,exported,[1]),['autobot00/FrostbiteConquest']);
});

test('each intentional suite disconnect earns its own reconnect without spending the failure budget',()=>{
  let ends = 0;
  const state = { active:true, client:{state:'play',end:()=>ends++} };
  for (let i=0;i<23;i++)
    driveViewer(state,{type:'fault',fault:'disconnect',transition:{game:'laserbox',stage:'LOADING',round:1,serverTick:i}});
  assert.equal(ends,23);
  assert.equal(state.injectedDisconnects,23);
  assert.equal(state.faultRecoveries.length,23);
});

test('RCON fault injection waits for a matching acknowledgement from the target shard',async()=>{
  const bus = new EventEmitter(), run = {}, commands = [];
  let message;
  const finish = require('../suite-matches').injectFaults({
    run, bus, m:{game:'buildmart'}, result:{phases:[]}, check:()=>{}, client:()=>null,
    drive:(_,action)=>{ message=action; }, probe:async c=>commands.push(c), bot:i=>'bot'+i,
  });
  run.transition({name:'autobot17',transition:{game:'buildmart',stage:'PROGRESS',round:1,serverTick:72}});
  bus.emit('armed/buildmart/71/17/death/PROGRESS',true);
  await Promise.resolve();
  assert.deepEqual(commands,[]);
  bus.emit(message.id,true);
  await finish();
  assert.deepEqual(commands,['death bot17']);
});

test('hold drop remains attributable when the next schedule countdown arrives before RCON',()=>{
  const {Probes}=require('../probes');
  const fault={phase:'HELD_INTERMISSION',action:'void',game:'tntrun',round:1,at:Date.now()};
  const state={stage:'SCHEDULE_COUNTDOWN',round:2,game:'tntrun',faultRecoveries:[fault]};
  const probes=new Probes(state);
  probes.teleport(10,{x:1,y:2,z:3},{x:1,y:-70,z:3},'arena','arena',false);
  assert.equal(fault.voidAt,10);
  probes.teleport(11,{x:1,y:-70,z:3},{x:1,y:2,z:3},'arena','arena',false);
  assert.equal(fault.rescued,true);
});

test('the loading disconnect cannot be reused for a preparation fault on the same finale',()=>{
  const loading=Array.from({length:8},(_,i)=>faultFor(i,{stage:'LOADING',round:1},8));
  const dropped=loading.findIndex(f=>f?.action==='disconnect');
  assert.equal(faultFor(dropped,{stage:'PREPARATION',round:1},8),undefined);
});

test('preparation snapshots the disconnect before Paper closes the connection',async()=>{
  const bus = new EventEmitter(), commands = [], run = {};
  const seat = {active:true, client:{state:'play',end:()=>assert.fail('premature socket close')}};
  const finish = require('../suite-matches').injectFaults({
    run, bus, m:{game:'parkourwarrior'}, result:{phases:[]}, check:()=>{}, client:()=>null,
    drive:(i,action)=>bus.emit(action.id,driveViewer(seat,action)), bot:i=>'autobot0'+i,
    command:async c=>{
      assert.equal(seat.injectedDisconnects,1);
      assert.equal(seat.faultRecoveries[0].phase,'PREPARATION');
      commands.push(c);
    }
  });
  run.transition({name:'autobot09',transition:{game:'parkourwarrior',stage:'PREPARATION',round:1,serverTick:45}});
  await finish();
  assert.deepEqual(commands,['minecraft:kick autobot09 preparation disconnect']);
});
