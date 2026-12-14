package ink.ziip.championshipscore.core.game.bingo;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionGateway;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionMode;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;

import java.util.Objects;
import java.util.concurrent.CompletionStage;

/** Routes new admissions only. Worker returns and recovery live for the Core process. */
public final class BingoExecutionRouter implements BingoExecutionGateway<ChampionshipTeam> {
    private final BingoExecutionGateway<ChampionshipTeam> local;
    private volatile BingoExecutionGateway<ChampionshipTeam> active;

    public BingoExecutionRouter(BingoExecutionGateway<ChampionshipTeam> local) {
        this.local = requireMode(local, BingoExecutionMode.LOCAL);
        this.active = local;
    }

    public synchronized void activateRemote(BingoExecutionGateway<ChampionshipTeam> remote) {
        this.active = requireMode(remote, BingoExecutionMode.REMOTE);
    }

    public synchronized void activateLocal() {
        this.active = local;
    }

    @Override
    public BingoExecutionMode mode() {
        return active.mode();
    }

    @Override
    public boolean canStart(BingoStartRequest<ChampionshipTeam> request) {
        return active.canStart(Objects.requireNonNull(request, "request"));
    }

    @Override
    public CompletionStage<Boolean> start(BingoStartRequest<ChampionshipTeam> request) {
        return active.start(Objects.requireNonNull(request, "request"));
    }

    private static BingoExecutionGateway<ChampionshipTeam> requireMode(
            BingoExecutionGateway<ChampionshipTeam> gateway, BingoExecutionMode expected) {
        Objects.requireNonNull(gateway, "gateway");
        if (gateway.mode() != expected) {
            throw new IllegalArgumentException("Expected " + expected + " Bingo gateway");
        }
        return gateway;
    }
}
