const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { trackHud, sidebarErrors } = require('../hud-ux-probe');
const { validateReport } = require('../validation');
const { protocolTotals, checkProtocol, decelerates, formalVote } = require('../suite-audit');
const { planSuite } = require('../suites');

function fixture() {
  const client = new EventEmitter(), state = { name: 'bot', stage: 'PROGRESS', role: 'PLAYER' };
  const probe = trackHud(client, state);
  const score = (key, text, objective = 'side') => client.emit('scoreboard_score',
    { scoreName: objective, itemName: key, display_name: text, value: Number(key) || 0 });
  const show = name => client.emit('scoreboard_display_objective', { position: 1, name });
  const title = (text, stay) => {
    client.emit('set_title_time', { stay });
    client.emit('set_title_text', { text });
  };
  return { ...probe, client, state, hud: state.hud, score, show, title };
}

test('only displayed objective counts, with resets, role changes and objective removal', () => {
  const { score, show, flush, client, state, hud } = fixture();
  score('bad', '{hidden}', 'points');
  for (let i = 1; i <= 15; i++) score(String(i), i === 1 ? '当前游戏：测试' : '行');
  show('side');
  flush();
  assert.equal(hud.maxLines, 15);
  assert.equal(hud.player, 1);
  state.role = 'SPECTATOR';
  score('16', '旁观');
  client.emit('reset_score', { objective_name: 'side', entity_name: '2' });
  flush();
  assert.equal(hud.spectator, 1);
  assert.deepEqual(hud.errors, []);
  score('17', '多余');
  flush();
  assert.match(hud.errors[0], /16 lines/);
  client.emit('scoreboard_objective', { name: 'side', action: 1 });
  show('side');
  score('§1', '');
  client.emit('end');
  assert.equal(hud.errors.length, 1);
  assert.equal(validateReport({ players: [state] }).passed, false);
});

test('team-rendered fallback and NBT display components catch split tokens, colors and dead rows', () => {
  const { client, score, show, state, hud, flush } = fixture();
  state.role = 'SPECTATOR';
  client.emit('scoreboard_objective', { name: 'side', action: 0, displayText: '&c标题' });
  client.emit('teams', { mode: 'add', team: 'row', prefix: '项目 ', suffix: '无', players: ['§a'] });
  score('§a', null);
  score('§b', { type: 'compound', value: { text: '{game.', extra: { type: 'list', value: ['time}'] } } });
  score('§c', '§3文字');
  show('side');
  flush();
  assert.equal(hud.errors.length, 4);
  assert.match(hud.errors.join(), /raw placeholder.*game.time/);
  assert.match(hud.errors.join(), /dead spectator row/);
  assert.equal(hud.errors.filter(s => /legacy/.test(s)).length, 2);
  client.emit('teams', { mode: 'leave', team: 'row', players: ['§a'] });
  client.emit('reset_score', { entity_name: '§b' });
  client.emit('reset_score', { entity_name: '§c' });
  client.emit('scoreboard_objective', { name: 'side', action: 2, displayText: '比赛' });
  flush();
  assert.equal(hud.errors.length, 4);
});

test('both modes reject tokens and legacy codes, only active spectators reject empty metrics', () => {
  for (const role of ['PLAYER', 'SPECTATOR']) {
    const live = { stage: 'PROGRESS', role };
    assert.equal(sidebarErrors('{title}', ['{score}', '&a行', '§x', '&#123456'], live).length, 5);
    assert.equal(sidebarErrors("", ["<accent>选择阵营偏好"], live).length, 1);
    assert.equal(sidebarErrors('', ['无', '击杀：—', '无敌'], live).length, role === 'PLAYER' ? 0 : 2);
    assert.deepEqual(sidebarErrors('', ['—'], { stage: 'END', role }), []);
    assert.equal(sidebarErrors('', Array(16).fill(''), live).length, 1);
  }
});

test('ActionBar needs exactly two nonempty slots to count as composed', () => {
  const { client, hud } = fixture();
  for (const text of ['通知', { text: '左', extra: [' │ ', '右'] }, '空 │ ', '一│二│三'])
    client.emit('action_bar', { text });
  assert.deepEqual(hud.lastDual, ['左', '右']);
  assert.deepEqual([hud.actions, hud.dual, hud.errors.length], [4, 1, 2]);
});

const open = ['本轮票选', '已投票 64/64', '1 TNT飞跃 · 30 票', '2 斗战方框 · 20 票',
  '3 匹配赛建 · 10 票', '4 跑酷追击 · 4 票'];
const masked = ['封盘', ...open.map(line => line.replace(/\d+ 票/, '? 票'))];
const delays = [5,5,6,7,8,10,12,5];
function reveal(f, steps = delays, winner = 'TNT飞跃') {
  for (const stay of steps) f.title('正在揭晓本轮游戏', stay);
  f.title(winner, 60);
}

