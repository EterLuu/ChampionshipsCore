package ink.ziip.championshipscore.core.game.studio;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;

import java.util.concurrent.CompletableFuture;

/**
 * The shared sidebar can inspect the definition. Ordinary prepare writes cannot publish a clone.
 */
public record StudioWorldSandbox(
        SetupTarget source, String worldName, World.Environment environment)
        implements SetupTarget {
    public RuntimePlugin plugin() {
        return source.plugin();
    }

    public GameTypeEnum gameType() {
        return source.gameType();
    }

    public String name() {
        return source.name();
    }

    public BaseGameConfig config() {
        return source.config();
    }

    public boolean bindWorld(World world) {
        return false;
    }

    public boolean canSaveMap() {
        return false;
    }

    public CompletableFuture<Boolean> saveMap(World.Environment environment) {
        return CompletableFuture.completedFuture(false);
    }
}
