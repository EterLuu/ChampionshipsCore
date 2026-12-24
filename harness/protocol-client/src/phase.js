const { telemetryFrame } = require('./packets');
const PHASES = Object.freeze({
  UNKNOWN: 'UNKNOWN',
  WAITING: 'WAITING',
  VOTING: 'VOTING',
  PREPARATION: 'PREPARATION',
  COUNTDOWN: 'COUNTDOWN',
  PROGRESS: 'PROGRESS',
  END: 'END',
});

const TEXT_PACKET_NAMES = new Set([
  'system_chat', 'action_bar', 'set_title_text', 'set_title_subtitle', 'open_window',
]);

const DEFAULT_MARKERS = Object.freeze({
  END: [/winner/i, /won the game/i, /finished/i, /complete/i, /results?/i, /结算/, /(?<!即可)获胜/, /本场结束/, /比赛结束/, /游戏结束/, /已结束/],
  PROGRESS: [/^go!?$/i, /playing/i, /in progress/i, /\bround\s+\d+\b/i, /回合\s*\d+/, /你是(?:速通者|猎人)[，,]/, /猎人已出发/, /比赛开始/, /游戏开始/, /开始生存/, /开始建造/, /开始挑战/, /开始探索/, /卡片已发放/, /(?:^|[•\s])开赛$/, /追击开始/, /开球/],
  COUNTDOWN: [/countdown/i, /starting in/i, /starts? in/i, /将在.{0,12}(秒|second)/i, /准备\s*[0-9]+(?:秒)?$/, /即将开始/, /倒计时/, /倒数/],
  PREPARATION: [/preparation/i, /prepare players/i, /准备阶段/, /(?:开始|进入)准备/, /准备(入场|开战|开始|探索|建造|出发|挑战|开工)/, /确认(路线|赛道|分工|场地)/, /选择装备/, /出生岛就位/],
  VOTING: [/vote/i, /voting/i, /map selection/i, /投票/, /地图选择/],
  WAITING: [/waiting/i, /lobby/i, /queue/i, /join/i, /等待/, /大厅/, /排队/],
});

function textOf(value, output = []) {
  if (value == null) return output;
  if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean') {
    output.push(String(value));
    return output;
  }
  if (Array.isArray(value)) {
    value.forEach(item => textOf(item, output));
    return output;
  }
  if (typeof value === 'object') {
    if (typeof value.type === 'string' && Object.hasOwn(value, 'value')) return textOf(value.value, output);
    // Style, hover/click actions and sender metadata are not visible lifecycle announcements.
    // Paper 26.3 heterogeneous NBT lists wrap plain StringTag spans in CompoundTag{ "": tag }.
    for (const key of ['', 'content', 'windowTitle', 'title', 'text', 'translate', 'with', 'extra'])
      if (Object.hasOwn(value, key)) textOf(value[key], output);
  }
  return output;
}

function packetText(packet) {
  return textOf(packet).join(' ').replace(/\s+/g, ' ').trim();
}

