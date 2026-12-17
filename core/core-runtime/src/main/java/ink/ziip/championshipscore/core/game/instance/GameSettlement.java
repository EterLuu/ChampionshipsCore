package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.PointSubmission;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.event.Event;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.CompletionStage;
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
    private final SlotLifecycle<?> area;
    private final GameRun run;
    private volatile Phase phase = Phase.ACTIVE;
    private long generation;
    private BukkitTask display;
    private BukkitTask displayBar;

    GameSettlement(SlotLifecycle<?> area, GameRun run) {
        this.area = area;
        this.run = run;
    }

    boolean pending() {
        return phase == Phase.SETTLING || phase == Phase.JOURNALING || phase == Phase.DISPLAYING;
    }

    boolean releasing() {
        return phase == Phase.RELEASING;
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
                "WAL rejected for run "
                        + run.context.scoringRunId()
                        + (failure == null ? " (journal write failed)" : ": " + failure));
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
        run.finish(RunResult.FINISHED);
        if (!current(Phase.DISPLAYING)) return;
        if (run.context.formalEvent()) {
            var game = area.getGameTypeEnum();
            var schedules = area.plugin.getScheduleManager();
            if (FinaleGameRegistry.isRegistered(game)) {
                startDisplayBar(false);
                schedules.settleEventRound(
                        game, List.of(area.slot()), false, () -> {}, DISPLAY_TICKS);
            }
            // A late Worker or journal acknowledgement may outlive its round's shared display.
            else if (!run.context.equals(schedules.formalRound(game))) release(false);
            else startDisplayBar(schedules != null && schedules.hasNextRound(game));
            return;
        }
        try {
            display =
                    area.scheduler.runTaskLater(
                            area.plugin,
                            () -> {
                                if (current(Phase.DISPLAYING)) release(false);
                            },
                            DISPLAY_TICKS);
            startDisplayBar(false);
        } catch (RuntimeException schedulingFailure) {
            area.plugin
                    .getLogger()
                    .log(Level.WARNING, "Unable to schedule result display", schedulingFailure);
            release(false);
        }
    }

    /** Complete an interrupted game even if its end hook never reached the display phase. */
    void discard() {
        if (!run.isCurrent() || releasing()) return;
        begin();
        release(false);
    }

    void release(boolean nextRound) {
        if (!pending() || !area.ownsRun(run)) return;
        phase = Phase.RELEASING;
        run.nextRound = nextRound;
        close();
        try {
            area.onPostGameSettlement(nextRound);
        } catch (RuntimeException failure) {
            area.plugin
                    .getLogger()
                    .log(
                            Level.SEVERE,
                            "Post-game hook failed for " + area.getGameTypeEnum().name(),
                            failure);
        } finally {
            if (area.ownsRun(run)) area.releaseRun(run);
        }
    }

    private void startDisplayBar(boolean hasNextRound) {
        if (area.scheduler == null
                || area.timerBar == null
                || !area.plugin.isEnabled()
                || Bukkit.getServer() == null) return;
        int totalSeconds = (int) (DISPLAY_TICKS / 20L);
        final int[] remaining = {totalSeconds};
        String key =
                hasNextRound
                        ? "games.common.settlement-next-round"
                        : "games.common.settlement-to-lobby";
        try {
            displayBar =
                    area.scheduler.runTaskTimer(
                            area.plugin,
                            () -> {
                                if (!current(Phase.DISPLAYING)
                                        || !area.plugin.isEnabled()
                                        || remaining[0] <= 0) {
                                    if (displayBar != null) displayBar.cancel();
                                    displayBar = null;
                                    return;
                                }
                                area.timerBar.show(
                                        MessageConfig.codeText(
                                                key, CoreMessages.bossBarTime(remaining[0])),
                                        remaining[0],
                                        totalSeconds);
                                remaining[0]--;
                            },
                            0L,
                            20L);
        } catch (RuntimeException ignored) {
            // Optional visual countdown; never interrupt settlement in minimal test harnesses.
        }
    }

    void close() {
        if (display != null) display.cancel();
        display = null;
        if (displayBar != null) displayBar.cancel();
        displayBar = null;
    }
}
