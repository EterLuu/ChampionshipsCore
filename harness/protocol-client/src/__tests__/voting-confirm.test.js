const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const {
  pickVoteSlot,
  isBallotConfirmed,
  handleVotingTick,
  VOTE_STATES,
  VOTE_CMD_RETRY_TICKS,
  VOTE_CONFIRM_WAIT_TICKS,
} = require('../squad/tactics');
const { PhaseTracker } = require('../phase');
const { attachClient } = require('../client');

function makeBallotItems(slot40Name = 'paper') {
  const items = new Array(90).fill(null);
  for (let i = 0; i < 9; i++) items[i] = { name: 'black_stained_glass_pane' };
  for (let i = 45; i < 54; i++) items[i] = { name: 'black_stained_glass_pane' };
  items[10] = { name: 'tnt' };
  items[12] = { name: 'bow' };
  items[40] = slot40Name ? { name: slot40Name } : null;
  return items;
}

test('isBallotConfirmed and pickVoteSlot recognize writable_book and always exclude slot 40', () => {
  assert.equal(isBallotConfirmed({ items: makeBallotItems('paper') }), false);
  assert.equal(isBallotConfirmed({ items: makeBallotItems(null) }), false);
  assert.equal(isBallotConfirmed({ items: makeBallotItems('writable_book') }), true);
  assert.equal(isBallotConfirmed({ items: makeBallotItems('emerald') }), true);

  // Even if slot 40 is non-paper and primary slots are empty, slot 40 must NEVER be picked!
  const items = new Array(90).fill(null);
  items[40] = { name: 'emerald' };
  items[38] = { name: 'diamond' };
  const picked = pickVoteSlot({ items });
  assert.deepEqual(picked, [38]);
  assert.equal(picked.includes(40), false);
});

test('5-state vote FSM waits for slot 40 writable_book across re-renders before closing window', () => {
  const writes = [];
  let win = { windowId: 7, stateId: 1, revision: 1, items: makeBallotItems('paper') };
  const memory = {};
  const ctx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    competitionMode: true,
    voteAbstain: false,
    botId: 'bot00',
    index: 0,
    tick: 10,
    phase: 'VOTING',
    memory,
    get window() { return win; },
    voteSent: false,
    closeWindow: () => { win = null; },
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    record: () => {},
  };

  // Tick 10: initial click -> enters CLICKED_WAIT_CONFIRM, does NOT close yet.
  assert.equal(handleVotingTick(ctx, {}, () => true), 1);
  assert.equal(memory.voteState, VOTE_STATES.CLICKED_WAIT_CONFIRM);
  assert.equal(writes.filter(w => w.name === 'window_click').length, 1);
  assert.equal(writes.filter(w => w.name === 'close_window').length, 0);
  assert.equal(ctx.voteSent, false);
  assert.ok(win);

  // Ticks 11..25 with repeated menu re-renders (revision bumps): stays quiet, zero extra clicks.
  for (let t = 11; t <= 25; t++) {
    ctx.tick = t;
    win.revision += 1;
    assert.equal(handleVotingTick(ctx, {}, () => true), 0);
  }
  assert.equal(writes.filter(w => w.name === 'window_click').length, 1);

  // Tick 26: server confirms ballot -> slot 40 becomes writable_book -> closes window cleanly!
  ctx.tick = 26;
  win.items[40] = { name: 'writable_book' };
  assert.equal(handleVotingTick(ctx, {}, () => true), 1);
  assert.equal(memory.voteState, VOTE_STATES.CONFIRMED);
  assert.equal(ctx.voteSent, true);
  assert.equal(win, null);
  assert.equal(writes.filter(w => w.name === 'close_window').length, 1);
  assert.equal(writes.filter(w => w.name === 'window_click').length, 1);
});

test('5-state vote FSM performs at most 1 bounded retry after 30 ticks using latest stateId then closes', () => {
  const writes = [];
  let win = { windowId: 9, stateId: 2, revision: 1, items: makeBallotItems('paper') };
  const memory = {};
  const ctx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    competitionMode: true,
    voteAbstain: false,
    botId: 'bot01',
    index: 0,
    tick: 100,
    phase: 'VOTING',
    memory,
    get window() { return win; },
    voteSent: false,
    closeWindow: () => { win = null; },
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    record: () => {},
  };

  // First click at tick 100 with stateId=2.
  handleVotingTick(ctx, {}, () => true);
  assert.equal(writes[0].name, 'window_click');
  assert.equal(writes[0].params.stateId, 2);

  // Server bumps stateId to 11 while slot 40 remains paper.
  win.stateId = 11;
  ctx.tick = 100 + VOTE_CONFIRM_WAIT_TICKS - 1;
  assert.equal(handleVotingTick(ctx, {}, () => true), 0);

  // At tick +30: emits 1 bounded retry with latest stateId=11!
  ctx.tick = 100 + VOTE_CONFIRM_WAIT_TICKS;
  assert.equal(handleVotingTick(ctx, {}, () => true), 1);
  const clicks = writes.filter(w => w.name === 'window_click');
  assert.equal(clicks.length, 2);
  assert.equal(clicks[1].params.stateId, 11);

  // If slot 40 STILL stays paper for another 30 ticks, closes window with NO 3rd click (<= 2 max).
  const endTick = ctx.tick + VOTE_CONFIRM_WAIT_TICKS + 5;
  for (let t = ctx.tick + 1; t <= endTick; t++) {
    ctx.tick = t;
    handleVotingTick(ctx, {}, () => true);
  }
  assert.equal(writes.filter(w => w.name === 'window_click').length, 2, 'never exceeds 2 clicks');
  assert.equal(memory.voteState, VOTE_STATES.TIMED_OUT);
  assert.equal(writes.filter(w => w.name === 'close_window').length, 1);
  assert.equal(ctx.voteSent, true);
  assert.equal(win, null);
});

