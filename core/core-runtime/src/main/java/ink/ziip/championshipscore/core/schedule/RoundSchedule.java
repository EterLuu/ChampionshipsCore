package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions;
import ink.ziip.championshipscore.core.game.instance.GameRun;
import ink.ziip.championshipscore.core.game.instance.RunResult;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.test.TestTelemetryPublisher;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import org.bukkit.Sound;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * One clock and one round of admitted runs per formal schedule. All mutation is on the server
 * thread.
 */
public class RoundSchedule extends BaseManager implements FormalSchedule {
    protected final GameTypeEnum gameTypeEnum;
    protected final ScheduleManager scheduleManager;
    @Getter protected int subRound;
    @Getter protected boolean enabled;
    protected long scheduleGeneration;
    private BukkitTask clock;
    private Countdown pendingCountdown;
    private EventStartSelection selection;
    private Round round;

    public RoundSchedule(RuntimePlugin plugin, ScheduleManager owner, GameTypeEnum game) {
        super(plugin);
        gameTypeEnum = game;
        scheduleManager = Objects.requireNonNull(owner);
    }

    @Override
    public void load() {}

    @Override
    public void unload() {
        if (enabled) endSchedule();
    }

    protected boolean prepareSchedule(EventStartSelection plan) {
        return true;
    }

    @Override
    public final EventStartSelection selection() {
        return selection;
    }

    @Override
    public final boolean startGame(EventStartSelection plan) {
        if (enabled || plan.game() != gameTypeEnum || !prepareSchedule(plan)) return false;
        selection = plan;
        enabled = true;
        subRound = 0;
        scheduleGeneration++;
        try {
            countdown(true);
        } catch (RuntimeException failure) {
            endSchedule();
            throw failure;
        }
        return enabled;
    }

    @Override
    public void endSchedule() {
        scheduleGeneration++;
        enabled = false;
        round = null;
        cancelClock();
        selection = null;
        scheduleManager.releaseSchedule(gameTypeEnum);
    }

    private void cancelClock() {
        if (clock != null) clock.cancel();
        clock = null;
        pendingCountdown = null;
    }

    @Override
    public boolean hasNextRound() {
        return enabled && subRound < getTotalRounds();
    }

    protected final RoundMap roundMap() {
        return selection.rounds().get(subRound - 1);
    }

    public int getTotalRounds() {
        return selection == null ? 0 : selection.rounds().size();
    }

    protected long resultDisplayTicks(boolean next) {
        return 200L;
    }

    protected CompletionStage<Boolean> prepareNextRound() {
        if (gameTypeEnum == GameTypeEnum.Bingo)
            return plugin.getGameManager().bingo().prepareNextRound();
        return CompletableFuture.completedFuture(true);
    }

    protected void playNextRoundSound() {
        CoreMessages.playSoundToAllPlayers(Sound.ENTITY_PLAYER_LEVELUP, .32f, 1F);
    }

    protected void announceMatchups(int number) {}

    protected boolean planNextRound() {
        return hasNextRound();
    }

    protected void recordFinish(ArenaSlot<?> instance) {}

    private void countdown(boolean first) {
        long generation = scheduleGeneration;
        final CompletionStage<Boolean> prepared;
        try {
            if (!first) {
                subRound++;
                playNextRoundSound();
            }
            prepared =
                    first
                            ? scheduleManager.registerSchedule(selection)
                            : Objects.requireNonNull(prepareNextRound());
        } catch (RuntimeException error) {
            reject(generation, error);
            return;
        }
        int number = first ? 1 : subRound;
        var pacing = GameIntroductions.pacing(plugin);
        var countdown =
                new Countdown(
                        generation,
                        number,
                        first
                                ? pacing.openingCountdownSeconds()
                                : pacing.interRoundCountdownSeconds());
        pendingCountdown = countdown;
        clock = plugin.getServer().getScheduler().runTaskTimer(plugin, countdown, 0L, 20L);
        prepared.whenComplete(
                (ready, error) ->
                        onMain(
                                generation,
                                () -> {
                                    if (error != null || !Boolean.TRUE.equals(ready))
                                        reject(generation, error);
                                    else countdown.ready();
                                }));
    }

    /** A round opens once, after both its full countdown and its own prerequisite. */
    private final class Countdown implements Runnable {
        private final long generation;
        private final int number;
        private final int duration;
        private int seconds;
        private boolean prepared;

        Countdown(long generation, int number, int duration) {
            this.duration = duration;
            this.seconds = duration;
            this.generation = generation;
            this.number = number;
        }

        void ready() {
            prepared = true;
            if (seconds < 0) startRound();
        }

        @Override
        public void run() {
            if (!enabled || generation != scheduleGeneration || seconds < 0) return;
            try {
                scheduleManager.presentation().countdown(gameTypeEnum, number, seconds, duration);
                TestTelemetryPublisher.schedule(
                        plugin,
                        gameTypeEnum,
                        selection.rounds().get(number - 1).name(),
                        number,
                        getTotalRounds(),
                        seconds);
                if (seconds == duration) announceMatchups(number);
                if (seconds-- != 0) return;
                cancelClock();
                if (prepared) startRound();
            } catch (RuntimeException error) {
                reject(generation, error);
            }
        }
    }

