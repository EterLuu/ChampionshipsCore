package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

/**
 * Common prepare behavior for one independently editable map world. The world itself is the source
 * of truth while editing; publish snapshots it into the map store, including generated sub-arenas
 * for games whose match uses a replicated layout.
 */
public abstract class SnapshotMapPrepareFlow extends PrepareFlowDefinition {
    private final World.Environment environment;

    protected SnapshotMapPrepareFlow(@NotNull World.Environment environment) {
        this.environment = environment;
    }

    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        Location spawn = GameSpawnResolver.resolve(target.config());
        if (spawn != null) return spawn;
        World world = Bukkit.getWorld(target.worldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    @Override
    public @NotNull String editorLocationName(@NotNull SetupTarget target) {
        return GuiConfig.text("map-editor.menus.step-list.items.snapshot.title");
    }

    @Override
    public @NotNull CompletableFuture<Boolean> publish(@NotNull PrepareSession session) {
        return session.getTarget().saveMap(environment);
    }
}
