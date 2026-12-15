package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.GamesConfig;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Competition ranks: tied players share an award and occupy their combined number of places. */
public final class RiptideRushScoring {

    private RiptideRushScoring() {}

    public static @NotNull Map<UUID, Integer> placementBonuses(
            @NotNull Collection<UUID> survivors,
            @NotNull List<? extends Collection<UUID>> eliminationGroups) {
        return placementBonuses(
                survivors,
                eliminationGroups,
                GamesConfig.defaults().riptideRush().scoring().placementBonuses());
    }

    static Map<UUID, Integer> placementBonuses(
            Collection<UUID> survivors,
            List<? extends Collection<UUID>> eliminationGroups,
            List<Integer> bonuses) {
        Map<UUID, Integer> result = new LinkedHashMap<>();
        survivors.forEach(uuid -> result.put(uuid, bonuses.getFirst()));
        int occupied = survivors.size();
        for (int index = eliminationGroups.size() - 1;
                index >= 0 && occupied < bonuses.size();
                index--) {
            Collection<UUID> group = eliminationGroups.get(index);
            int bonus = bonuses.get(occupied);
            group.forEach(uuid -> result.put(uuid, bonus));
            occupied += group.size();
        }
        return Map.copyOf(result);
    }
}
