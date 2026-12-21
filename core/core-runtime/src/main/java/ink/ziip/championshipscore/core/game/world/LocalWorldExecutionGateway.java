package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.world.*;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionGateway;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/** Paper admission delegates to the registered game and rechecks readiness on start. */
public final class LocalWorldExecutionGateway implements WorldExecutionGateway<ChampionshipTeam> {
    private final Predicate<WorldStartRequest<ChampionshipTeam>> ready;
    private final Predicate<WorldStartRequest<ChampionshipTeam>> starter;

    public LocalWorldExecutionGateway(
            Predicate<WorldStartRequest<ChampionshipTeam>> ready,
            Predicate<WorldStartRequest<ChampionshipTeam>> starter) {
        this.ready = Objects.requireNonNull(ready);
        this.starter = Objects.requireNonNull(starter, "starter");
    }

    @Override
    public WorldExecutionMode mode() {
        return WorldExecutionMode.LOCAL;
    }

    @Override
    public boolean canStart(WorldStartRequest<ChampionshipTeam> request) {
        return ready.test(request);
    }

    @Override
    public CompletionStage<Boolean> start(WorldStartRequest<ChampionshipTeam> request) {
        return CompletableFuture.completedFuture(
                canStart(request) && starter.test(Objects.requireNonNull(request, "request")));
    }
}
