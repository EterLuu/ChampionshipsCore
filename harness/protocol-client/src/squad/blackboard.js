const { textOf } = require('../phase');

const SPECTATOR_GAMEMODE = 3;

function normalizeTeamMode(mode) {
  if (typeof mode === 'number') return ['add', 'remove', 'change', 'join', 'leave'][mode] || null;
  if (typeof mode === 'string') return mode.toLowerCase();
  return null;
}

// Tracks live player identities, gamemodes and scoreboard teams from vanilla
// protocol packets so bots never target teammates, spectators, or protected foes.
class TeamTracker {
  constructor(selfName = null, selfUuid = null) {
    this.selfName = selfName;
    this.selfUuid = selfUuid;
    this.playersByUuid = new Map(); // uuid -> { name, gamemode }
    this.uuidByName = new Map();    // lowercase name -> uuid
    this.teams = new Map();         // teamName -> { members: Set<string>, color, prefix, nameTagVisibility }
    this.playerTeam = new Map();    // lowercase username -> teamName
  }

  setSelf(name, uuid) {
    if (name) this.selfName = name;
    if (uuid) this.selfUuid = String(uuid).toLowerCase();
  }

  reset() {
    this.playersByUuid.clear();
    this.uuidByName.clear();
    this.teams.clear();
    this.playerTeam.clear();
  }

  onPlayerInfo(packet) {
    const action = packet?.action || {};
    const rows = Array.isArray(packet?.data) ? packet.data : [];
    for (const row of rows) {
      if (!row?.uuid) continue;
      const uuid = String(row.uuid).toLowerCase();
      const entry = this.playersByUuid.get(uuid) || { uuid, name: null, gamemode: null };
      if (action.add_player && row.player?.name) {
        entry.name = row.player.name;
        this.uuidByName.set(entry.name.toLowerCase(), uuid);
      }
      if (action.update_game_mode && Number.isInteger(row.gamemode)) {
        entry.gamemode = row.gamemode;
      }
      this.playersByUuid.set(uuid, entry);
    }
  }

  onPlayerRemove(packet) {
    const uuids = Array.isArray(packet?.players) ? packet.players : [];
    for (const raw of uuids) {
      const uuid = String(raw).toLowerCase();
      const entry = this.playersByUuid.get(uuid);
      if (entry?.name) this.uuidByName.delete(entry.name.toLowerCase());
      this.playersByUuid.delete(uuid);
    }
  }

  onTeamPacket(packet) {
    const teamName = packet?.team ?? packet?.name;
    if (typeof teamName !== 'string' || !teamName) return;
    const mode = normalizeTeamMode(packet.mode ?? packet.action);
    if (mode === 'remove') {
      const old = this.teams.get(teamName);
      if (old) {
        for (const member of old.members) {
          if (this.playerTeam.get(member) === teamName) this.playerTeam.delete(member);
        }
        this.teams.delete(teamName);
      }
      return;
    }
    let entry = this.teams.get(teamName);
    if (!entry) {
      entry = { members: new Set(), color: null, prefix: '', nameTagVisibility: 'always' };
      this.teams.set(teamName, entry);
    }
    if (mode === 'add' || mode === 'change') {
      if (packet.formatting != null) entry.color = packet.formatting;
      if (packet.prefix != null) entry.prefix = textOf(packet.prefix).join('').trim();
      if (packet.name != null) entry.displayName = textOf(packet.name).join('').trim();
      if (packet.nameTagVisibility != null) entry.nameTagVisibility = packet.nameTagVisibility;
    }
    const members = Array.isArray(packet.players) ? packet.players : [];
    if (mode === 'add' || mode === 'join') {
      for (const member of members) {
        if (typeof member !== 'string') continue;
        const lower = member.toLowerCase();
        const prev = this.playerTeam.get(lower);
        if (prev && prev !== teamName) this.teams.get(prev)?.members.delete(lower);
        entry.members.add(lower);
        this.playerTeam.set(lower, teamName);
      }
    } else if (mode === 'leave') {
      for (const member of members) {
        if (typeof member !== 'string') continue;
        const lower = member.toLowerCase();
        entry.members.delete(lower);
        if (this.playerTeam.get(lower) === teamName) this.playerTeam.delete(lower);
      }
    }
  }

