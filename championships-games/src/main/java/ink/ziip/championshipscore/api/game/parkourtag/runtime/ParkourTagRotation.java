package ink.ziip.championshipscore.api.game.parkourtag.runtime;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** A team's pairing can move to a different copy on every round of the same event. */
public final class ParkourTagRotation {
    private final Map<UUID, Integer> turns = new HashMap<>();
    private final Map<Integer, Long> lastReveal = new HashMap<>();
    private final int limit;

    ParkourTagRotation(int limit) {
        this.limit = limit;
    }

    public static boolean covers(ChampionshipTeam team, int rounds, int limit) {
        return GameTypeEnum.coversChaserRounds(team.getMembers().size(), rounds, limit);
    }

    int remaining(UUID id) {
        return Math.max(0, limit - turns.getOrDefault(id, 0));
    }

    UUID candidate(ChampionshipTeam team, UUID requested) {
        var roster = team.getMembers();
        if (requested != null && roster.contains(requested) && remaining(requested) > 0)
            return requested;
        return roster.stream()
                .filter(id -> remaining(id) > 0)
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        MessageConfig.codeText(
                                                "parkour-tag-area.no-chaser", team.getName())));
    }

    void record(UUID id) {
        if (remaining(id) == 0) throw new IllegalStateException("Chaser quota exhausted");
        turns.merge(id, 1, Integer::sum);
    }

    boolean reveal(ChampionshipTeam team, long nowNanos) {
        var previous = lastReveal.get(team.getId());
        if (previous != null && nowNanos - previous < TimeUnit.SECONDS.toNanos(10)) return false;
        lastReveal.put(team.getId(), nowNanos);
        return true;
    }

    long revealCooldownSeconds(ChampionshipTeam team, long nowNanos) {
        var previous = lastReveal.get(team.getId());
        if (previous == null) return 0L;
        long remainingNanos = TimeUnit.SECONDS.toNanos(10) - (nowNanos - previous);
        return remainingNanos <= 0L ? 0L : (remainingNanos + 999_999_999L) / 1_000_000_000L;
    }
}
