package ink.ziip.championshipscore.core.game.setup;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

/** Read-only preview of a registered map, including remote Bingo. */
public record MapSetupTarget(
        @NotNull RuntimePlugin plugin,
        @NotNull GameTypeEnum gameType,
        @NotNull String name,
        @NotNull BaseGameConfig config,
        @NotNull ArenaSlotManager<?, ?> manager)
        implements SetupTarget {
    @Override
    public @NotNull String worldName() {
        return config.runtimeWorldName();
    }

    @Override
    public boolean canSaveMap() {
        return manager.getMapConfig(name) == config && manager.canEditMap(name);
    }

    @Override
    public @NotNull CompletableFuture<Boolean> saveMap(@NotNull World.Environment environment) {
        return CompletableFuture.completedFuture(false);
    }
}
