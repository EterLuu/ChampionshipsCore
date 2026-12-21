package ink.ziip.championshipscore.games.minehunt.execution;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.games.minehunt.runtime.MineHuntResult;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldSlot;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;

import java.util.UUID;

public final class RemoteMineHuntSlot extends RemoteWorldSlot<MineHuntConfig>
        implements MineHuntResult {
    private MineHuntSettlement settlement;

    public RemoteMineHuntSlot(
            RuntimePlugin plugin, RemoteWorldManager remote, MineHuntConfig config, UUID id) {
        super(plugin, remote, config, id, 1);
    }

    public MineHuntSettlement settlement() {
        return settlement;
    }

    public void acceptResult(MatchEvent event, MatchManifest manifest) {
        if (event.gameType() != GameType.MINEHUNT
                || !event.matchId().equals(matchId())
                || event.epoch() != epoch())
            throw new IllegalArgumentException("Foreign MineHunt settlement");
        var frozen = (MineHuntManifestPayload) manifest.payload();
        settlement =
                MineHuntSettlement.fromAttributes(
                        event.attributes(), frozen.runners(), frozen.hunters());
    }
}
