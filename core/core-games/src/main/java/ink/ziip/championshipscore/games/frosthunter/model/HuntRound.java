package ink.ziip.championshipscore.games.frosthunter.model;

import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunter;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunterRules;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunterScoring;

import java.util.*;
import java.util.random.RandomGenerator;

/**
 * One hunt, starting at the attendance cutoff. Advance the clock before handling a tick's inputs.
 */
public final class HuntRound {
    public enum Action {
        IGNORED,
        IMMUNE,
        WRONG_TARGET,
        FROZEN,
        ILLEGAL,
        COOLDOWN,
        THAWED,
        ELIMINATED,
        WARMED,
        CHILLED
    }

    public enum Reason {
        FREEZE_KILL,
        FINISHER,
        SURVIVE,
        ACCURACY
    }

    public enum Cause {
        HEAT,
        PICK,
        MELEE,
        QUIT,
        ENVIRONMENT,
        ROUND_END
    }

    public record Award(UUID player, Reason reason, int points) {}

    public record Elimination(UUID victim, Cause cause, long tick) {}

    private static final class PlayerState {
        final int team;
        boolean alive = true;
        boolean hit;
        boolean wrong;
        long immuneUntil;
        long pickReady;
        long bowReady;
        // Twentieths of a percent, so each tick decays by exactly the configured per-second rate.
        int heat;
        UUID freezer;
        final Deque<Long> rescues = new ArrayDeque<>();
        final Deque<Long> chills = new ArrayDeque<>();

        PlayerState(int team) {
            this.team = team;
        }

        boolean frozen() {
            return heat > 0;
        }
    }

    private final FrostHunterRules rules;
    private final FrostHunterScoring scoring;
    private final Map<UUID, PlayerState> players = new LinkedHashMap<>();
    private final Map<Integer, List<UUID>> rosters = new LinkedHashMap<>();
    private final Map<Integer, Integer> living = new HashMap<>();
    private final Map<Integer, Long> wipes = new HashMap<>();
    private final Set<UUID> spentArrows = new HashSet<>();
    private final List<Award> awards = new ArrayList<>();
    private final List<Elimination> eliminations = new ArrayList<>();
    private HuntRing ring;
    private long now;
    private boolean overtime;
    private boolean settled;

    public HuntRound(
            FrostHunter settings,
            Map<Integer, ? extends Collection<UUID>> teams,
            Set<UUID> present,
            RandomGenerator random) {
        rules = settings.rules();
        scoring = settings.scoring();
        if (teams.size() < 2 || teams.size() > 16)
            throw new IllegalArgumentException("Expected 2-16 teams");
        var registered = new HashSet<UUID>();
        teams.forEach(
                (team, members) -> {
                    if (members.size() > 4)
                        throw new IllegalArgumentException("At most four players per team");
                    var roster = List.copyOf(members);
                    for (UUID player : roster) {
                        if (!registered.add(player))
                            throw new IllegalArgumentException("Duplicate player");
                        if (!present.contains(player)) continue;
                        players.put(player, new PlayerState(team));
                        living.merge(team, 1, Integer::sum);
                    }
                    if (living.containsKey(team)) rosters.put(team, roster);
                });
        ring = HuntRing.shuffled(living.keySet(), random);
    }

    public HuntRing ring() {
        return ring;
    }

    public int living(int team) {
        return living.getOrDefault(team, 0);
    }

    public List<UUID> roster(int team) {
        return rosters.getOrDefault(team, List.of());
    }

    public boolean alive(UUID player) {
        var state = players.get(player);
        return state != null && state.alive;
    }

    public boolean frozen(UUID player) {
        return alive(player) && players.get(player).frozen();
    }

    public double heat(UUID player) {
        return frozen(player) ? players.get(player).heat / 20.0 : 0;
    }

    public boolean immune(UUID player) {
        return alive(player) && now < players.get(player).immuneUntil;
    }

    public boolean canAct(UUID player) {
        return !settled && alive(player) && !frozen(player);
    }

    public long pickCooldown(UUID player) {
        return alive(player) ? Math.max(0, players.get(player).pickReady - now) : 0;
    }

    /** Check on release. An arrow already in flight still resolves its first collision. */
    public boolean canShoot(UUID player) {
        return canAct(player) && bowCooldown(player) == 0;
    }

    public long bowCooldown(UUID player) {
        return alive(player) ? Math.max(0, players.get(player).bowReady - now) : 0;
    }

    public void beginOvertime() {
        overtime = true;
    }

    public List<Award> drainAwards() {
        var result = List.copyOf(awards);
        awards.clear();
        return result;
    }

    public List<Elimination> drainEliminations() {
        var result = List.copyOf(eliminations);
        eliminations.clear();
        return result;
    }

    public void advanceTo(long tick) {
        if (tick < now) throw new IllegalArgumentException("Clock moved backwards");
        if (tick == now || settled) return;
        int decay = rules.heatDecayPerSecond();
        for (var entry : players.entrySet()) {
            var state = entry.getValue();
            if (!state.frozen()) continue;
            long untilZero = Math.ceilDiv(state.heat, decay);
            if (tick - now >= untilZero)
                eliminate(entry.getKey(), Cause.HEAT, null, now + untilZero);
            else state.heat -= (int) ((tick - now) * decay);
        }
        now = tick;
    }

