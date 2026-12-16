const { packetText } = require('./phase');

function append(list, value, max = 128) {
  if (list.length >= max) list.shift();
  list.push(value);
}

const horizontal = (a, b) => Math.hypot(a.x - b.x, a.z - b.z);
const point = ({ x, y, z }) => ({ x, y, z });
const context = s => ({ phase: s.phase, stage: s.stage, round: s.round, serverTick: s.serverTick });

function bossSeconds(title) {
  const text = packetText(title).replace(/§./g, '').trim();
  const clock = text.match(/(?:^|\D)(\d{1,3})\s*[:：]\s*([0-5]\d)(?!\d)/);
  if (clock) return Number(clock[1]) * 60 + Number(clock[2]);
  const seconds = text.match(/(?:^|\D)(\d+)\s*(?:秒|s(?:ec(?:onds?)?)?\b)/i) || text.match(/^(\d+)$/);
  return seconds ? Number(seconds[1]) : null;
}

class Probes {
  constructor(state) {
    this.state = state;
    for (const key of ['teleportHistory', 'doubleTeleportAnomalies', 'setbackStormAnomalies',
      'movementLockAnomalies', 'movementProbes', 'bossBarSamples', 'timerSamples', 'stageHistory',
      'chaosEvents', 'timerAnomalies']) state[key] ??= [];
    state.spectatorProbeStats ??= { bodyPassThroughs: 0, entityAttacksAttempted: 0,
      entityInteractsAttempted: 0, happyGhastInteractsAttempted: 0,
      blockInteractsAttempted: 0, blockBreaksAttempted: 0 };
    this.corrections = [];
    this.macros = [];
    this.clock = state.timerClock ??= new TimerVerifier();
    this.phaseChanged();
  }

  phaseChanged() {
    const s = this.state;
    this.window = null;
    this.corrections.length = 0;
    if (s.stage && s.stageHistory.at(-1) !== s.stage) append(s.stageHistory, s.stage, 512);
    // The same hold is published on both sides of the schedule countdown.
    // The second frame already carries the incoming round number.
    if (s.stage === 'SCHEDULE_COUNTDOWN') this.scheduled = { game: s.game, round: s.round };
    else if (s.stage !== 'HELD_INTERMISSION') this.scheduled = null;
    const incoming = this.scheduled?.game === s.game && this.scheduled?.round === s.round;
    const upcoming = s.stage === 'HELD_INTERMISSION' && !incoming ? s.round + 1 : s.round;
    this.upcomingRound = upcoming;
    const key = [s.game, upcoming].join('/');
    if (key !== this.roundKey || ['PROGRESS', 'END'].includes(s.phase)) {
      this.macros = [];
      this.introduction = false;
      this.roundKey = key;
    }
    if (s.ruleIntroduction) this.introduction = true;
    if (s.stage === 'PROGRESS' && s.round >= 2 && this.clock.previous?.round === s.round
        && this.clock.previous.game === s.game && this.clock.window && !this.clock.window.checked)
      this.clock.checkPacing(s.round, error => append(s.timerAnomalies, error));
  }

  timer(sample) {
    // Parkour Tag has two separate destinations. Teams first choose a chaser,
    // then enter their cages when the selection clock expires. Keep checking
    // for duplicate teleports within each of those two steps.
    const prior = this.clock.previous;
    if (sample.game === 'parkourtag' && sample.stage === 'PREPARATION'
        && !sample.ruleIntroduction && sample.timerRemaining === 0
        && prior?.game === sample.game && prior.round === sample.round
        && prior.stage === sample.stage && prior.timerRemaining > 0)
      this.macros = [];
    append(this.state.timerSamples, sample, 512);
    this.clock.observe(sample, error => append(this.state.timerAnomalies, error));
  }

  boss(packet, tick) {
    const remaining = bossSeconds(packet.title);
    if (remaining == null) return;
    append(this.state.bossBarSamples, { ...context(this.state), tick,
      timerRemaining: remaining, id: packet.entityUUID }, 512);
  }

