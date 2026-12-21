package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.world.*;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionGateway;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;

import java.util.Objects;
import java.util.concurrent.CompletionStage;

/** Routes new admissions only. Worker returns and recovery live for the Core process. */
public final class WorldExecutionRouter {
    private final WorldExecutionGateway<ChampionshipTeam> local;
    private final java.util.Map<GameTypeEnum, WorldExecutionGateway<ChampionshipTeam>> remotes =
            new java.util.concurrent.ConcurrentHashMap<>();

    public WorldExecutionRouter(WorldExecutionGateway<ChampionshipTeam> local) {
        this.local = requireMode(local, WorldExecutionMode.LOCAL);
    }

    public synchronized void activateRemote(
            GameTypeEnum game, WorldExecutionGateway<ChampionshipTeam> remote) {
        remotes.put(game, requireMode(remote, WorldExecutionMode.REMOTE));
    }

    public synchronized void activateLocal() {
        remotes.clear();
    }

    public WorldExecutionMode mode(GameTypeEnum game) {
        return remotes.getOrDefault(game, local).mode();
    }

    public boolean canStart(WorldStartRequest<ChampionshipTeam> request) {
        return remotes.getOrDefault(request.game(), local)
                .canStart(Objects.requireNonNull(request, "request"));
    }

    public CompletionStage<Boolean> start(WorldStartRequest<ChampionshipTeam> request) {
        return remotes.getOrDefault(request.game(), local)
                .start(Objects.requireNonNull(request, "request"));
    }

    private static WorldExecutionGateway<ChampionshipTeam> requireMode(
            WorldExecutionGateway<ChampionshipTeam> gateway, WorldExecutionMode expected) {
        Objects.requireNonNull(gateway, "gateway");
        if (gateway.mode() != expected) {
            throw new IllegalArgumentException("Expected " + expected + " world game gateway");
        }
        return gateway;
    }
}
