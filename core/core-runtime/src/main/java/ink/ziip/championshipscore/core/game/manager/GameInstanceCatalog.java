package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.function.*;

/** Read-only queries over the registered local copies and Core's remote match handles. */
final class GameInstanceCatalog {
    private GameInstanceCatalog() {}

    static List<ArenaSlot<?>> select(
            Map<GameTypeEnum, ArenaSlotManager<?, ?>> managers,
            Collection<? extends ArenaSlot<?>> remote,
            Predicate<GameTypeEnum> loaded,
            Predicate<GameTypeEnum> enabled,
            Predicate<ArenaSlot<?>> include,
            Function<ArenaSlot<?>, String> name) {
        var instances = new ArrayList<ArenaSlot<?>>();
        managers.forEach(
                (game, manager) -> {
                    if (loaded.test(game) && enabled.test(game))
                        manager.getRuntimeInstances().stream()
                                .filter(include)
                                .forEach(instances::add);
                });
        remote.stream()
                .filter(instance -> enabled.test(instance.getGameTypeEnum()))
                .filter(include)
                .forEach(instances::add);
        instances.sort(
                Comparator.comparing(ArenaSlot<?>::getGameTypeEnum)
                        .thenComparing(name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                        .thenComparing(COPY_ORDER));
        return List.copyOf(instances);
    }

    private static final Comparator<ArenaSlot<?>> COPY_ORDER =
            Comparator.comparingInt(ArenaSlot<?>::getCopyIndex)
                    .thenComparing(GameInstanceCatalog::stableInstanceKey);

    static List<ArenaSlot<?>> forMap(List<ArenaSlot<?>> source, GameTypeEnum type, String name) {
        return source.stream()
                .filter(
                        instance ->
                                instance.getGameTypeEnum() == type && mapMatches(instance, name))
                .sorted(COPY_ORDER)
                .toList();
    }

    static @NotNull String stableInstanceKey(@NotNull ArenaSlot<?> instance) {
        return instance.stableExecutionKey();
    }

    static @NotNull String canonicalMapName(@NotNull ArenaSlot<?> instance) {
        String configName = instance.getGameConfig().getConfigName();
        if (configName != null && !configName.isBlank()) return configName;
        String areaName = instance.getGameConfig().getAreaName();
        return areaName == null ? "" : areaName;
    }

    static boolean mapMatches(@NotNull ArenaSlot<?> instance, @NotNull String mapName) {
        String configName = instance.getGameConfig().getConfigName();
        String areaName = instance.getGameConfig().getAreaName();
        return configName != null && configName.equalsIgnoreCase(mapName)
                || areaName != null && areaName.equalsIgnoreCase(mapName);
    }
}