test('/cc vote command retries at most once after 40 ticks if no window opens', () => {
  const writes = [];
  const memory = {};
  const ctx = {
    client: { write: (name, params) => writes.push({ name, params }) },
    competitionMode: true,
    voteAbstain: false,
    botId: null, // immediate delay 0
    index: 0,
    tick: 10,
    phase: 'VOTING',
    memory,
    window: null,
    voteSent: false,
    position: { x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
    record: () => {},
  };

  assert.equal(handleVotingTick(ctx, {}, () => true), 1);
  assert.equal(writes.length, 1);
  assert.equal(writes[0].name, 'chat_command');
  assert.equal(writes[0].params.command, 'cc vote');

  // Before 40 ticks -> no retry.
  ctx.tick = 10 + VOTE_CMD_RETRY_TICKS - 1;
  assert.equal(handleVotingTick(ctx, {}, () => true), 0);

  // At 40 ticks -> 1 retry.
  ctx.tick = 10 + VOTE_CMD_RETRY_TICKS;
  assert.equal(handleVotingTick(ctx, {}, () => true), 1);
  assert.equal(writes.length, 2);

  // Another 100 ticks -> NO 3rd command.
  ctx.tick = 200;
  assert.equal(handleVotingTick(ctx, {}, () => true), 0);
  assert.equal(writes.length, 2);
});

test('PhaseTracker emits fresh VOTING transitions on new voteGeneration or serverTick delta > 400 and resets voteSent', () => {
  const mkFrame = overrides => ({
    channel: 'cc:bot_state',
    data: Buffer.from(JSON.stringify({
      v: 1, source: 'core', game: 'event', map: 'lobby', phase: 'VOTING', stage: 'VOTING',
      round: 1, role: 'PLAYER', timerRemaining: 20, serverTick: 1000, ts: 1000, ...overrides,
    })),
  });

  const tracker = new PhaseTracker();
  assert.equal(tracker.observe('custom_payload', mkFrame({ voteGeneration: 1, serverTick: 1000 })).to, 'VOTING');
  // Normal 1s timer tick (+20 ticks, same generation): no transition.
  assert.equal(tracker.observe('custom_payload', mkFrame({ voteGeneration: 1, serverTick: 1020, timerRemaining: 19 })), null);
  // New voteGeneration -> fresh VOTING transition!
  const genTransition = tracker.observe('custom_payload', mkFrame({ voteGeneration: 2, serverTick: 1040, timerRemaining: 30 }));
  assert.equal(genTransition.to, 'VOTING');
  assert.equal(genTransition.newVoteCycle, true);

  // Large serverTick delta > 400 without voteGeneration -> fresh VOTING transition!
  const deltaTransition = tracker.observe('custom_payload', mkFrame({ voteGeneration: 2, serverTick: 1500, timerRemaining: 30 }));
  assert.equal(deltaTransition.to, 'VOTING');
  assert.equal(deltaTransition.newVoteCycle, true);

  // Verify attachClient resets state.voteSent on fresh consecutive VOTING transition.
  const client = new EventEmitter();
  client.state = 'play';
  client.write = () => {};
  const state = { name: 'bot00' };
  const stop = attachClient(client, { mode: 'competition', action: 'game', password: 'pw' }, 0,
    { count: 1, loggedIn: 0, teleportConfirmations: 0, authDialogSubmissions: 0, actionPackets: 0, fatalErrors: [] }, state);
  client.emit('login', { entityId: 1 });
  client.emit('custom_payload', mkFrame({ serverTick: 1000 }));
  state.voteSent = true;
  client.emit('custom_payload', mkFrame({ serverTick: 1020, timerRemaining: 19 }));
  assert.equal(state.voteSent, true, 'normal 20-tick update keeps voteSent=true');
  client.emit('custom_payload', mkFrame({ serverTick: 1500, timerRemaining: 30 }));
  assert.equal(state.voteSent, false, 'consecutive VOTING with >400 tick delta resets voteSent');
  stop();
});

test('M18 daily votes ignore inventory changes, equal top-slot refreshes and unrelated stateIds', () => {
  const items = new Array(63).fill(null);
  items[11] = { name: 'stone' };
  const clicks = [];
  const ctx = {
    window: { windowId: 5, stateId: 10, revision: 1, items },
    memory: {}, tick: 10, record() {},
    client: { write: (name, data) => clicks.push(data) },
  };
  const vote = () => handleVotingTick(ctx, {}, () => true);
  assert.equal(vote(), 1);
  items[32] = { name: 'paper' };
  ctx.window.stateId++;
  ctx.window.revision++;
  assert.equal(vote(), 0);
  ctx.window.items = structuredClone(items);
  ctx.window.revision++;
  assert.equal(vote(), 0);
  ctx.window.items[11] = { name: 'tnt' };
  ctx.window.stateId++;
  ctx.window.revision++;
  assert.equal(vote(), 1);
  assert.deepEqual(clicks.map(c => c.stateId), [10, 12]);
});
