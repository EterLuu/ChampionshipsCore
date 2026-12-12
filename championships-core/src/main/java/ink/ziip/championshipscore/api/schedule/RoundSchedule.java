package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.GameRun;
import ink.ziip.championshipscore.api.game.instance.RunResult;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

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
    private List<String> maps = List.of();
    private Round round;

    public RoundSchedule(ChampionshipsCore plugin, GameTypeEnum game) {
        super(plugin);
        gameTypeEnum = game;
        scheduleManager = plugin.getScheduleManager();
    }

    @Override
    public void load() {}

    @Override
    public void unload() {
        if (enabled) endSchedule();
    }

    protected boolean prepareSchedule() {
        var selected = FormalEventMapResolver.maps(plugin, gameTypeEnum);
        if (selected.isEmpty()) return false;
        maps = roundMaps(gameTypeEnum, selected);
        return gameTypeEnum != GameTypeEnum.Bingo
                || plugin.getGameManager()
                        .admission()
                        .canStartBingo(maps.getFirst(), true, GameRunMode.EVENT);
    }

    static List<String> roundMaps(GameTypeEnum game, List<String> selected) {
        if (selected.isEmpty()) return List.of();
        return switch (game) {
            case FrostbiteFrenzy, FrostbiteConquest, HotyCodyDusky, RiptideRush ->
                    FormalEventMapResolver.cycle(selected, 3);
            case LaserShowdown, TNTRun -> Collections.nCopies(3, selected.getFirst());
            default -> List.copyOf(selected);
        };
    }

    @Override
    public boolean startGame() {
        if (enabled || !prepareSchedule()) return false;
        enabled = true;
        subRound = 0;
        scheduleGeneration++;
        try {
            scheduleManager.addRound(gameTypeEnum);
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
        scheduleManager.releaseSchedule(gameTypeEnum);
        maps = List.of();
    }

    private void cancelClock() {
        if (clock != null) clock.cancel();
        clock = null;
    }

    @Override
    public boolean hasNextRound() {
        return enabled && subRound < getTotalRounds();
    }

    public String getArea() {
        return maps.get(subRound - 1);
    }

    public int getTotalRounds() {
        return maps.size();
    }

    protected long resultDisplayTicks(boolean next) {
        return 200L;
    }

    protected CompletionStage<Boolean> prepareNextRound() {
        return CompletableFuture.completedFuture(true);
    }

    protected void playNextRoundSound() {
        CoreMessages.playSoundToAllPlayers(Sound.ENTITY_PLAYER_LEVELUP, 1, 1F);
    }

    protected void announceMatchups(int number) {}

    protected boolean planNextRound() {
        return hasNextRound();
    }

    protected void recordFinish(BaseGameInstance instance) {}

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
                            ? CompletableFuture.completedFuture(true)
                            : Objects.requireNonNull(prepareNextRound());
        } catch (RuntimeException error) {
            reject(generation, error);
            return;
        }
        int number = first ? 1 : subRound;
        clock =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(
                                plugin,
                                new Runnable() {
                                    int seconds = RoundPresentation.COUNTDOWN_SECONDS;

                                    @Override
                                    public void run() {
                                        if (!enabled
                                                || generation != scheduleGeneration
                                                || seconds < 0) return;
                                        scheduleManager
                                                .presentation()
                                                .countdown(gameTypeEnum, number, seconds);
                                        if (seconds == RoundPresentation.COUNTDOWN_SECONDS) {
                                            announceMatchups(number);
                                            CoreMessages.sendMessageToAllPlayers(
                                                    first
                                                            ? scheduleManager.getScheduleStrings(
                                                                    gameTypeEnum)
                                                            : CoreMessages.getMessage(
                                                                    ScheduleMessageConfig
                                                                            .NEXT_ROUND_SOON));
                                        }
                                        if (first && seconds == 5)
                                            CoreMessages.sendMessageToAllPlayers(
                                                    scheduleManager.getSchedulePointsStrings(
                                                            gameTypeEnum));
                                        if (seconds-- != 0) return;
                                        cancelClock();
                                        prepared.whenComplete(
                                                (ready, error) ->
                                                        onMain(
                                                                generation,
                                                                () -> {
                                                                    if (error != null
                                                                            || !Boolean.TRUE.equals(
                                                                                    ready))
                                                                        reject(generation, error);
                                                                    else startRound();
                                                                }));
                                    }
                                },
                                0L,
                                20L);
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
                .startEventRound(gameTypeEnum, getArea(), subRound == 1);
    }

    private void reject(long generation, Throwable error) {
        if (!enabled || scheduleGeneration != generation) return;
        List<BaseGameInstance> remaining = round == null ? List.of() : round.remaining();
        plugin.getLogger()
                .log(
                        java.util.logging.Level.SEVERE,
                        "Formal round failed: " + gameTypeEnum.name() + " #" + subRound,
                        error);
        endSchedule();
        if (!remaining.isEmpty())
            plugin.getGameManager()
                    .abortEventAreas(gameTypeEnum, remaining)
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
    public final void track(BaseGameInstance instance) {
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

        List<BaseGameInstance> remaining() {
            return java.util.stream.Stream.concat(outstanding.stream(), completed.stream())
                    .filter(GameRun::isCurrent)
                    .map(GameRun::area)
                    .toList();
        }

        void admit(BaseGameInstance instance) {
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

    void nextRound(List<BaseGameInstance> completed) {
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
}
