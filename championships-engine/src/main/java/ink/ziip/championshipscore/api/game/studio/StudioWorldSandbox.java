package ink.ziip.championshipscore.api.game.studio;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.setup.SetupTarget;

import org.bukkit.World;

import java.util.concurrent.CompletableFuture;

/**
 * The shared sidebar can inspect the definition. Ordinary prepare writes cannot publish a clone.
 */
public record StudioWorldSandbox(
        SetupTarget source, String worldName, World.Environment environment)
        implements SetupTarget {
    public CorePlugin plugin() {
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
