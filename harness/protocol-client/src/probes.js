const { trackVirtualMaps } = require('./virtual-map-probe');
const { trackHud } = require('./hud-ux-probe');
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
      'chaosEvents', 'survivorTransitions', 'timerAnomalies']) state[key] ??= [];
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
    // Remember the actual last role, including an elimination just before settlement.
    if (s.stage === 'END' && this.lastPlay?.game === s.game && this.lastPlay.round === s.round
        && this.lastPlay.role === 'PLAYER') {
      this.handoff = { ...this.lastPlay, endDistance: 0, holdDistance: 0, arrivals: [] };
      append(s.survivorTransitions, this.handoff);
      this.lastPlay = null;
    }
    if (s.stage === 'PROGRESS') {
      if (this.handoff?.game === s.game && this.handoff.round + 1 === s.round)
        this.handoff.roleAfter = s.role;
      this.handoff = null;
      this.lastPlay = { game: s.game, round: s.round, role: s.role, serverTick: s.serverTick };
    }
    const released = s.stage === 'WAITING' && s.stageHistory.at(-1) === 'END';
    if (released) {
      this.handoff = null;
      s.arena = null;
    }
    for (const fault of s.faultRecoveries || []) {
      if (released || (s.game && s.game !== fault.game) || s.round > fault.round + 1
          || s.stage === 'END' && s.round === fault.round + 1) fault.closed = true;
    }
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

  recovery(tick, position, world, minHeight) {
    const s = this.state;
    if (!s.worldReady || s.dead || !world || !Number.isFinite(minHeight) || position.y < minHeight) return;
    if (/^(?:minecraft:)?(?:world|overworld)$/.test(world)) return;
    if (['minehunt', 'bingo'].includes(s.game) && !world.replace(/^minecraft:/, '').startsWith(s.game + '_g')) return;
    const handoff = this.handoff;
    if (handoff && handoff.game === s.game && !s.movementFrozen
        && ['END', 'HELD_INTERMISSION', 'SCHEDULE_COUNTDOWN'].includes(s.stage)) {
      const key = s.stage === 'END' ? 'endDistance' : 'holdDistance';
      const anchor = this.handoffStart;
      if (!anchor || anchor.key !== key || anchor.world !== world || anchor.epoch !== s.teleportEpoch)
        this.handoffStart = { key, world, epoch: s.teleportEpoch, ...point(position) };
      else handoff[key] = Math.max(handoff[key], horizontal(position, anchor));
    }
    if (s.stage === 'COUNTDOWN') s.arena = { game: s.game, round: s.round, world };
    const expectedWorld = s.arena?.game === s.game && s.arena?.round === s.round
      ? s.arena.world : undefined;
    const actions = s.playActions || 0;
    for (const f of s.faultRecoveries || []) {
      if (f.closed || f.game !== s.game || s.round < f.round || s.round > f.round + 1) continue;
      if (f.action === 'disconnect' && !(s.attempts > f.attempt)) continue;
      if (f.action === 'death' && !(s.deaths > f.deaths)) continue;
      if (f.action === 'void' && f.voidAt == null) continue;
      const sample = () => ({ ...context(s), roleAfter: s.role, world, expectedWorld, server: s.server, minHeight, position: point(position),
        dead: s.dead, tick, inventory: Object.values(s.inventorySlots).map(i => i?.name).filter(Boolean) });
      f.landing ??= sample();
      if (s.stage !== 'PROGRESS') continue;
      if (s.role === 'SPECTATOR') {
        if (s.round === f.round) f.spectator ??= sample();
        continue;
      }
      if (s.role !== 'PLAYER') continue;
      const key = s.round === f.round ? 'play' : 'nextRound';
      // Inventory synchronization may trail the first accepted walk, especially
      // on reconnect. Keep sampling the same live seat for the full kit window.
      if (f[key]?.verified) {
        const run = f[key];
        if (run.world === world && tick - run.tick <= 40)
          run.inventory = [...new Set([...run.inventory, ...sample().inventory])];
        continue;
      }
      if (s.movementFrozen) continue;
      if (!f[key] || f[key].epoch !== s.teleportEpoch || f[key].world !== world) {
        f[key] = { ...sample(), epoch: s.teleportEpoch, startActions: actions };
      }
      const run = f[key];
      // Keep short-lived gear (e.g. the single-use chaser feather) before it is consumed.
      if (tick - run.tick <= 40)
        run.inventory = [...new Set([...run.inventory, ...sample().inventory])];
      run.displacement = horizontal(position, run.position);
      run.actions = actions - run.startActions;
      if (run.displacement < 1) delete run.movedAt;
      else run.movedAt ??= tick;
      // Allow corrections to invalidate a predicted step before accepting it.
      if (tick - run.movedAt >= 10 && run.actions > 0) {
        run.end = point(position);
        run.verifiedAt = tick;
        run.verified = true;
      }
    }
  }

  teleport(tick, from, to, previousWorld, world, moving) {
    const s = this.state;
    const distance = from ? Math.hypot(from.x - to.x, from.y - to.y, from.z - to.z) : 0;
    const sameWorld = !from || previousWorld === world;
    const event = { tick, ...context(s), from: from && point(from), to: point(to), distance, sameWorld, world };
    append(s.teleportHistory, event);
    s.teleportEpoch = (s.teleportEpoch || 0) + 1;
    // Match only the injected vertical drop and its first recovery. Keep unrelated macros.
    const fault = s.faultRecoveries?.findLast(f => !f.closed && f.game === s.game
      && (f.round === s.round || (f.phase === 'HELD_INTERMISSION' && f.round + 1 === s.round &&
        ['SCHEDULE_COUNTDOWN','HELD_INTERMISSION'].includes(s.stage)))
      && f.action === 'void' && !f.rescued && Date.now() - f.at < 5000);
    if (fault && fault.voidAt == null && to.y === -70) {
      fault.voidAt = tick;
      fault.voidWorld = world;
      event.fault = 'void-drop';
    } else if (fault?.voidAt != null && fault.voidWorld === previousWorld && sameWorld && from && from.y <= -64 && to.y > -64) {
      fault.rescued = true;
      event.fault = 'void-rescue';
    }
    if (!from) return;
    if (!sameWorld || distance >= 4) {
      this.window = null;
      this.corrections.length = 0;
      if (!event.fault && this.handoff && this.handoff.game === s.game
          && s.stage !== 'END') append(this.handoff.arrivals, event);
      if (!event.fault && ['HELD_INTERMISSION', 'SCHEDULE_COUNTDOWN', 'LOADING', 'PREPARATION', 'COUNTDOWN'].includes(s.stage)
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
    const free = s.movementFrozen === false && ['END', 'HELD_INTERMISSION', 'COUNTDOWN', 'PROGRESS'].includes(s.stage);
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
    const sample = { ...context(s), role: s.role, game: s.game, tick, ticks, displacement, furthest: start.furthest, movementFrozen: locked };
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

// Each login starts with a new client-side player list. Hiding the entity alone
// must never evict the corresponding listed profile.
function trackViewerPackets(client, state, data = require('minecraft-data')('26.3'), options = {}) {
  const collectDiagnostics = options.collectDiagnostics !== false;
  if (collectDiagnostics) trackVirtualMaps(client, state, data);
  const { flush, sidebar } = trackHud(client, state, collectDiagnostics);
  state.flushHud = flush;
  state.tab = new Set();
  state.projectedMode = null;
  state.controlSequence = 0;
  client.on('player_info', packet => {
    for (const entry of packet.data) {
      if (entry.listed != null) {
        if (entry.listed) state.tab.add(entry.uuid);
        else state.tab.delete(entry.uuid);
      }
    }
  });
  client.on('player_remove', packet => {
    for (const id of packet.players) state.tab.delete(id);
  });
  for (const event of ['login', 'respawn']) client.on(event, packet => {
    const mode = packet?.worldState?.gamemode;
    if (mode != null) state.projectedMode = typeof mode === 'number' ? mode
      : ['survival', 'creative', 'adventure', 'spectator'].indexOf(mode);
  });
  return sidebar;
}

module.exports = { trackViewerPackets, Probes, timerErrors, bossSeconds, append };
