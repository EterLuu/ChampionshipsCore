package ink.ziip.championshipscore.games.world.minehunt;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.minehunt.execution.MineHuntManifestFactory;
import ink.ziip.championshipscore.games.minehunt.execution.RemoteMineHuntSlot;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.spi.game.world.MineHuntStartRequest;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class RemoteMineHuntAdmission {
    private final RuntimePlugin plugin;
    private final RemoteWorldManager manager;

    public RemoteMineHuntAdmission(RuntimePlugin plugin, RemoteWorldManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    public boolean huntAvailable() {
        return manager.slotAvailable("minehunt")
                && plugin.getGameManager()
                        .remoteWorlds()
                        .scheduler()
                        .available(
                                new RemoteWorldReservation.Route(manager.workerId(), "minehunt"));
    }

    public CompletionStage<Boolean> start(MineHuntStartRequest<ChampionshipTeam> request) {
        if (!huntAvailable() || request.teams().size() != 2)
            return CompletableFuture.completedFuture(false);
        var config =
                plugin.getGameManager()
                        .manager(GameModule.MINEHUNT)
                        .getRemoteConfig(request.area());
        if (config == null) return CompletableFuture.completedFuture(false);
        MatchManifest manifest;
        try {
            manifest =
                    MineHuntManifestFactory.freeze(
                            plugin, request.teams(), manager.workerId(), request.matchId());
        } catch (IllegalStateException disconnected) {
            return CompletableFuture.completedFuture(false);
        }
        var slot = new RemoteMineHuntSlot(plugin, manager, config, request.matchId());
        var remote = plugin.getGameManager().remoteWorlds();
        if (!remote.reserve(slot, request.runMode(), false, request.teams())) {
            slot.dispose();
            return CompletableFuture.completedFuture(false);
        }
        try {
            return manager.admit(slot, manifest, null);
        } catch (RuntimeException error) {
            remote.abort(slot);
            throw error;
        }
    }
}
