package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
import ink.ziip.championshipscore.api.game.instance.GameRun;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Snapshot taken before the schedule is invalidated. A release can never pick up a replacement run.
 */
public final class FormalArenas {
    private enum Action {
        STOP,
        ABORT
    }

    private final ChampionshipsCore plugin;
    private final GameTypeEnum game;
    private final List<GameRun> runs;

    FormalArenas(ChampionshipsCore plugin, GameTypeEnum game, Collection<GameRun> admitted) {
        this.plugin = plugin;
        this.game = game;
        runs = admitted.stream().distinct().filter(this::active).toList();
    }

    boolean isEmpty() {
        return runs.isEmpty();
    }

    private boolean active(GameRun run) {
        return run.isCurrent()
                && run.area().getGameTypeEnum() == game
                && run.area().isFormalEventRun()
                && run.area().getGameStageEnum() != GameStageEnum.WAITING;
    }

    /** Emergency stop keeps the score of games already in progress. */
    public CompletionStage<Void> stop() {
        return release(Action.STOP);
    }

    /** A failed round or score undo must not settle any further results. */
    public CompletionStage<Void> abort() {
        return release(Action.ABORT);
    }

    private CompletionStage<Void> release(Action action) {
        List<CompletableFuture<Boolean>> releases = new ArrayList<>();
        for (var run : runs) {
            if (!active(run)) continue;
            try {
                releases.add(release(run, action).toCompletableFuture());
            } catch (RuntimeException failure) {
                releases.add(CompletableFuture.failedFuture(failure));
            }
        }
        return CompletableFuture.allOf(releases.toArray(CompletableFuture[]::new))
                .thenRun(
                        () -> {
                            if (releases.stream()
                                    .anyMatch(result -> !Boolean.TRUE.equals(result.join())))
                                throw new IllegalStateException(
                                        "Not all formal arenas were released for " + game.name());
                        });
    }

    private CompletionStage<Boolean> release(GameRun run, Action action) {
        var area = run.area();
        boolean settle = action == Action.STOP && run.hasStarted();
        if (area instanceof RemoteBingoInstance remote) {
            if (remote.isPostGamePending()) {
                remote.completePostGame(false);
                return run.restoration();
            }
            return plugin.getRemoteBingoManager()
                    .stopMatch(
                            remote.matchId(),
                            action == Action.STOP ? "formal-event-force-end" : "event-aborted",
                            settle);
        }
        if (!settle) return area.abortAndReset();
        area.endGameFinally();
        return run.restoration();
    }
}