    private void onMain(long generation, Runnable action) {
        if (!org.bukkit.Bukkit.isPrimaryThread()) {
            if (plugin.isEnabled())
                plugin.getServer().getScheduler().runTask(plugin, () -> onMain(generation, action));
            return;
        }
        if (enabled && generation == scheduleGeneration) {
            try {
                action.run();
            } catch (RuntimeException failure) {
                reject(generation, failure);
            }
        }
    }

    protected final void startRound() {
        if (!enabled || round != null) return;
        cancelClock();
        if (subRound == 0) subRound = 1;
        long generation = scheduleGeneration;
        Round opening = new Round();
        round = opening;
        try {
            if (!selection.roster().unchanged())
                throw new IllegalStateException("Registered players changed before the round");
            openRound()
                    .whenComplete(
                            (started, error) ->
                                    onMain(
                                            generation,
                                            () -> {
                                                if (round != opening) return;
                                                if (error != null || !Boolean.TRUE.equals(started))
                                                    reject(generation, error);
                                                else opening.seal();
                                            }));
        } catch (RuntimeException error) {
            reject(generation, error);
        }
    }

    protected CompletionStage<Boolean> openRound() {
        return plugin.getGameManager()
                .admission()
                .startEventRound(gameTypeEnum, roundMap(), subRound == 1);
    }

    private void reject(long generation, Throwable error) {
        if (!enabled || scheduleGeneration != generation) return;
        List<GameRun> remaining = round == null ? List.of() : round.remaining();
        plugin.getLogger()
                .log(
                        java.util.logging.Level.SEVERE,
                        "Formal round failed: " + gameTypeEnum.name() + " #" + subRound,
                        error);
        endSchedule();
        if (!remaining.isEmpty())
            plugin.getGameManager()
                    .abortEventRuns(gameTypeEnum, remaining)
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null)
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.SEVERE,
                                                    "Round cleanup failed",
                                                    failure);
                            });
    }

    @Override
    public final void track(ArenaSlot<?> instance) {
        if (round == null || !enabled || instance.getGameTypeEnum() != gameTypeEnum)
            throw new IllegalStateException("No active round");
        round.admit(instance);
    }

    /**
     * Admission can fail after the first slot. Nothing advances before the entire batch is sealed.
     */
    private final class Round {
        final Set<GameRun> outstanding = new LinkedHashSet<>();
        final List<GameRun> completed = new ArrayList<>();
        boolean sealed;
        boolean failed;
        boolean admitted;

        List<GameRun> remaining() {
            return java.util.stream.Stream.concat(outstanding.stream(), completed.stream())
                    .filter(GameRun::isCurrent)
                    .toList();
        }

        void admit(ArenaSlot<?> instance) {
            GameRun run = instance.currentRun();
            if (sealed || !outstanding.add(run))
                throw new IllegalStateException("Duplicate or late admission");
            admitted = true;
            long generation = scheduleGeneration;
            run.result()
                    .thenCompose(result -> awaitWithdrawal(run, result))
                    .whenComplete(
                            (result, failure) -> {
                                var outcome = failure == null ? result : RunResult.FAILED;
                                onMain(generation, () -> accept(run, outcome));
                            });
        }

        private CompletionStage<RunResult> awaitWithdrawal(GameRun run, RunResult outcome) {
            // A withdrawal skips scoring, but the slot must finish restoring before reuse.
            if (outcome != RunResult.WITHDRAWN) return CompletableFuture.completedFuture(outcome);
            return run.restoration()
                    .thenApply(ok -> Boolean.TRUE.equals(ok) ? outcome : RunResult.FAILED);
        }

        void accept(GameRun run, RunResult outcome) {
            if (round != this || !outstanding.remove(run)) return;
            switch (outcome) {
                case WITHDRAWN -> {}
                case FINISHED -> {
                    if (run.isCurrent()) {
                        completed.add(run);
                        recordFinish(run.area());
                    } else failed = true;
                }
                case ABORTED, FAILED -> failed = true;
            }
            check();
        }

        void seal() {
            sealed = true;
            failed |= !admitted;
            check();
        }

        void check() {
            if (!sealed || round != this) return;
            if (failed || completed.stream().anyMatch(run -> !run.isCurrent())) {
                reject(
                        scheduleGeneration,
                        new IllegalStateException("An admitted instance failed"));
                return;
            }
            if (!outstanding.isEmpty()) return;
            nextRound(completed.stream().map(GameRun::area).toList());
            if (round == this) round = null;
        }
    }

    void nextRound(List<ArenaSlot<?>> completed) {
        if (!enabled) return;
        long generation = scheduleGeneration;
        boolean next = planNextRound();
        scheduleManager.settleEventRound(
                gameTypeEnum,
                completed,
                next,
                () -> {
                    if (!enabled || generation != scheduleGeneration) return;
                    if (next) countdown(false);
                    else endSchedule();
                },
                resultDisplayTicks(next));
    }

    boolean skipCountdown() {
        var current = pendingCountdown;
        if (!enabled || current == null || current.seconds < 0) return false;
        current.seconds = 0;
        current.run();
        return true;
    }
}
