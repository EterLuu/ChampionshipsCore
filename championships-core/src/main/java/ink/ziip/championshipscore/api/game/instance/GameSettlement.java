package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.rank.PointSubmission;

import org.bukkit.*;
import org.bukkit.event.Event;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Main-thread settlement of one run. Asynchronous acknowledgements may only resume that run. */
final class GameSettlement {
    enum Phase {
        ACTIVE,
        SETTLING,
        JOURNALING,
        DISPLAYING,
        RELEASING
    }

    private static final long DISPLAY_TICKS = 200L;
    private final BaseGameInstance area;
    private final GameRun run;
    private volatile Phase phase = Phase.ACTIVE;
    private long generation;
    private BukkitTask display;
    private Consumer<BaseGameInstance> testCompletion;

    GameSettlement(BaseGameInstance area, GameRun run) {
        this.area = area;
        this.run = run;
    }

    boolean pending() {
        return phase == Phase.SETTLING || phase == Phase.JOURNALING || phase == Phase.DISPLAYING;
    }

    boolean releasing() {
        return phase == Phase.RELEASING;
    }

    void onTestCompletion(Consumer<BaseGameInstance> listener) {
        testCompletion = listener;
    }

    void begin() {
        if (phase != Phase.ACTIVE) return;
        generation = area.captureGameGeneration();
        area.transitionTo(GameStageEnum.END);
        area.cancelParticipantCallbacks();
        phase = Phase.SETTLING;
    }

    private boolean current(Phase expected) {
        return phase == expected && area.ownsRun(run) && generation == area.captureGameGeneration();
    }

    void submit(Event result, Runnable publish) {
        if (!current(Phase.SETTLING)) return;
        run.scores.seal();
        if (!area.isSettlementAllowed()
                || !run.context.writesSettlement()
                || FinaleGameRegistry.isRegistered(area.getGameTypeEnum())) {
            display(result, publish);
            return;
        }
        phase = Phase.JOURNALING;
        try {
            submitPoints()
                    .whenComplete(
                            (accepted, failure) -> {
                                Runnable acknowledge =
                                        () -> {
                                            if (!current(Phase.JOURNALING)) return;
                                            if (failure != null || !Boolean.TRUE.equals(accepted))
                                                reject(failure);
                                            else display(result, publish);
                                        };
                                if (Bukkit.isPrimaryThread()) acknowledge.run();
                                else if (area.plugin.isEnabled())
                                    area.scheduler.runTask(area.plugin, acknowledge);
                            });
        } catch (RuntimeException failure) {
            if (current(Phase.JOURNALING)) reject(failure);
        }
    }

    private CompletionStage<Boolean> submitPoints() {
        List<PointSubmission> rows = new ArrayList<>();
        area.forEachSettlementRecipient(
                (uuid, rival) ->
                        rows.add(
                                new PointSubmission(
                                        UUID.randomUUID(),
                                        uuid,
                                        rival,
                                        area.getGameTypeEnum(),
                                        area.gameConfig.getAreaName(),
                                        "scc",
                                        run.scores.points(uuid))));
        return area.plugin.getRankManager().addPlayerPointsBatch(rows, run.context);
    }

    private void reject(Throwable failure) {
        area.logGame(
                Level.SEVERE,
                "Settlement",
                "WAL rejected for run " + run.context.ownerSessionId() + ": " + failure);
        if (run.context.test() && area.plugin.getTestSessionManager() != null)
            area.plugin.getTestSessionManager().failOwnedSession(run.context);
        run.finish(RunResult.FAILED);
        if (area.ownsRun(run)) release(false);
    }

    /** Remote Bingo has already persisted its result before reporting completion to Core. */
    void remote(Event result) {
        if (!current(Phase.SETTLING)) return;
        run.scores.seal();
        display(result, () -> {});
    }

    private void display(Event result, Runnable publish) {
        phase = Phase.DISPLAYING;
        try {
            if (!area.isSettlementAllowed()) return;
            try {
                publish.run();
            } catch (RuntimeException failure) {
                area.plugin.getLogger().log(Level.SEVERE, "Unable to present game result", failure);
            }
            if (result != null && current(Phase.DISPLAYING))
                Bukkit.getPluginManager().callEvent(result);
        } finally {
            if (current(Phase.DISPLAYING)) finish();
        }
    }

    private void finish() {
        if (run.stop != GameRun.Stop.NORMAL) {
            release(false);
            return;
        }
        if (run.finish(RunResult.FINISHED) || !current(Phase.DISPLAYING)) return;
        var game = area.getGameTypeEnum();
        if (run.context.formalEvent() && FinaleGameRegistry.isRegistered(game)) {
            area.plugin
                    .getScheduleManager()
                    .settleEventRound(game, List.of(area), false, () -> {}, DISPLAY_TICKS);
            return;
        }
        display =
                area.scheduler.runTaskLater(
                        area.plugin,
                        () -> {
                            if (current(Phase.DISPLAYING)) release(false);
                        },
                        DISPLAY_TICKS);
    }

    void release(boolean nextRound) {
        if (!pending() || !area.ownsRun(run)) return;
        phase = Phase.RELEASING;
        run.nextRound = nextRound;
        var completion = testCompletion;
        close();
        try {
            try {
                area.onPostGameSettlement(nextRound);
            } catch (RuntimeException failure) {
                area.plugin
                        .getLogger()
                        .log(
                                Level.SEVERE,
                                "Post-game hook failed for " + area.getGameTypeEnum().name(),
                                failure);
            }
            if (completion != null
                    && run.stop == GameRun.Stop.NORMAL
                    && run.succeeded()
                    && area.ownsRun(run)) {
                try {
                    completion.accept(area);
                } catch (RuntimeException failure) {
                    area.plugin
                            .getLogger()
                            .log(Level.SEVERE, "TEST completion callback failed", failure);
                }
            }
        } finally {
            if (area.ownsRun(run)) area.releaseRun(run);
        }
    }

    void close() {
        if (display != null) display.cancel();
        display = null;
        testCompletion = null;
    }
}