  teleport(tick, from, to, previousWorld, world, moving) {
    const s = this.state;
    const distance = from ? Math.hypot(from.x - to.x, from.y - to.y, from.z - to.z) : 0;
    const sameWorld = !from || previousWorld === world;
    const event = { tick, ...context(s), from: from && point(from), to: point(to), distance, sameWorld, world };
    append(s.teleportHistory, event);
    if (!from) return;
    if (!sameWorld || distance >= 4) {
      this.window = null;
      this.corrections.length = 0;
      if (['HELD_INTERMISSION', 'SCHEDULE_COUNTDOWN', 'LOADING', 'PREPARATION', 'COUNTDOWN'].includes(s.stage)
          && (s.round >= 2 || s.stage === 'HELD_INTERMISSION') && !this.introduction) {
        if (this.macros.length < 2) {
          this.macros.push(event);
          if (this.macros.length === 2)
            append(s.doubleTeleportAnomalies, { ...context(s),
              round: this.upcomingRound, teleports: this.macros.slice() });
        }
      }
    } else if (moving && s.movementFrozen !== true && distance >= 0.02 && distance < 2.5) {
      // Corrections should snap back into the same small area, not track ordinary forward travel.
      this.corrections = this.corrections.filter(p => tick - p.tick <= 25 && horizontal(p.to, to) < 2.5);
      this.corrections.push(event);
      if (this.corrections.length === 4) {
        append(s.setbackStormAnomalies, { ...context(s), corrections: this.corrections });
        this.corrections = [];
      }
    }
  }

  // Sample before each prediction, after the server has had an opportunity to correct the last one.
  movement(tick, position, forward, unobstructed) {
    const s = this.state;
    const locked = s.stage === 'COUNTDOWN' && s.movementFrozen === true;
    const free = s.movementFrozen === false && ['HELD_INTERMISSION', 'COUNTDOWN', 'PROGRESS'].includes(s.stage);
    if ((!locked && !(free && forward && unobstructed)) || s.role === 'SPECTATOR') {
      this.window = null;
      return;
    }
    const start = this.window ??= { tick, position: point(position) };
    const ticks = tick - start.tick;
    const displacement = horizontal(position, start.position);
    // Free players may turn back within a sample. During a freeze, the client
    // predicts a few steps before Paper corrects it back to the original anchor.
    start.furthest = Math.max(start.furthest ?? 0, displacement);
    if (locked && displacement > 0.35) start.outsideSince ??= tick;
    else start.outsideSince = null;
    const escaped = start.outsideSince != null && tick - start.outsideSince >= 15;
    if (ticks < 15 && !(escaped && !start.flagged)) return;
    const sample = { ...context(s), tick, ticks, displacement, furthest: start.furthest, movementFrozen: locked };
    append(s.movementProbes, sample);
    if (locked ? escaped : start.furthest < 0.10) {
      if (!start.flagged) append(s.movementLockAnomalies, sample);
      start.flagged = true;
    }
    if (!locked) this.window = null;
    else if (ticks >= 15) { start.tick = tick; start.furthest = displacement; }
  }
}

// Keep the start of the current preparation even after the 512-sample display buffer rolls over.
class TimerVerifier {
  observe(sample, error) {
    const { game, round, stage, timerRemaining, serverTick, ruleIntroduction } = sample;
    if (timerRemaining == null) return;
    // A new connection can first see a countdown already in progress. Its
    // remaining seconds are not the duration of the whole preparation.
    const previous = sample.reconnected ? null : this.previous;
    const sameRound = previous && previous.round === round && previous.game === game;
    if (!sameRound || stage === 'SCHEDULE_COUNTDOWN') this.window = null;
    if (sameRound && previous.stageIndex === sample.stageIndex
        && previous.stage === stage && !!previous.ruleIntroduction === !!ruleIntroduction) {
      const seconds = previous.timerRemaining - timerRemaining;
      if (seconds < 0) error(`round ${round} ${stage} timer increased`);
      if (serverTick != null && previous.serverTick != null) {
        const elapsed = serverTick - previous.serverTick;
        if (seconds === 0 && elapsed >= 16) error(`round ${round} ${stage} timer stalled`);
        if (seconds > 0 && (elapsed / seconds < 16 || elapsed / seconds > 24))
          error(`round ${round} ${stage} timer drift ${elapsed / seconds} ticks/sec`);
      }
    }
    if (round >= 2 && !ruleIntroduction && ['PREPARATION', 'COUNTDOWN'].includes(stage)) {
      const window = this.window ??= { partial: !!sample.reconnected };
      window[stage] ??= timerRemaining;
      if (stage === 'COUNTDOWN' && !window.checked) this.checkPacing(round, error);
    } else if (stage === 'PROGRESS' && this.window && !this.window.checked) this.checkPacing(round, error);
    this.previous = sample;
  }

  checkPacing(round, error) {
    this.window.checked = true;
    if (this.window.partial) return;
    if ((this.window.PREPARATION ?? 0) + (this.window.COUNTDOWN ?? 0) < 15)
      error(`round ${round} preparation + countdown below 15 seconds`);
  }
}

function timerErrors(samples) {
  const verifier = new TimerVerifier();
  const errors = [];
  for (const sample of samples) verifier.observe(sample, error => errors.push(error));
  return errors;
}

module.exports = { Probes, timerErrors, bossSeconds, append };