function roundOfText(text) {
  const match = String(text || '').match(/\bround\s*[-#: ]?\s*(\d+)\b|第\s*(\d+)\s*轮|回合\s*[-#: ]?\s*(\d+)/i);
  if (!match) return null;
  const value = Number(match[1] || match[2] || match[3]);
  return Number.isSafeInteger(value) ? value : null;
}

function compileMarkers(markers = {}) {
  const result = { activePlay: markers.activePlay };
  for (const phase of Object.keys(DEFAULT_MARKERS)) {
    const values = markers[phase] || DEFAULT_MARKERS[phase];
    result[phase] = values.map(value => value instanceof RegExp ? value : new RegExp(String(value), 'i'));
  }
  return result;
}

function phaseForText(text, markers) {
  if (!text) return null;
  if (markers.activePlay?.test(text)) return PHASES.PROGRESS;
  // Countdown text often contains the word “开始”; classify it before the
  // progress markers so a resident Bot does not start moving early.
  for (const phase of [PHASES.END, PHASES.COUNTDOWN, PHASES.PROGRESS, PHASES.PREPARATION, PHASES.VOTING, PHASES.WAITING]) {
    if (markers[phase]?.some(marker => marker.test(text))) return phase;
  }
  return null;
}

const HISTORY_CAP = 32;
function pushRing(list, item, cap = HISTORY_CAP) {
  list.push(item);
  if (list.length > cap) list.shift();
}

class PhaseTracker {
  constructor(markers = {}, initial = PHASES.WAITING, initialRound = null) {
    this.markers = compileMarkers(markers);
    this.reset();
    this.phase = initial;
    this.round = Number.isSafeInteger(initialRound) ? initialRound : null;
  }

  reset() {
    this.ruleIntroduction = false;
    this.stage = this.totalRounds = this.timerRemaining = this.serverTick = this.movementFrozen = null;
    this.finale = this.participant = this.voteGeneration = null;
    this.stageHistory = [];
    this.timerSamples = [];
    this.phase = PHASES.WAITING;
    this.source = this.game = this.map = this.role = this.server = null;
    this.history = [];
    this.lastText = '';
    this.lastPacket = null;
    this.round = null;
    this.roundHistory = [];
  }

  observe(packetName, packet) {
    if (packetName === 'custom_payload') {
      const frame = telemetryFrame(packet);
      if (!frame) return null;
      const { phase, game, map, role, round, source: server, ts } = frame;
      const {
        stage = null,
        totalRounds = null,
        timerRemaining = null,
        serverTick = null,
        movementFrozen = null,
        finale = null,
        participant = null,
        voteGeneration = null,
      } = frame;
      const ruleIntroduction = frame.ruleIntroduction === true;
      const prevServerTick = this.serverTick;
      const prevVoteGeneration = this.voteGeneration;
      const newVoteCycle = this.source === 'telemetry'
        && this.phase === PHASES.VOTING
        && phase === PHASES.VOTING
        && (
          (voteGeneration != null && voteGeneration !== prevVoteGeneration)
          || (serverTick != null && prevServerTick != null && (serverTick - prevServerTick) > 400)
        );
      const changed = newVoteCycle
        || this.ruleIntroduction !== ruleIntroduction
        || this.stage !== stage
        || this.movementFrozen !== movementFrozen
        || this.finale !== finale
        || this.participant !== participant;
      if (phase === PHASES.WAITING && this.phase !== PHASES.WAITING) {
        this.timerSamples = [];
      }
      if (stage && (this.stage !== stage || this.round !== round || this.game !== game)) {
        pushRing(this.stageHistory, stage, HISTORY_CAP);
      }
      Object.assign(this, {
        stage, ruleIntroduction, movementFrozen, totalRounds, timerRemaining, serverTick,
        finale, participant, voteGeneration,
      });
      if (timerRemaining != null) {
        this.timerSamples.push({ game, map, phase, stage, stageIndex: this.stageHistory.length, ruleIntroduction, round, timerRemaining, serverTick, ts });
        if (this.timerSamples.length > 512) this.timerSamples.shift();
      }
      if (!changed && this.source === 'telemetry' && this.phase === phase && this.game === game
          && this.map === map && this.role === role && this.round === round && this.server === server) return null;
      const transition = {
        from: this.phase, to: phase, packet: packetName, source: 'telemetry', server,
        game, map, role, round, ts, stage, ruleIntroduction, totalRounds, timerRemaining, serverTick, movementFrozen,
        finale, participant, voteGeneration, ...(newVoteCycle ? { newVoteCycle: true } : {}),
        at: new Date().toISOString(),
      };
      if (this.round !== round) pushRing(this.roundHistory, round, HISTORY_CAP);
      Object.assign(this, { phase, game, map, role, round, server, source: 'telemetry', lastPacket: packetName });
      pushRing(this.history, transition, HISTORY_CAP);
      return transition;
    }
    if (this.source === 'telemetry') return null;
    const text = TEXT_PACKET_NAMES.has(packetName)
      ? packetText(packet.content ?? packet.text ?? packet.windowTitle ?? packet) : '';
    const round = roundOfText(text);
    if (round != null && round !== this.round) {
      this.round = round;
      pushRing(this.roundHistory, round, HISTORY_CAP);
    }
    const inferred = phaseForText(text, this.markers) || this.phaseForPacket(packetName, packet);
    const accepted = inferred && this.acceptTransition(inferred) ? inferred : null;
    const phase = accepted || this.phase;
    this.lastText = text || this.lastText;
    this.lastPacket = packetName;
    if (phase === this.phase) return null;
    if (phase === PHASES.WAITING) this.timerSamples = [];
    const transition = {
      from: this.phase,
      to: phase,
      packet: packetName,
      text: text.slice(0, 240),
      at: new Date().toISOString(),
    };
    this.phase = phase;
    pushRing(this.history, transition, HISTORY_CAP);
    return transition;
  }

  acceptTransition(next) {
    if (next === this.phase) return true;
    if (next === PHASES.WAITING) return this.phase === PHASES.UNKNOWN || this.phase === PHASES.WAITING;
    if (next === PHASES.VOTING) return this.phase === PHASES.UNKNOWN || this.phase === PHASES.WAITING || this.phase === PHASES.VOTING;
    if (next === PHASES.PREPARATION) return [PHASES.UNKNOWN, PHASES.WAITING, PHASES.VOTING, PHASES.PREPARATION, PHASES.END].includes(this.phase);
    if (next === PHASES.COUNTDOWN) return [PHASES.UNKNOWN, PHASES.WAITING, PHASES.VOTING, PHASES.PREPARATION, PHASES.COUNTDOWN, PHASES.END].includes(this.phase);
    if (next === PHASES.PROGRESS) return [PHASES.UNKNOWN, PHASES.WAITING, PHASES.VOTING, PHASES.PREPARATION, PHASES.COUNTDOWN, PHASES.PROGRESS, PHASES.END].includes(this.phase);
    return next === PHASES.END;
  }

  phaseForPacket(packetName, packet) {
    if (packetName === 'login' || packetName === 'open_window') {
      const text = packetText(packet);
      if (packetName === 'open_window' && /vote|map|投票|地图/i.test(text)) return PHASES.VOTING;
      if (packetName === 'login') return PHASES.WAITING;
    }
    return null;
  }
}

module.exports = { PHASES, DEFAULT_MARKERS, textOf, packetText, phaseForText, PhaseTracker };
