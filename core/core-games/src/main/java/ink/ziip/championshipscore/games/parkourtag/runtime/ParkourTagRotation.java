package ink.ziip.championshipscore.games.parkourtag.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A team's pairing can move to a different copy on every round of the same event. */
public final class ParkourTagRotation {
    private static final long REVEAL_TICKS = 200L;
    private final Map<UUID, Integer> turns = new HashMap<>();
    private final Map<Integer, Long> lastReveal = new HashMap<>();
    private final int limit;
    private final Map<UUID, Integer> limits = new HashMap<>();

    static int effectiveLimit(int members, int rounds, int configured) {
        return Math.max(configured, Math.ceilDiv(rounds, Math.max(1, members)));
    }

    void configure(ChampionshipTeam team, int rounds) {
        int quota = effectiveLimit(team.getMembers().size(), rounds, limit);
        team.getMembers().forEach(id -> limits.put(id, quota));
    }

    ParkourTagRotation(int limit) {
        this.limit = limit;
    }

    public static boolean covers(ChampionshipTeam team, int rounds, int limit) {
        return GameTypeEnum.coversChaserRounds(
                team.getMembers().size(),
                rounds,
                effectiveLimit(team.getMembers().size(), rounds, limit));
    }

    int remaining(UUID id) {
        return Math.max(0, limits.getOrDefault(id, limit) - turns.getOrDefault(id, 0));
    }

    UUID candidate(ChampionshipTeam team, UUID requested) {
        return candidate(team, requested, team.getMembers(), false);
    }

    UUID candidate(
            ChampionshipTeam team, UUID requested, Set<UUID> present, boolean allowFallback) {
        var roster = present.isEmpty() ? team.getMembers() : present;
        // Only available teammates can take a turn. A disconnect must not strand the cage.
        if (allowFallback && roster.stream().noneMatch(id -> remaining(id) > 0)) {
            var id =
                    roster.stream()
                            .min(
                                    Comparator.<UUID>comparingInt(i -> turns.getOrDefault(i, 0))
                                            .thenComparing(Comparator.naturalOrder()))
                            .orElseThrow();
            limits.put(id, turns.getOrDefault(id, 0) + 1);
        }
        if (requested != null && roster.contains(requested) && remaining(requested) > 0)
            return requested;
        return roster.stream()
                .filter(id -> remaining(id) > 0)
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        MessageConfig.codeText(
                                                "games.ParkourTag.no-chaser", team.getName())));
    }

    void record(UUID id) {
        if (remaining(id) == 0) throw new IllegalStateException("Chaser quota exhausted");
        turns.merge(id, 1, Integer::sum);
    }

    boolean reveal(ChampionshipTeam team, long nowTick) {
        var previous = lastReveal.get(team.getId());
        if (previous != null && nowTick - previous < REVEAL_TICKS) return false;
        lastReveal.put(team.getId(), nowTick);
        return true;
    }

    long revealCooldownSeconds(ChampionshipTeam team, long nowTick) {
        var previous = lastReveal.get(team.getId());
        if (previous == null) return 0L;
        long remainingTicks = REVEAL_TICKS - (nowTick - previous);
        return Math.ceilDiv(Math.max(0L, remainingTicks), 20L);
    }
}
