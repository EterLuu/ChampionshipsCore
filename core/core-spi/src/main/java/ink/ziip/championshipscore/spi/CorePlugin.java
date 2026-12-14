package ink.ziip.championshipscore.spi;

import ink.ziip.championshipscore.spi.test.TestSessionManager;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;

/** Host contract shared with Bukkit plugins that participate in login. */
public abstract class CorePlugin extends JavaPlugin {
    public abstract boolean isLoaded();

    public abstract boolean isBootstrapReady();

    public abstract long getBootstrapGeneration();

    public abstract Path getFolder();

    public abstract TestSessionManager getTestSessionManager();

    public abstract void onTestLoginConfirmed(Player player);
}