    /** Record the first collision even for a miss. Pass a null victim for terrain. */
    public Action arrowHit(UUID arrow, UUID shooter, UUID victim) {
        if (settled || !spentArrows.add(Objects.requireNonNull(arrow)) || !alive(victim))
            return Action.IGNORED;
        if (immune(victim)) return Action.IMMUNE;
        if (victim.equals(shooter) || !canAct(shooter)) return Action.IGNORED;
        var attacker = players.get(shooter);
        var target = players.get(victim);
        if (attacker.team == target.team) return Action.IGNORED;
        if (!ring.opponents(attacker.team, target.team)) {
            attacker.wrong = true;
            attacker.bowReady = now + 20L * rules.wrongTargetCooldownSeconds();
            return Action.WRONG_TARGET;
        }
        if (target.frozen()) return Action.IGNORED;
        attacker.hit = true;
        return freeze(target, shooter);
    }

    public Action coldFreeze(UUID victim) {
        if (!canAct(victim)) return Action.IGNORED;
        if (immune(victim)) return Action.IMMUNE;
        return freeze(players.get(victim), null);
    }

    private Action freeze(PlayerState state, UUID shooter) {
        state.freezer = shooter;
        state.heat = rules.initialHeat() * 20;
        return Action.FROZEN;
    }

    private Action thaw(PlayerState target) {
        target.freezer = null;
        target.heat = 0;
        target.immuneUntil = now + 20L * rules.thawImmunitySeconds();
        return Action.THAWED;
    }

    public Action pick(UUID actor, UUID victim) {
        if (overtime || !canAct(actor)) return Action.IGNORED;
        if (pickCooldown(actor) > 0) return Action.COOLDOWN;
        if (!frozen(victim)) return Action.ILLEGAL;
        var user = players.get(actor);
        var target = players.get(victim);
        if (user.team != target.team && !ring.opponents(user.team, target.team))
            return Action.ILLEGAL;
        user.pickReady = now + 20L * rules.icePickCooldownSeconds();
        if (user.team == target.team) return thaw(target);
        return eliminate(victim, Cause.PICK, actor, now);
    }

    public Action melee(UUID actor, UUID victim) {
        if (!canAct(actor) || !frozen(victim)) return Action.IGNORED;
        var user = players.get(actor);
        var target = players.get(victim);
        boolean rescue = user.team == target.team;
        if (!rescue && !ring.opponents(user.team, target.team)) return Action.ILLEGAL;
        int amount = rescue ? rules.meleeRescueHeat() : rules.meleeChillHeat();
        if (amount == 0) return Action.IGNORED;
        Deque<Long> history = rescue ? user.rescues : user.chills;
        while (!history.isEmpty() && history.getFirst() <= now - 20) history.removeFirst();
        if (history.size() >= (rescue ? 7 : 8)) return Action.COOLDOWN;
        history.addLast(now);
        if (rescue) {
            target.heat += 20 * amount;
            return target.heat >= 2000 ? thaw(target) : Action.WARMED;
        }
        if (target.heat <= 20 * amount) return eliminate(victim, Cause.MELEE, actor, now);
        target.heat -= 20 * amount;
        return Action.CHILLED;
    }

    public Action quit(UUID victim) {
        return eliminate(victim, Cause.QUIT, null, now);
    }

    public Action environment(UUID victim) {
        return eliminate(victim, Cause.ENVIRONMENT, null, now);
    }

    private Action eliminate(UUID victim, Cause cause, UUID finisher, long tick) {
        if (settled || !alive(victim)) return Action.IGNORED;
        var state = players.get(victim);
        if (state.freezer != null) award(state.freezer, Reason.FREEZE_KILL, scoring.freezeKill());
        if (finisher != null) award(finisher, Reason.FINISHER, scoring.finisher());
        state.alive = false;
        state.freezer = null;
        state.heat = 0;
        eliminations.add(new Elimination(victim, cause, tick));
        // A skipped update can expire several teammates in a different order from their deadlines.
        wipes.merge(state.team, tick, Math::max);
        if (living.merge(state.team, -1, Integer::sum) == 0)
            ring = ring.without(Set.of(state.team));
        return Action.ELIMINATED;
    }

    private void award(UUID player, Reason reason, int points) {
        if (points > 0) awards.add(new Award(player, reason, points));
    }

    /** One-shot settlement. The caller uses each team total with its full match roster. */
    public List<Placements.Placement> settle() {
        if (settled) return List.of();
        players.forEach(
                (id, state) -> {
                    if (state.frozen()) eliminate(id, Cause.ROUND_END, null, now);
                });
        players.forEach(
                (id, state) -> {
                    if (state.alive) award(id, Reason.SURVIVE, scoring.survive());
                    if (state.hit && !state.wrong) award(id, Reason.ACCURACY, scoring.accuracy());
                });
        var results =
                rosters.keySet().stream()
                        .map(
                                team ->
                                        new Placements.Result(
                                                team,
                                                living(team),
                                                living(team) > 0 ? -1 : wipes.get(team)))
                        .toList();
        settled = true;
        return Placements.rank(results, scoring.placementTeamTotals());
    }
}