  ownTeam() {
    if (!this.selfName) return null;
    return this.playerTeam.get(this.selfName.toLowerCase()) || null;
  }

  teamFor(entity) {
    const name = this.playerInfoFor(entity)?.name;
    return name ? this.playerTeam.get(name.toLowerCase()) : null;
  }

  entityUuid(entity) {
    const raw = entity?.objectUUID ?? entity?.playerUUID ?? entity?.uuid;
    return raw ? String(raw).toLowerCase() : null;
  }

  playerInfoFor(entity) {
    const uuid = this.entityUuid(entity);
    if (uuid && this.playersByUuid.has(uuid)) return this.playersByUuid.get(uuid);
    if (entity?.username) {
      const mapped = this.uuidByName.get(entity.username.toLowerCase());
      if (mapped) return this.playersByUuid.get(mapped) || { name: entity.username, gamemode: null };
      return { name: entity.username, gamemode: null };
    }
    return null;
  }

  classifyEntity(selfState, entity) {
    if (!entity) return 'NEUTRAL';
    if (entity.entityId === selfState.entityId) return 'SELF';
    const type = String(entity.type ?? entity.entityType ?? '').toLowerCase();
    if (type === 'mannequin') return 'DECOY';
    if (type !== 'player') return 'NEUTRAL';

    const info = this.playerInfoFor(entity);
    if (info?.gamemode === SPECTATOR_GAMEMODE) return 'SPECTATOR';

    const myTeam = this.ownTeam();
    const otherTeam = info?.name ? this.playerTeam.get(info.name.toLowerCase()) : null;
    if (myTeam && otherTeam) {
      // Ignore temporary AceRace collision-only teams if needed? In AceRace teams are per-color too,
      // and there is no PvP there anyway. Scoreboard team match is authoritative.
      return myTeam === otherTeam ? 'ALLY' : 'ENEMY';
    }
    // Fallback to dyed armor color when scoreboard team info is not present (e.g. unit fixtures).
    if (selfState.legColor != null && entity.legColor != null) {
      return selfState.legColor === entity.legColor ? 'ALLY' : 'ENEMY';
    }
    if (selfState.helmetColor != null && entity.helmetColor != null) {
      return selfState.helmetColor === entity.helmetColor ? 'ALLY' : 'ENEMY';
    }
    // Check squad roster usernames when running in a known pure-bot squad.
    if (selfState.squadMembers && info?.name && selfState.squadMembers.has(info.name.toLowerCase())) {
      return 'ALLY';
    }
    return 'ENEMY';
  }

  isAttackable(selfState, entity, game = '') {
    if (!entity || entity.dead) return false;
    const kind = this.classifyEntity(selfState, entity);
    if (kind !== 'ENEMY') return false;
    const flags = entity.flags || 0;
    const g = String(game || '').toLowerCase();
    // LaserBox: diamond_chestplate indicates 80-tick spawn invulnerability.
    if (g === 'laserbox' && entity.chestplate === 'diamond_chestplate') return false;
    if (g === 'frosthunter' && (flags & 0x01)) return false; // Visible thaw immunity.
    // Frostbite Showdown: burning (flag bit 0) = 3s heat immunity; ice helmet = already doomed.
    if (g === 'frostbite-showdown') {
      if ((flags & 0x01) !== 0) return false;
      if (entity.helmet === 'ice') return false;
    }
    // Invisible non-glowing players cannot be legitimately targeted by sight.
    if ((flags & 0x20) !== 0 && (flags & 0x40) === 0) return false;
    return true;
  }
}

