package ink.ziip.championshipscore.spi;

import ink.ziip.championshipscore.spi.test.TestSessionManager;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.UUID;

/** Host contract shared with Bukkit plugins that participate in login. */
public abstract class CorePlugin extends JavaPlugin {
    public abstract boolean isLoaded();

    public abstract boolean isBootstrapReady();

    public abstract long getBootstrapGeneration();

    public abstract Path getFolder();

    public abstract TestSessionManager getTestSessionManager();

    public abstract void onTestLoginConfirmed(Player player);

    public void onFormalBotPreJoin(UUID playerId, String username) {}

    public void onFormalBotLoginConfirmed(Player player) {}

    public boolean isFormalBot(UUID playerId) {
        return false;
    }

    public long formalBotSessionGeneration(UUID playerId) {
        return 0L;
    }

    public void registerBotAccountLookup(java.util.function.Predicate<String> usernameIsBot) {}

    public boolean isKnownBotUsername(String username) {
        return false;
    }
}
