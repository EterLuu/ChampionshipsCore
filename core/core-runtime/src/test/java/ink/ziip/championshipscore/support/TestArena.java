package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;

/** Local slot for lifecycle tests that need no game-specific mechanics. */
public class TestArena extends ArenaSlot<BaseGameConfig> {
    protected TestArena(RuntimePlugin plugin, BaseGameConfig config) {
        this(plugin, GameTypeEnum.TNTRun, config);
    }

    protected TestArena(RuntimePlugin plugin, GameTypeEnum game, BaseGameConfig config) {
        super(plugin, game, config, MultiTeamMatchSession::new);
    }

    @Override
    public String getWorldName() {
        return usesTemplateWorld() ? super.getWorldName() : "world";
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return null;
    }

    @Override
    public void endGame() {
        throw new AssertionError("Unexpected game end");
    }
}
