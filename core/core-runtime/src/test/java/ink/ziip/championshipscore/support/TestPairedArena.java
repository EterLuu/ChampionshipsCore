package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;

/** Paired slot for lifecycle tests that need no game-specific mechanics. */
public class TestPairedArena extends ArenaSlot<BaseGameConfig> {
    protected TestPairedArena(RuntimePlugin plugin, BaseGameConfig config) {
        this(plugin, GameTypeEnum.ParkourTag, config);
    }

    protected TestPairedArena(RuntimePlugin plugin, GameTypeEnum game, BaseGameConfig config) {
        super(plugin, game, config, PairedMatchSession::new);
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