// Zero-IPC intra-team coordination blackboard shared ONLY among teammates of one
// pure-bot squad inside the same Node worker process.
class SquadBlackboard {
  constructor(scopeKey, clock = null) {
    this.clock = clock;
    this.scopeKey = String(scopeKey || 'local:default');
    this.members = new Map();     // botId -> { name, seat, alive, role, position, hp, updatedTick }
    this.claims = new Map();      // resourceKey -> { owner, expiresTick }
    this.engagements = new Map(); // botId -> { targetId, expiresTick }
    this.callouts = new Map();    // channel -> Map<key, { value, author, expiresTick }>
  }

  registerMember(botId, info) {
    this.members.set(botId, {
      botId,
      name: info.name || String(botId),
      seat: Number.isInteger(info.seat) ? info.seat : this.members.size,
      alive: info.alive !== false,
      spectator: info.spectator === true,
      position: info.position || null,
      hp: info.hp ?? 20,
      updatedTick: info.tick ?? 0,
    });
  }

  updateMember(botId, patch) {
    const existing = this.members.get(botId);
    if (!existing) {
      this.registerMember(botId, patch);
      return;
    }
    if (patch.alive === false || (!existing.spectator && patch.spectator)) {
      this.releaseAll(botId);
    }
    Object.assign(existing, patch);
    if (patch.tick != null) existing.updatedTick = this.clock?.() ?? patch.tick;
  }

  removeMember(botId) {
    this.members.delete(botId);
    this.releaseAll(botId);
  }

  memberNames() {
    const set = new Set();
    for (const m of this.members.values()) {
      if (m.name) set.add(m.name.toLowerCase());
    }
    return set;
  }

  // Dynamic active role index 0..K-1 among currently active non-spectator teammates.
  // Automatically rebalances when a squad member is eliminated or disconnects.
  activeRoleIndex(botId) {
    const active = [...this.members.values()]
      .filter(m => m.alive && !m.spectator)
      .sort((a, b) => a.seat - b.seat);
    const idx = active.findIndex(m => m.botId === botId);
    if (idx >= 0) return { role: idx, activeCount: active.length };
    const self = this.members.get(botId);
    return { role: (self?.seat ?? 0) % 4, activeCount: Math.max(1, active.length) };
  }

  claim(key, botId, ttlTicks = 40, tick = 0) {
    tick = this.clock?.() ?? tick;
    const existing = this.claims.get(key);
    if (existing && existing.expiresTick > tick && existing.owner !== botId) return false;
    this.claims.set(key, { owner: botId, expiresTick: tick + ttlTicks });
    return true;
  }

  ownerOf(key, tick = 0) {
    tick = this.clock?.() ?? tick;
    const existing = this.claims.get(key);
    if (!existing || existing.expiresTick <= tick) {
      this.claims.delete(key);
      return null;
    }
    return existing.owner;
  }

  releaseClaim(key, botId) {
    const existing = this.claims.get(key);
    if (existing && existing.owner === botId) this.claims.delete(key);
  }

  releaseAll(botId) {
    for (const [key, entry] of this.claims) {
      if (entry.owner === botId) this.claims.delete(key);
    }
    this.engagements.delete(botId);
  }

  reportEngagement(botId, targetId, tick = 0, ttlTicks = 30) {
    tick = this.clock?.() ?? tick;
    if (targetId == null) {
      this.engagements.delete(botId);
      return;
    }
    this.engagements.set(botId, { targetId, expiresTick: tick + ttlTicks });
  }

  attackersOn(targetId, excludeBotId, tick = 0) {
    tick = this.clock?.() ?? tick;
    let count = 0;
    for (const [botId, entry] of this.engagements) {
      if (entry.expiresTick <= tick) {
        this.engagements.delete(botId);
        continue;
      }
      if (botId !== excludeBotId && entry.targetId === targetId) count += 1;
    }
    return count;
  }

  // Focus-fire utility score: encourages crisp 2v1 focus fire without 4-bot clumping.
  scoreEnemy(selfPos, entity, botId, tick = 0, objectivePos = null) {
    const dist = Math.hypot(entity.x - selfPos.x, entity.y - selfPos.y, entity.z - selfPos.z);
    let score = Math.max(0, 32 - dist);
    const alliesFocusing = this.attackersOn(entity.entityId, botId, tick);
    if (alliesFocusing === 1) score += 8;
    else if (alliesFocusing >= 2) score -= 10;
    if (objectivePos) {
      const objDist = Math.hypot(entity.x - objectivePos.x, entity.z - objectivePos.z);
      if (objDist <= 10) score += 10 - objDist * 0.5;
    }
    return score;
  }

