package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Pure allocation shared by start preflight and single-instance multi-arena gameplay. */
public final class StartAllocation {
    public record Pair<T>(T first, T second) {}

    private StartAllocation() {}

    public static <T> List<Pair<T>> pair(List<T> teams) {
        if (teams.size() < 2
                || teams.size() % 2 != 0
                || new HashSet<>(teams).size() != teams.size()) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.allocation.invalid-pairs"));
        }
        List<Pair<T>> result = new ArrayList<>();
        for (int i = 0; i < teams.size(); i += 2)
            result.add(new Pair<>(teams.get(i), teams.get(i + 1)));
        return List.copyOf(result);
    }

    /** Each arena needs two seats and one opponent outside the largest team. */
    public static int contestedArenas(List<List<UUID>> teams, int available) {
        int total = teams.stream().mapToInt(List::size).sum();
        int largest = teams.stream().mapToInt(List::size).max().orElse(0);
        return Math.min(available, Math.min(total / 2, total - largest));
    }

    /**
     * Team members rotate over the selected physical indices while preserving the complete roster.
     */
    public static Map<UUID, Integer> spread(List<List<UUID>> teams, List<Integer> arenas) {
        if (arenas.isEmpty() || new HashSet<>(arenas).size() != arenas.size()) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.allocation.invalid-arenas"));
        }
        Map<UUID, Integer> result = new LinkedHashMap<>();
        int next = 0;
        for (var members : teams) {
            for (UUID id : members) {
                if (id == null || result.put(id, arenas.get(next++ % arenas.size())) != null) {
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("games.common.start.allocation.invalid-roster"));
                }
            }
        }
        return Map.copyOf(result);
    }
}
