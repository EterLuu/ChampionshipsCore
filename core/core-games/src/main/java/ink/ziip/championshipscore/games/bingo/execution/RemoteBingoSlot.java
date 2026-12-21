package ink.ziip.championshipscore.games.bingo.execution;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldSlot;

import java.util.UUID;

public final class RemoteBingoSlot extends RemoteWorldSlot<BingoConfig> {
    public RemoteBingoSlot(
            RuntimePlugin plugin,
            RemoteWorldManager remote,
            BingoConfig config,
            UUID matchId,
            long epoch) {
        super(plugin, remote, config, matchId, epoch);
    }
}