test('voting board masks every ranked row, including during reveal', () => {
  const f = fixture();
  f.board('', open);
  f.board('', masked);
  f.board('', ['正在揭晓本轮游戏', ...masked.slice(1)]);
  reveal(f);
  f.board('', ['赛程轮次：0/7']);
  assert.equal(f.hud.lastVote.blind, 1);
  assert.equal(f.hud.lastVote.lobby, true);
  assert.equal(f.hud.reveals, 1);
  assert.deepEqual(f.hud.lastVote.steps, delays);
  assert.equal(validateReport({ players: [f.state] }).passed, true);
});

test('missing blind window, leaked or lost counts, short roll, incorrect pacing and wrong title fail', () => {
  for (const [blind, steps, winner] of [[null], [masked.slice(0, -1)],
    [['正在揭晓本轮游戏', ...masked.slice(1)]],
    [[...masked.slice(0,-1), open.at(-1)]], [masked, delays.slice(1)],
    [masked, Array(8).fill(5)], [masked, delays, '其他游戏']]) {
    const f = fixture();
    f.board('', open);
    if (blind) f.board('', blind);
    reveal(f, steps, winner);
    assert.equal(validateReport({ players: [f.state] }).passed, false);
  }
  const f = fixture();
  f.board('', open);
  f.board('', masked);
  assert.equal(validateReport({ players: [f.state] }).passed, false);
});

test('championship ballot drives 64 seats, checks all viewers and actual title timing', async () => {
  assert.equal(planSuite('championship').filter(m => m.vote).length, 1);
  const times = [0,4,8,13,19,26,35,46,50];
  assert.ok(decelerates([times, times, Array(9).fill(0)]));
  assert.ok(!decelerates([[0,5,10,15,20,25,30,35,40]]));
  const f = fixture(), clients = new Map([['bot', f.state]]);
  const votes = [];
  await formalVote({ clients, command: async c => {
    assert.equal(c, 'cc admin vote start');
    f.board('', open);
  }, chat: (indices, c) => {
    votes.push(...indices);
    if (c === 'cc vote parkourtag') {
      f.client.emit('action_bar', { text: '选择 │ 动态' });
      f.board('', masked);
      reveal(f);
      f.hud.lastVote.times = times;
      f.board('', ['赛程轮次']);
    }
  }, wait: async () => {}, until: async fn => assert.ok(fn()), check: (k, ok) => assert.ok(ok, k) });
  assert.deepEqual(votes, Array.from({ length: 64 }, (_, i) => i));
});

test('one match cannot borrow player, spectator or map evidence from a previous match', () => {
  const viewer = { hud: { player: 2, spectator: 4, errors: [] }, maps: { leased: 5, errors: [] } };
  const clients = new Map([['bot', viewer]]);
  const before = protocolTotals(clients), failed = [];
  checkProtocol(clients, before, 'buildmart', 'spectator', (k, ok) => { if (!ok) failed.push(k); });
  assert.equal(failed.length, 3);
  viewer.hud.player++;
  viewer.hud.spectator++;
  viewer.maps.leased++;
  checkProtocol(clients, before, 'buildmart', 'spectator', (k, ok) => assert.ok(ok, k));
});

test('remote overview before telemetry checks the display without granting a player role', () => {
  const client = new EventEmitter(), state = {};
  const { board } = trackHud(client, state);
  const common = ['当前游戏：宾果飞速', '场地状态：进行中'];
  board('', [...common, '本局得分：0']);
  board('', [...common, '全场总览 · 队伍积分', '本队任务：无']);
  assert.equal(state.hud.player, 1);
  assert.equal(state.hud.spectator, 1);
  assert.match(state.hud.errors[0], /dead spectator/);
  assert.equal(state.role, undefined);
  assert.equal(state.stage, undefined);
});

test('Paper 26.3 heterogeneous NBT list empty-key string wrappers count toward active player sidebar', () => {
  const { score, show, flush, hud } = fixture();
  const wrappedGameRow = {
    type: 'compound',
    value: {
      text: { type: 'string', value: '' },
      extra: {
        type: 'list',
        value: {
          type: 'compound',
          value: [
            { '': { type: 'string', value: '当前游戏：' } },
            { color: { type: 'string', value: 'aqua' }, bold: { type: 'byte', value: 1 }, text: { type: 'string', value: '霜冻纷争' } },
          ],
        },
      },
    },
  };
  score('§0', wrappedGameRow);
  show('side');
  flush();
  assert.equal(hud.player, 1);
  assert.deepEqual(hud.errors, []);
});

test('finale and MineHunt sidebars identify players and spectators during live play',()=>{
  for (const [game,heading] of [['dodgebolt','最终对决：躲避箭'],['minehunt','速通猎人']]) {
    const {state,hud,board} = fixture();
    state.game=game;
    board('CC',[heading,'场地状态：进行中']);
    state.role='SPECTATOR';
    board('CC',[heading,'场地状态：进行中']);
    assert.equal(hud.player,1);
    assert.equal(hud.spectator,1);
    board('CC',['赛程轮次']);
    assert.equal(hud.spectator,1);
  }
});
