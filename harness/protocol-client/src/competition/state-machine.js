// Explicit two-level deterministic Competition State Machine:
// 1) SquadLifecycleStateMachine: supervisor/squad deployment & connection lifecycle
// 2) MatchSubStateMachine: per-bot / per-squad in-game phase lifecycle

const SQUAD_STATES = Object.freeze({
  IDLE: 'IDLE',
  POLLING_ROSTER: 'POLLING_ROSTER',
  PROVISIONING_CREDENTIALS: 'PROVISIONING_CREDENTIALS',
  CONNECTING: 'CONNECTING',
  LOBBY_READY: 'LOBBY_READY',
  IN_MATCH: 'IN_MATCH',
  TRANSFERRING_WORKER: 'TRANSFERRING_WORKER',
  INTERMISSION: 'INTERMISSION',
  DEGRADED: 'DEGRADED',
  RECONNECTING: 'RECONNECTING',
  HIBERNATED: 'HIBERNATED',
  DRAINING: 'DRAINING',
  STOPPED: 'STOPPED',
});

const SQUAD_TRANSITIONS = Object.freeze({
  IDLE: new Set(['POLLING_ROSTER', 'DRAINING', 'STOPPED']),
  POLLING_ROSTER: new Set(['IDLE', 'PROVISIONING_CREDENTIALS', 'DEGRADED', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  PROVISIONING_CREDENTIALS: new Set(['CONNECTING', 'DEGRADED', 'POLLING_ROSTER', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  CONNECTING: new Set(['LOBBY_READY', 'IN_MATCH', 'DEGRADED', 'RECONNECTING', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  LOBBY_READY: new Set(['IN_MATCH', 'TRANSFERRING_WORKER', 'INTERMISSION', 'DEGRADED', 'RECONNECTING', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  IN_MATCH: new Set(['TRANSFERRING_WORKER', 'INTERMISSION', 'LOBBY_READY', 'DEGRADED', 'RECONNECTING', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  TRANSFERRING_WORKER: new Set(['IN_MATCH', 'LOBBY_READY', 'INTERMISSION', 'DEGRADED', 'RECONNECTING', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  INTERMISSION: new Set(['IN_MATCH', 'TRANSFERRING_WORKER', 'LOBBY_READY', 'DEGRADED', 'RECONNECTING', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  DEGRADED: new Set(['POLLING_ROSTER', 'PROVISIONING_CREDENTIALS', 'RECONNECTING', 'CONNECTING', 'LOBBY_READY', 'IN_MATCH', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  RECONNECTING: new Set(['CONNECTING', 'LOBBY_READY', 'IN_MATCH', 'DEGRADED', 'HIBERNATED', 'DRAINING', 'STOPPED']),
  HIBERNATED: new Set(['POLLING_ROSTER', 'PROVISIONING_CREDENTIALS', 'CONNECTING', 'DRAINING', 'STOPPED', 'IDLE']),
  DRAINING: new Set(['HIBERNATED', 'STOPPED', 'IDLE']),
  STOPPED: new Set(['IDLE', 'POLLING_ROSTER']),
});

const MATCH_STATES = Object.freeze({
  LOBBY_STANDBY: 'LOBBY_STANDBY',
  VOTING: 'VOTING',
  MATCH_LOADING: 'MATCH_LOADING',
  RULE_INTRO: 'RULE_INTRO',
  PREPARATION: 'PREPARATION',
  COUNTDOWN: 'COUNTDOWN',
  ACTIVE_PLAY: 'ACTIVE_PLAY',
  RESPAWNING: 'RESPAWNING',
  ELIMINATED_SPECTATING: 'ELIMINATED_SPECTATING',
  ROUND_END: 'ROUND_END',
});

const MAX_HISTORY = 64;

class SquadLifecycleStateMachine {
  constructor(squadKey, initialState = SQUAD_STATES.IDLE) {
    if (!SQUAD_TRANSITIONS[initialState]) throw new Error(`Invalid initial squad state: ${initialState}`);
    this.squadKey = squadKey;
    this.state = initialState;
    this.enteredAt = Date.now();
    this.reason = 'init';
    this.history = [];
  }

  canTransition(next) {
    if (next === this.state) return true;
    return Boolean(SQUAD_TRANSITIONS[this.state]?.has(next));
  }

  transition(next, reason = '', meta = null) {
    if (next === this.state) return false;
    if (!this.canTransition(next)) {
      throw new Error(`Illegal squad transition ${this.squadKey}: ${this.state} -> ${next} (${reason})`);
    }
    const now = Date.now();
    const record = { from: this.state, to: next, reason, at: new Date(now).toISOString() };
    if (meta) record.meta = meta;
    this.history.push(record);
    if (this.history.length > MAX_HISTORY) this.history.shift();
    this.state = next;
    this.enteredAt = now;
    this.reason = reason;
    return true;
  }

  snapshot() {
    return {
      squadKey: this.squadKey,
      state: this.state,
      reason: this.reason,
      enteredAt: new Date(this.enteredAt).toISOString(),
      transitions: this.history.slice(-10),
    };
  }
}

// Pure deterministic reducer mapping client/telemetry state to a Match Sub-FSM state.
function deriveMatchState(current, input = {}) {
  const {
    phase = 'WAITING',
    stage = null,
    role = null,
    dead = false,
    worldReady = true,
    ruleIntroduction = false,
  } = input;

  if (dead) return MATCH_STATES.RESPAWNING;
  if (stage === 'LOADING' || (!worldReady && phase !== 'WAITING' && phase !== 'VOTING')) {
    return MATCH_STATES.MATCH_LOADING;
  }
  if (phase === 'VOTING') return MATCH_STATES.VOTING;
  if (phase === 'END' || stage === 'STOPPING' || stage === 'END') return MATCH_STATES.ROUND_END;
  if (phase === 'WAITING' || stage === 'HELD_INTERMISSION') return MATCH_STATES.LOBBY_STANDBY;
  if (ruleIntroduction === true) return MATCH_STATES.RULE_INTRO;
  if (phase === 'PREPARATION' || stage === 'PREPARATION' || stage === 'SCHEDULE_COUNTDOWN') {
    return MATCH_STATES.PREPARATION;
  }
  if (phase === 'COUNTDOWN' || stage === 'COUNTDOWN') return MATCH_STATES.COUNTDOWN;
  if (phase === 'PROGRESS' || stage === 'PROGRESS') {
    if (role === 'SPECTATOR') return MATCH_STATES.ELIMINATED_SPECTATING;
    return MATCH_STATES.ACTIVE_PLAY;
  }
  return current || MATCH_STATES.LOBBY_STANDBY;
}

class MatchSubStateMachine {
  constructor(initialState = MATCH_STATES.LOBBY_STANDBY) {
    this.state = initialState;
    this.enteredAt = Date.now();
    this.history = [];
  }

  sync(input) {
    const next = deriveMatchState(this.state, input);
    if (next !== this.state) {
      const now = Date.now();
      this.history.push({ from: this.state, to: next, at: new Date(now).toISOString() });
      if (this.history.length > MAX_HISTORY) this.history.shift();
      this.state = next;
      this.enteredAt = now;
    }
    return this.state;
  }

  snapshot() {
    return {
      state: this.state,
      enteredAt: new Date(this.enteredAt).toISOString(),
      transitions: this.history.slice(-10),
    };
  }
}

// Aggregates per-bot live statuses into the squad's high-level operational state.
function deriveSquadOperationalState(currentState, botStates, draining = false) {
  if (draining) {
    const allStopped = botStates.every(b => !b.active);
    return allStopped ? SQUAD_STATES.STOPPED : SQUAD_STATES.DRAINING;
  }
  if (!botStates.length) return SQUAD_STATES.IDLE;
  const activeCount = botStates.filter(b => b.active && b.loggedIn).length;
  const readyCount = botStates.filter(b => b.active && b.loggedIn && b.worldReady).length;
  if (activeCount === 0) {
    return currentState === SQUAD_STATES.CONNECTING ? SQUAD_STATES.CONNECTING : SQUAD_STATES.RECONNECTING;
  }
  if (activeCount < botStates.length) {
    return currentState === SQUAD_STATES.CONNECTING ? SQUAD_STATES.CONNECTING : SQUAD_STATES.DEGRADED;
  }
  // All 4 squad bots are online & authenticated!
  const transferring = botStates.some(b => b.transferring === true || !b.worldReady);
  if (transferring && [SQUAD_STATES.IN_MATCH, SQUAD_STATES.TRANSFERRING_WORKER, SQUAD_STATES.INTERMISSION].includes(currentState)) {
    return SQUAD_STATES.TRANSFERRING_WORKER;
  }
  if (readyCount < botStates.length) return SQUAD_STATES.CONNECTING;
  const inMatch = botStates.some(b => [
    MATCH_STATES.MATCH_LOADING, MATCH_STATES.RULE_INTRO, MATCH_STATES.PREPARATION,
    MATCH_STATES.COUNTDOWN, MATCH_STATES.ACTIVE_PLAY, MATCH_STATES.RESPAWNING,
    MATCH_STATES.ELIMINATED_SPECTATING,
  ].includes(b.matchState));
  if (inMatch) return SQUAD_STATES.IN_MATCH;
  const inIntermission = botStates.some(b => b.matchState === MATCH_STATES.ROUND_END || b.stage === 'HELD_INTERMISSION');
  if (inIntermission) return SQUAD_STATES.INTERMISSION;
  return SQUAD_STATES.LOBBY_READY;
}

module.exports = {
  SQUAD_STATES,
  SQUAD_TRANSITIONS,
  MATCH_STATES,
  SquadLifecycleStateMachine,
  MatchSubStateMachine,
  deriveMatchState,
  deriveSquadOperationalState,
};
