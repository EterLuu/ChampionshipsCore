const test = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const { options } = require('../suite-cli');
const { planSuite, games } = require('../suites');
const { startCommand, execute, resizeRoster } = require('../suite-runner');
const { scenario, viewer, lobby, distance } = require('../suite-spectator');
const { faultFor } = require('../suite-matches');
const { aligned } = require('../suite-physics');
const { board, scores, reconcile } = require('../suite-audit');
const { driveViewer } = require('../profiles/spectator-probe');

test('CLI dry-run is offline and never prints connection secrets', () => {
  for (const suite of ['ux','all-games','spectator','faults','championship']) {
    const out = spawnSync(process.execPath, [require.resolve('../suite-cli'), '--suite='+suite, '--dry-run',
      '--lease-secret=hidden','--rcon-password=hidden'], {encoding:'utf8'});
    assert.equal(out.status, 0, out.stderr);
    assert.doesNotMatch(out.stdout+out.stderr, /hidden/);
    assert.ok(JSON.parse(out.stdout).length > 1);
  }
});

test('CLI validates the endpoint and maps without opening an RCON session', () => {
  const r = options(['--suite','spectator','--only','game-battlebox','--port=35565','--host=stage',
    '--rcon-port','35575','--rcon-host=control','--lease-server-id=suite','--sqlite-db=x']);
  assert.equal(r.settings.port, 35565);
  assert.equal(r.settings.coreRcon.host, 'control');
  assert.equal(r.settings.coreRcon.port, 35575);
  assert.equal(r.settings.leaseServerId, 'suite');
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
    assert.equal(new Set(all.filter(m => m.native === native).map(m => m.game)).size, 21);
    assert.deepEqual(all.filter(m => m.native === native && m.game === 'lasershowdown').map(m => m.teams), [8,12,10]);
  }
  const tournament = planSuite('championship');
  assert.deepEqual(tournament.filter(m => m.undo).map(m => m.game), ['lasershowdown']);
  assert.equal(tournament[2].game, tournament[1].game);
  assert.equal(tournament.at(-1).game, 'dodgebolt');
  assert.throws(() => planSuite('championship','event-dodgebolt'));
  assert.equal(Object.keys(games).length, 21);
  assert.equal(Object.hasOwn(games, 'minehunt'), false, 'MineHunt requires DAILY admission');
  assert.equal(startCommand(planSuite('spectator', 'event-battlebox')[0]), 'cc event start battlebox auto test01 test02 test03 test04');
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
  let current = view;
  const flow = scenario({m:{game:'tgttos',kind:'event'}, result:{server:{counts:{
    returnedTicks:10,'EXTERNAL_SPECTATOR.HELD_INTERMISSION':100}}},
    client:()=>({...client,map:current.map}), state:async()=>current, wait:async()=>{},chat:(_,c)=>commands.push(c),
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
