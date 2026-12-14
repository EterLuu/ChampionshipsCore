package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.paired.BasePairedGameInstance;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Constructor-free arena double for the shared lifecycle; no game hooks. */
public class TestPairedArena extends BasePairedGameInstance {
    protected TestPairedArena(RuntimePlugin plugin, BaseGameConfig config) {
        super(plugin, null, null, config);
    }

    @Override
    public BaseGameConfig getGameConfig() {
        return gameConfig;
    }

    @Override
    public BaseListener getGameHandler() {
        return gameHandler;
    }

    @Override
    public String getWorldName() {
        return "world";
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return null;
    }

    @Override
    public void endGame() {
        throw new AssertionError("Unexpected game end");
    }

    @Override
    public void resetArea() {}

    @Override
    protected void startFormalPreparation() {}

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {}

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {}

    @Override
    public void handlePlayerJoin(Player player) {}
}
