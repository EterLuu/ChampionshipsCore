package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Resolves formal-event map registration names from the single CCConfig contract. */
public final class FormalEventMapResolver {
    private FormalEventMapResolver() {}

    public static @NotNull List<String> maps(
            @NotNull ChampionshipsCore plugin, @NotNull GameTypeEnum game) {
        if (plugin.getScheduleManager() != null
                && plugin.getScheduleManager().selectedMap(game) != null) {
            return List.of(plugin.getScheduleManager().selectedMap(game));
        }
        List<String> configured =
                plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
        if (!configured.isEmpty())
            return configured.stream().map(name -> canonicalName(plugin, game, name)).toList();

        return selectableMaps(plugin, game).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** Registered maps that an administrator can explicitly select for this formal event. */
    public static List<String> selectableMaps(ChampionshipsCore plugin, GameTypeEnum game) {
        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) return List.of();
        var registered = manager.getAreaNameList();
        if (game != GameTypeEnum.HotyCodyDusky) return registered;
        var pool = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
        return registered.stream()
                .filter(name -> pool.stream().anyMatch(name::equalsIgnoreCase))
                .toList();
    }

    public static String map(
            @NotNull ChampionshipsCore plugin, @NotNull GameTypeEnum game, int round) {
        if (round >= 1
                && plugin.getScheduleManager() != null
                && plugin.getScheduleManager().selectedMap(game) != null)
            return plugin.getScheduleManager().selectedMap(game);
        List<String> maps = maps(plugin, game);
        return round < 1 || round > maps.size() ? null : maps.get(round - 1);
    }

    /** Snapshots a map sequence in configured order, repeating it as needed for fixed rounds. */
    public static @NotNull List<String> cycle(@NotNull List<String> maps, int rounds) {
        if (maps.isEmpty()) return List.of();
        return IntStream.range(0, rounds).mapToObj(index -> maps.get(index % maps.size())).toList();
    }

    private static String canonicalName(
            @NotNull ChampionshipsCore plugin,
            @NotNull GameTypeEnum game,
            @NotNull String configured) {
        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null || manager.getArea(configured) != null) return configured;
        return manager.getAreaNameList().stream()
                .filter(name -> name.equalsIgnoreCase(configured))
                .min(Comparator.comparing(String::toString))
                .orElse(configured);
    }
}
