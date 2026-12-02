package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;

import org.bukkit.Sound;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public abstract class BaseSingleGameSchedule extends BaseManager implements FormalSchedule {
    private static final int ROUND_TRANSITION_SECONDS = 10;
    protected final BukkitScheduler scheduler;
    protected final BaseListener handler;
    protected final GameTypeEnum gameTypeEnum;
    protected final ScheduleManager scheduleManager;
    @Getter protected int subRound;
    protected int timer;
    @Getter protected boolean enabled;
    protected BukkitTask firstStartTask;
    protected BukkitTask startTask;
    protected long scheduleGeneration;

    public BaseSingleGameSchedule(
            ChampionshipsCore championshipsCore, BaseListener handler, GameTypeEnum gameTypeEnum) {
        super(championshipsCore);
        scheduleManager = plugin.getScheduleManager();
        scheduler = plugin.getServer().getScheduler();
        this.handler = handler;
        this.gameTypeEnum = gameTypeEnum;
        this.subRound = 0;
    }

    @Override
    public void load() {}

    @Override
    public void unload() {
        if (enabled) {
            endSchedule();
        }
    }

    public boolean startGame() {
        if (enabled) {
            endSchedule();
            return false;
        }

        plugin.getScheduleManager().addRound(gameTypeEnum);
        scheduleGeneration++;
        enabled = true;
        timer = 10;
        subRound = 0;
        firstStartTask =
                scheduler.runTaskTimer(
                        plugin,
                        () -> {
                            scheduleManager.showRoundPreparationCountdown(gameTypeEnum, 1, timer);

                            if (timer == 10) {
                                CoreMessages.sendMessageToAllPlayers(
                                        scheduleManager.getScheduleStrings(gameTypeEnum));
                            }

                            if (timer == 5) {
                                CoreMessages.sendMessageToAllPlayers(
                                        scheduleManager.getSchedulePointsStrings(gameTypeEnum));
                            }

                            if (timer == 0) {
                                subRound = 0;
                                startRound();
                                if (firstStartTask != null) firstStartTask.cancel();
                            }
                            timer--;
                        },
                        0,
                        20L);
        return enabled;
    }

    public void startRound() {
        if (!enabled) return;

        subRound++;
        if (subRound > getTotalRounds()) {
            return;
        }

        handler.register();
        long generation = scheduleGeneration;
        plugin.getGameManager()
                .joinSingleTeamAreaForAllTeamsAsync(
                        gameTypeEnum, getArea(), true, GameRunMode.EVENT)
                .whenComplete(
                        (started, failure) ->
                                handleStartResult(
                                        generation,
                                        failure == null && Boolean.TRUE.equals(started),
                                        MessageConfig.codeText(
                                                "base-single-game-schedule.start-round-1")));
    }

    public void endSchedule() {
        scheduleGeneration++;
        if (firstStartTask != null) firstStartTask.cancel();
        if (startTask != null) startTask.cancel();

        enabled = false;

        handler.unRegister();
        scheduleManager.releaseSchedule(gameTypeEnum);
    }

    public void nextRound() {
        if (!enabled) return;

        boolean hasNextRound = subRound < getTotalRounds();
        long generation = scheduleGeneration;
        scheduleManager.settleEventRound(
                gameTypeEnum,
                hasNextRound,
                () -> {
                    if (!enabled || generation != scheduleGeneration) return;
                    if (!hasNextRound) {
                        endSchedule();
                        return;
                    }
                    startNextRoundCountdown();
                },
                resultDisplayTicks(hasNextRound));
    }

    protected long resultDisplayTicks(boolean hasNextRound) {
        return 200L;
    }

    /** Starts game-owned preparation while the shared ten-second round clock runs. */
    protected CompletionStage<Boolean> prepareNextRound() {
        return CompletableFuture.completedFuture(true);
    }

    protected void startNextRoundCountdown() {
        long generation = scheduleGeneration;
        subRound++;
        CompletionStage<Boolean> prepared;
        try {
            prepared = java.util.Objects.requireNonNull(prepareNextRound());
        } catch (RuntimeException failure) {
            handleStartResult(
                    generation,
                    false,
                    MessageConfig.codeText(
                            "base-single-game-schedule.start-next-round-countdown-1"));
            return;
        }
        playNextRoundSound();

        timer = ROUND_TRANSITION_SECONDS;
        startTask =
                scheduler.runTaskTimer(
                        plugin,
                        () -> {
                            scheduleManager.showRoundPreparationCountdown(
                                    gameTypeEnum, subRound, timer);

                            if (timer == ROUND_TRANSITION_SECONDS) {
                                CoreMessages.sendMessageToAllPlayers(
                                        CoreMessages.getMessage(
                                                ScheduleMessageConfig.NEXT_ROUND_SOON));
                            }

                            if (timer == 0) {
                                if (startTask != null) startTask.cancel();
                                prepared.whenComplete(
                                        (ready, preparationFailure) -> {
                                            if (!enabled || scheduleGeneration != generation)
                                                return;
                                            if (preparationFailure != null
                                                    || !Boolean.TRUE.equals(ready)) {
                                                handleStartResult(
                                                        generation,
                                                        false,
                                                        MessageConfig.codeText(
                                                                "base-single-game-schedule.start-next-round-countdown-1"));
                                                return;
                                            }
                                            plugin.getGameManager()
                                                    .joinSingleTeamAreaForAllTeamsAsync(
                                                            gameTypeEnum,
                                                            getArea(),
                                                            false,
                                                            GameRunMode.EVENT)
                                                    .whenComplete(
                                                            (started, failure) ->
                                                                    handleStartResult(
                                                                            generation,
                                                                            failure == null
                                                                                    && Boolean.TRUE
                                                                                            .equals(
                                                                                                    started),
                                                                            MessageConfig.codeText(
                                                                                    "base-single-game-schedule.start-next-round-countdown-1")));
                                        });
                            }
                            timer--;
                        },
                        0,
                        20L);
    }

    public boolean hasNextRound() {
        return enabled && subRound < getTotalRounds();
    }

    protected void playNextRoundSound() {
        CoreMessages.playSoundToAllPlayers(Sound.ENTITY_PLAYER_LEVELUP, 1, 1F);
    }

    private void handleStartResult(long generation, boolean started, String failureMessage) {
        if (!enabled || generation != scheduleGeneration) return;
        if (started) return;
        plugin.getLogger()
                .warning(
                        LogText.formatGameLog(
                                gameTypeEnum,
                                getArea(),
                                MessageConfig.codeText(
                                        "base-single-game-schedule.handle-start-result-1"),
                                MessageConfig.codeText(
                                        "base-single-game-schedule.handle-start-result-2"),
                                failureMessage));
        endSchedule();
    }

    public String getArea() {
        return FormalEventMapResolver.map(plugin, gameTypeEnum, subRound);
    }

    public int getTotalRounds() {
        return FormalEventMapResolver.maps(plugin, gameTypeEnum).size();
    }
}