  // Computes a lateral offset if a teammate stands near the line of fire to `target`.
  lineOfFireRepulsion(botId, selfPos, targetPos) {
    const dx = targetPos.x - selfPos.x;
    const dz = targetPos.z - selfPos.z;
    const len = Math.hypot(dx, dz);
    if (len < 1.5) return null;
    const ux = dx / len, uz = dz / len;
    // Perpendicular left vector (-uz, ux).
    let lateral = 0;
    for (const member of this.members.values()) {
      if (member.botId === botId || !member.alive || member.spectator || !member.position) continue;
      const rx = member.position.x - selfPos.x;
      const rz = member.position.z - selfPos.z;
      const proj = rx * ux + rz * uz;
      if (proj <= 0.5 || proj >= len - 0.5) continue;
      const perp = rx * (-uz) + rz * ux;
      if (Math.abs(perp) < 1.35) {
        lateral += perp >= 0 ? -1.8 : 1.8;
      }
    }
    if (!lateral) return null;
    return { x: selfPos.x + (-uz) * lateral, y: selfPos.y, z: selfPos.z + ux * lateral };
  }

  publishCallout(channel, key, value, author, tick = 0, ttlTicks = 120) {
    tick = this.clock?.() ?? tick;
    let bucket = this.callouts.get(channel);
    if (!bucket) this.callouts.set(channel, bucket = new Map());
    bucket.set(key, { value, author, tick, expiresTick: tick + ttlTicks });
  }

  getCallout(channel, key, tick = 0) {
    tick = this.clock?.() ?? tick;
    const bucket = this.callouts.get(channel);
    const entry = bucket?.get(key);
    if (!entry) return null;
    if (entry.expiresTick <= tick) {
      bucket.delete(key);
      return null;
    }
    return entry.value;
  }

  getCallouts(channel, tick = 0) {
    tick = this.clock?.() ?? tick;
    const bucket = this.callouts.get(channel);
    if (!bucket) return new Map();
    const active = new Map();
    for (const [key, entry] of bucket) {
      if (entry.expiresTick <= tick) bucket.delete(key);
      else active.set(key, entry);
    }
    return active;
  }

  clearCallouts(channel) {
    if (channel) this.callouts.delete(channel);
    else this.callouts.clear();
  }

  observeStage(botId, transition) {
    const member = this.members.get(botId);
    if (!member) return;
    if (transition.to === 'END' || transition.to === 'WAITING' || transition.to === 'VOTING') {
      if (member.preparation === this.preparation) member.finished = true;
      return;
    }
    if (transition.to !== 'PREPARATION') return;
    const key = JSON.stringify([transition.game, transition.map, transition.round]);
    // A returning member can start another match on the very same map.
    // Track visited stages so a delayed LOADING frame cannot roll back a
    // teammate that has already entered PREPARATION.
    if (this.preparation?.key !== key || (member.finished && member.preparation === this.preparation)) {
      this.preparation = { key, stages: new Set() };
    }
    const stage = transition.stage ?? transition.to;
    if (!this.preparation.stages.has(stage)) {
      this.preparation.stages.add(stage);
      this.resetMatchState();
    }
    member.preparation = this.preparation;
    member.finished = false;
  }

  resetMatchState() {
    this.claims.clear();
    this.engagements.clear();
    this.callouts.clear();
  }
}

class SquadRegistry {
  constructor() {
    this.boards = new Map();
  }

  forScope(scopeKey) {
    const key = String(scopeKey || 'local:default');
    let board = this.boards.get(key);
    if (!board) {
      board = new SquadBlackboard(key);
      this.boards.set(key, board);
    }
    return board;
  }
}

module.exports = { TeamTracker, SquadBlackboard, SquadRegistry, normalizeTeamMode };
