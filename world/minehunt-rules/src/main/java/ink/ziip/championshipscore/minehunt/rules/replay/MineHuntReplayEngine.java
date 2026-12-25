package ink.ziip.championshipscore.minehunt.rules.replay;

import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.MineHuntWinReason;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement.Elimination;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement.Stats;

import java.util.*;

/** Serializes observations from region threads. The first terminal transition seals the match. */
public final class MineHuntReplayEngine {
    private final Set<UUID> runners;
    private final Set<UUID> hunters;
    private final Map<UUID, Stats> stats = new HashMap<>();
    private MineHuntSettlement result;
    private boolean stopped;

    /** Linearize a normal stop with the last region observation. */
    public synchronized Optional<MineHuntSettlement> stop() {
        stopped = true;
        return Optional.ofNullable(result);
    }

    public MineHuntReplayEngine(Set<UUID> runners, Set<UUID> hunters) {
        if (runners.isEmpty() || hunters.isEmpty() || !Collections.disjoint(runners, hunters))
            throw new IllegalArgumentException("Need two disjoint factions");
        this.runners = new HashSet<>(runners);
        this.hunters = new HashSet<>(hunters);
        for (var id : runners)
            stats.put(
                    Objects.requireNonNull(id),
                    new Stats(MineHuntRole.RUNNER, 0, 0, Elimination.NONE, null));
        for (var id : hunters)
            stats.put(
                    Objects.requireNonNull(id),
                    new Stats(MineHuntRole.HUNTER, 0, 0, Elimination.NONE, null));
    }

    public synchronized Set<UUID> livingRunners() {
        return Set.copyOf(runners);
    }

    public synchronized Set<UUID> livingHunters() {
        return Set.copyOf(hunters);
    }

    public synchronized boolean alive(UUID id) {
        return runners.contains(id) || hunters.contains(id);
    }

    public synchronized Optional<MineHuntSettlement> settlement() {
        return Optional.ofNullable(result);
    }

    public synchronized Optional<MineHuntSettlement> death(
            UUID victim, UUID killer, long elapsedMillis) {
        if (stopped || result != null || !alive(victim)) return Optional.empty();
        validateTime(elapsedMillis);
        if (hunters.contains(victim)) {
            if (runners.contains(killer)) {
                var prior = stats.get(killer);
                stats.put(
                        killer,
                        new Stats(
                                MineHuntRole.RUNNER,
                                0,
                                Math.incrementExact(prior.runnerKills()),
                                Elimination.NONE,
                                null));
            }
            return Optional.empty();
        }
        if (!hunters.contains(killer))
            return eliminate(victim, Elimination.ENVIRONMENT, null, elapsedMillis);
        var prior = stats.get(killer);
        stats.put(
                killer,
                new Stats(
                        MineHuntRole.HUNTER,
                        Math.incrementExact(prior.hunterEliminations()),
                        0,
                        Elimination.NONE,
                        null));
        return eliminate(victim, Elimination.HUNTER, killer, elapsedMillis);
    }

    public synchronized Optional<MineHuntSettlement> disconnectTimeout(
            UUID id, long elapsedMillis) {
        if (stopped || result != null || !alive(id)) return Optional.empty();
        validateTime(elapsedMillis);
        return eliminate(id, Elimination.DISCONNECT_TIMEOUT, null, elapsedMillis);
    }

    public synchronized Optional<MineHuntSettlement> forfeit(UUID id, long elapsedMillis) {
        if (stopped || result != null || !alive(id)) return Optional.empty();
        validateTime(elapsedMillis);
        return eliminate(id, Elimination.FORFEIT, null, elapsedMillis);
    }

    private Optional<MineHuntSettlement> eliminate(
            UUID id, Elimination reason, UUID killer, long elapsedMillis) {
        var prior = stats.get(id);
        stats.put(
                id,
                new Stats(
                        prior.role(),
                        prior.hunterEliminations(),
                        prior.runnerKills(),
                        reason,
                        killer));
        runners.remove(id);
        hunters.remove(id);
        if (runners.isEmpty())
            return finish(MineHuntRole.HUNTER, MineHuntWinReason.RUNNERS_ELIMINATED, elapsedMillis);
        if (hunters.isEmpty())
            return finish(MineHuntRole.RUNNER, MineHuntWinReason.HUNTERS_FORFEITED, elapsedMillis);
        return Optional.empty();
    }

    public synchronized Optional<MineHuntSettlement> dragonSlain(long elapsedMillis) {
        if (stopped || result != null) return Optional.empty();
        validateTime(elapsedMillis);
        return finish(MineHuntRole.RUNNER, MineHuntWinReason.DRAGON_SLAIN, elapsedMillis);
    }

    private static void validateTime(long time) {
        if (time < 0) throw new IllegalArgumentException("Negative elapsed time");
    }

    private Optional<MineHuntSettlement> finish(
            MineHuntRole winner, MineHuntWinReason reason, long elapsedMillis) {
        result = new MineHuntSettlement(winner, reason, elapsedMillis, stats);
        return Optional.of(result);
    }
}
