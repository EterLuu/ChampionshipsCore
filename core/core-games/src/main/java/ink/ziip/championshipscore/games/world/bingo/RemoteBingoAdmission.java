package ink.ziip.championshipscore.games.world.bingo;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.execution.BingoManifestFactory;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoSlot;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

public final class RemoteBingoAdmission {
    private final RuntimePlugin plugin;
    private final RemoteWorldManager manager;
    private final RemoteBingoRounds rounds;
    private final BingoManifestFactory manifests;

    public RemoteBingoAdmission(
            RuntimePlugin plugin,
            RemoteWorldManager manager,
            RemoteBingoRounds rounds,
            BingoManifestFactory manifests) {
        this.plugin = plugin;
        this.manager = manager;
        this.rounds = rounds;
        this.manifests = manifests;
    }

    private boolean workerAvailable(BingoStartRequest<ChampionshipTeam> request) {
        if (!manager.slotAvailable("bingo")) return false;
        var context =
                request.runMode() == ink.ziip.championshipscore.spi.game.GameRunMode.EVENT
                        ? plugin.getScheduleManager().formalRound(GameTypeEnum.Bingo)
                        : null;
        return rounds.permits(
                context == null ? null : context.ownerSessionId(),
                context == null ? 0 : context.roundNumber());
    }

    public boolean canStart(BingoStartRequest<ChampionshipTeam> request) {
        if ((request.runMode() == ink.ziip.championshipscore.spi.game.GameRunMode.TEST
                        || request.runMode()
                                == ink.ziip.championshipscore.spi.game.GameRunMode.TEST_EVENT)
                && !Boolean.TRUE.equals(CCConfig.TEST_ENABLED)) return false;
        if (!plugin.getGameManager().manager(GameModule.BINGO).isTaskPoolReady()) return false;
        return plugin.getGameManager().manager(GameModule.BINGO).getRemoteConfig(request.area())
                        != null
                && plugin.getPrepareSessionManager()
                        .canStart(GameTypeEnum.Bingo, request.area(), request.runMode())
                && workerAvailable(request)
                && plugin.getGameManager()
                        .remoteWorlds()
                        .available(
                                GameTypeEnum.Bingo,
                                request.runMode(),
                                request.showIntroduction(),
                                teams(request));
    }

    public CompletionStage<Boolean> start(BingoStartRequest<ChampionshipTeam> request) {
        if (!canStart(request)) return CompletableFuture.completedFuture(false);
        BingoConfig config =
                plugin.getGameManager().manager(GameModule.BINGO).getRemoteConfig(request.area());
        if (config == null) return CompletableFuture.completedFuture(false);

        UUID matchId = UUID.randomUUID();
        long epoch = 1L;
        RemoteBingoSlot instance = new RemoteBingoSlot(plugin, manager, config, matchId, epoch);
        if (!plugin.getGameManager()
                .remoteWorlds()
                .reserve(instance, request.runMode(), request.showIntroduction(), teams(request))) {
            instance.dispose();
            return CompletableFuture.completedFuture(false);
        }
        MatchManifest manifest;

        try {
            var previous =
                    instance.isFormalEventRun()
                            ? rounds.previous(
                                    instance.getExecutionContext().ownerSessionId(),
                                    instance.getExecutionContext().roundNumber())
                            : null;
            Set<UUID> spectators =
                    plugin.getGameManager()
                            .remoteWorlds()
                            .adoptSpectators(
                                    instance, previous == null ? null : previous.matchId());
            manifest =
                    manifests.create(
                            matchId,
                            epoch,
                            manager.workerId(),
                            config,
                            request.runMode(),
                            teams(request),
                            spectators,
                            request.showIntroduction(),
                            request.variant());
            return manager.admit(instance, manifest, previous);
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Unable to freeze remote Bingo manifest", failure);
            plugin.getGameManager().remoteWorlds().abort(instance);
            return CompletableFuture.completedFuture(false);
        }
    }

    private java.util.List<ink.ziip.championshipscore.api.team.ChampionshipTeam> teams(
            BingoStartRequest<ChampionshipTeam> request) {
        return request.teams().isEmpty() ? plugin.getTeamManager().getTeamList() : request.teams();
    }
}
