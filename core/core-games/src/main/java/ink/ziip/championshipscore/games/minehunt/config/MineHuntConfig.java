package ink.ziip.championshipscore.games.minehunt.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.WorldGameConfig;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public final class MineHuntConfig extends WorldGameConfig {
    public MineHuntConfig(RuntimePlugin plugin, ManagedWorldSlot worlds) {
        super(plugin, "minehunt", worlds);
    }

    public GameTypeEnum gameType() {
        return GameTypeEnum.MineHunt;
    }

    public WorldBorderSpec worldBorder() {
        return games().mineHunt().borders();
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        var rules = games().entry(gameType()).daily().rules();
        return new FormalCapacity(
                rules.teams(),
                rules.teamSize(),
                rules.maxPlayers(),
                "games.MineHunt.daily.teams/max-players");
    }
}
