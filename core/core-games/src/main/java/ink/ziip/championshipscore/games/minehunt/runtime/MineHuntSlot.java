package ink.ziip.championshipscore.games.minehunt.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

public final class MineHuntSlot extends ArenaSlot<MineHuntConfig> {
    public MineHuntSlot(RuntimePlugin plugin, MineHuntConfig config) {
        super(
                plugin,
                GameTypeEnum.MineHunt,
                config,
                0,
                c ->
                        new SingleArenaVenue(
                                List.of(),
                                c.getSpectatorSpawnPoint(),
                                at -> c.triad() != null && c.triad().contains(at.getWorld())),
                MineHuntSession::new);
    }

    public boolean ready() {
        return getGameConfig().worlds().ready();
    }

    public String getWorldName() {
        var t = getGameConfig().triad();
        return t == null ? "minehunt" : t.overworld().getName();
    }

    public Set<String> eventWorlds() {
        var t = getGameConfig().triad();
        return t == null ? Set.of() : t.ids().keySet();
    }

    public boolean keepSpectatorAcrossReconnect() {
        return true;
    }
}
