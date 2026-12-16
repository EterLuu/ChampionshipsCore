const { names } = require('./roster');

const phases = ['WAITING', 'VOTING', 'SCHEDULE_COUNTDOWN', 'LOADING', 'INTRODUCTION', 'PREPARATION', 'COUNTDOWN',
  'PROGRESS', 'HELD_INTERMISSION', 'END'];

function trigger(transition) {
  const stage = transition.stage || transition.to || transition.phase;
  return stage === 'PREPARATION' && transition.ruleIntroduction ? 'INTRODUCTION' : stage;
}

function disconnectTarget(settings, index) {
  const offset = index - (settings.rosterStartIndex ?? settings.startIndex ?? 0);
  return offset >= 0 && offset < (settings.disconnectBotLimit ?? Infinity);
}

function disconnectAt(settings, index, transition, state) {
  const expected = settings.disconnectPhases || [settings.disconnectPhase?.toUpperCase()];
  const phase = trigger(transition);
  return disconnectTarget(settings, index) && expected.includes(phase)
    && !state.injectedDisconnectPhases.has(phase) ? phase : null;
}

// Only the coordinator has RCON credentials. Never use worker-provided command text or selectors.
class ChaosInjector {
  constructor(settings, rcon) {
    this.rcon = rcon;
    this.targets = new Set(names(settings, settings).slice(0, settings.chaosBotLimit ?? 1));
    this.actions = [['void', settings.voidPhases], ['death', settings.deathPhases]];
    this.sent = new Set();
    this.pending = [];
    this.events = [];
  }

  transition({ name, transition }) {
    if (!this.targets.has(name) || !/^[a-zA-Z0-9_]{3,16}$/.test(name) || transition.source !== 'telemetry') return;
    const phase = trigger(transition);
    for (const [action, selected] of this.actions) {
      const key = [name, action, transition.game, transition.round, phase].join('/');
      if (!selected?.includes(phase) || this.sent.has(key)) continue;
      this.sent.add(key);
      const event = { name, phase, action, game: transition.game, round: transition.round, role: transition.role,
        serverTick: transition.serverTick, at: Date.now() };
      this.events.push(event);
      const command = action === 'death' ? `minecraft:kill ${name}` : `execute at ${name} run tp ${name} ~ -70 ~`;
      this.pending.push(this.rcon.execute(command).then(reply => {
        event.reply = String(reply).slice(0, 256);
        if (/unknown|incorrect|not found|no entity|no player|failed|error/i.test(event.reply)) event.error = event.reply;
      }).catch(error => { event.error = error.message; }));
    }
  }

  async finish() {
    await Promise.all(this.pending);
    return this.events;
  }
}

// A fault belongs to a particular seat and bout. Its evidence survives a new TCP connection.
function beginFault(state, action, transition, extra = {}) {
  const phase = trigger(transition);
  const { game, round, role, serverTick, totalRounds } = transition;
  const faults = state.faultRecoveries ??= [];
  if (faults.some(f => f.action === action && f.phase === phase && f.game === game &&
    f.round === round && f.serverTick === serverTick)) return;
  const inventory = Object.values(state.inventorySlots || {}).map(i => i?.name).filter(Boolean);
  const fault = { action, phase, game, map: transition.map, round, role, serverTick, totalRounds, inventoryBefore: inventory,
    at: Date.now(), attempt: state.attempts, deaths: state.deaths || 0, ...extra };
  faults.push(fault);
  return fault;
}

function expectCommands(settings, index, transition, state, paused) {
  if (transition.source !== 'telemetry') return;
  const offset = index - (settings.rosterStartIndex ?? settings.startIndex ?? 0);
  if (offset < 0 || offset >= (settings.chaosBotLimit ?? 1)) return;
  for (const [action, phases] of [['death', settings.deathPhases], ['void', settings.voidPhases]]) {
    if (!phases?.includes(trigger(transition))) continue;
    if (!state.faultRecoveries?.some(f => f.game === transition.game && f.round === transition.round
        && f.phase === trigger(transition) && f.action === action)) beginFault(state, action, transition, { paused });
  }
}

module.exports = { phases, trigger, disconnectTarget, disconnectAt, ChaosInjector, beginFault, expectCommands };
