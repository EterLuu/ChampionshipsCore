package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.game.start.EventStartSelection;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.game.start.GameStartArguments;
import ink.ziip.championshipscore.api.game.start.GameStartService;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitScheduler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
import java.util.logging.Level;

public class ScheduleManager extends BaseManager {
    private final Map<GameTypeEnum, EventStartSelection> startSelections =
            new EnumMap<>(GameTypeEnum.class);

    /** A rank entry may outlive multiple starts of the same game. */
    record Registration(UUID sessionId, CompletableFuture<UUID> scoringRun) {
        Registration(CompletableFuture<UUID> run) {
            this(UUID.randomUUID(), run);
        }

        @Nullable
        GameExecutionContext round(int number) {
            if (number < 1 || scoringRun.isCompletedExceptionally()) return null;
            UUID id = scoringRun.getNow(null);
            return id == null ? null : GameExecutionContext.formalRun(sessionId, id, number);
        }
    }

    private final Map<GameTypeEnum, Registration> registrations = new EnumMap<>(GameTypeEnum.class);

    public List<ChampionshipTeam> participatingTeams(GameTypeEnum game) {
        var selected = startSelections.get(game);
        return selected == null
                ? List.copyOf(plugin.getTeamManager().getTeamList())
                : selected.teams();
    }

    public ArenaSelection selectedArenas(GameTypeEnum game) {
        var selected = startSelections.get(game);
        return selected == null ? ArenaSelection.all() : selected.arenas();
    }

    public @Nullable String selectedMap(GameTypeEnum game) {
        var selected = startSelections.get(game);
        return selected == null ? null : selected.map();
    }

    public void clearStartSelection(GameTypeEnum game) {
        startSelections.remove(game);
    }

    /** Releases every schedule-owned hold after its listeners and clocks have stopped. */
    public void releaseSchedule(GameTypeEnum game) {
        cancelRoundSettlement(game);
        registrations.remove(game);
        if (game == GameTypeEnum.Bingo && plugin.getRemoteBingoManager() != null)
            plugin.getRemoteBingoManager().releaseFinishedEventMatches();
        clearStartSelection(game);
        presentation().clear(game);
        plugin.getGameManager().getSpectatorManager().routes().releaseEvent(game);
        plugin.getGameManager().releaseRoundTransitionHolds(game);
    }

    private void cancelRoundSettlement(GameTypeEnum game) {
        EventRoundSettlement settlement = roundSettlements.remove(game);
        if (settlement != null) settlement.cancel();
    }

    public EventAction startOrStopFormalEvent(GameStartArguments arguments) {
        GameTypeEnum game = arguments.game();
        if (!supportsFormalEvent(game) || FinaleGameRegistry.isRegistered(game))
            return EventAction.UNSUPPORTED;
        if (isFormalEventRunning(game)) return startOrStopFormalEvent(game);
        var teams = new GameStartService(plugin).resolveTeams(arguments, true, GameRunMode.EVENT);
        String map = arguments.map();
        if (map != null) {
            map =
                    FormalEventMapResolver.selectableMaps(plugin, game).stream()
                            .filter(name -> name.equalsIgnoreCase(arguments.map()))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IllegalArgumentException(
                                                    MessageConfig.codeText(
                                                            "schedule-manager.start-or-stop-formal-event-1",
                                                            arguments.map())));
            if (!plugin.getPrepareSessionManager().canStart(game, map))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "schedule-manager.start-or-stop-formal-event-2", map));
        }
        startSelections.put(game, new EventStartSelection(map, teams, arguments.arenas()));
        EventAction action;
        try {
            var service = new GameStartService(plugin);
            var maps = FormalEventMapResolver.maps(plugin, game);
            if (maps.isEmpty())
                throw new IllegalArgumentException(
                        MessageConfig.codeText("schedule-manager.start-or-stop-formal-event-3"));
            for (String selected : new LinkedHashSet<>(maps))
                service.validateMap(game, selected, teams, arguments.arenas());
            action = startOrStopFormalEvent(game);
            if (action == EventAction.STARTED && !isFormalEventRunning(game))
                action = EventAction.UNAVAILABLE;
        } catch (RuntimeException failure) {
            clearStartSelection(game);
            throw failure;
        }
        if (action != EventAction.STARTED) clearStartSelection(game);
        return action;
    }

    public enum EventAction {
        STARTED,
        STOPPED,
        UNAVAILABLE,
        UNSUPPORTED
    }

    private final BukkitScheduler scheduler;
    private Map<GameTypeEnum, FormalSchedule> schedules = Map.of();
    private volatile FinaleStart finale;

    boolean owns(FinaleStart request) {
        return finale == request;
    }

    synchronized void release(FinaleStart request) {
        if (finale == request) finale = null;
    }

    private EventUndo pendingUndo;
    private volatile CompletableFuture<?> pendingChange;

    private final RoundPresentation presentation = new RoundPresentation();

    RoundPresentation presentation() {
        return presentation;
    }

    private final Map<GameTypeEnum, EventRoundSettlement> roundSettlements =
            new EnumMap<>(GameTypeEnum.class);

    public ScheduleManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
        scheduler = championshipsCore.getServer().getScheduler();
    }

    public int roundNumber(GameTypeEnum game) {
        FormalSchedule schedule = schedules.get(game);
        return schedule == null ? 0 : schedule.getSubRound();
    }

    /** A pending or failed scoring registration blocks admission without blocking the server. */
    public @Nullable GameExecutionContext formalRound(GameTypeEnum game) {
        var registration = registrations.get(game);
        return registration == null ? null : registration.round(roundNumber(game));
    }

    @Nullable
    UUID sessionId(GameTypeEnum game) {
        var registration = registrations.get(game);
        return registration == null ? null : registration.sessionId();
    }

    public void track(BaseGameInstance instance) {
        FormalSchedule schedule = schedules.get(instance.getGameTypeEnum());
        if (schedule == null || !schedule.isEnabled())
            throw new IllegalStateException("Formal admission without a schedule");
        schedule.track(instance);
    }

    @Override
    public void load() {
        schedules = FormalScheduleRegistry.create(plugin);
        schedules.values().forEach(FormalSchedule::load);
    }

    @Override
    public void unload() {
        CompletableFuture<?> retiring;
        synchronized (this) {
            retiring = pendingChange;
            pendingChange = null;
        }
        if (retiring != null) retiring.cancel(false);
        if (pendingUndo != null) pendingUndo.cancel();
        pendingUndo = null;
        roundSettlements.values().forEach(EventRoundSettlement::cancel);
        roundSettlements.clear();
        if (finale != null) finale.cancel();
        startSelections.clear();
        presentation().clear();
        schedules.values().forEach(FormalSchedule::unload);
        registrations.clear();
        schedules = Map.of();
    }

    public void addRound(GameTypeEnum game) {
        var registration = new Registration(plugin.getRankManager().openScoringRun(game));
        registrations.put(game, registration);
        registration
                .scoringRun()
                .whenComplete(
                        (id, failure) -> {
                            if (failure == null || !plugin.isLoaded()) return;
                            plugin.getLogger()
                                    .log(Level.SEVERE, "Cannot register game: " + game, failure);
                            scheduler.runTask(
                                    plugin,
                                    () -> {
                                        if (registrations.get(game) == registration)
                                            abortFormalEvent(
                                                    game, "Scoring run registration failed");
                                    });
                        });
    }

    /**
     * Serialize roster replacement and reset with start, undo and finale admission on the main
     * thread.
     */
    public <T> CompletionStage<T> changeIdleEvent(Supplier<CompletionStage<T>> change) {
        if (hasRunningFormalEvent() || !registrations.isEmpty())
            return CompletableFuture.failedFuture(
                    new IllegalStateException(EventMessages.EVENT_CHANGE_BUSY));
        CompletableFuture<T> result = new CompletableFuture<>();
        pendingChange = result;
        try {
            change.get()
                    .whenComplete(
                            (value, failure) -> {
                                if (result.isDone()) return;
                                try {
                                    scheduler.runTask(
                                            plugin, () -> finishChange(result, value, failure));
                                } catch (RuntimeException rejected) {
                                    // No Bukkit access on the completion thread. Never leave
                                    // admission blocked.
                                    finishChange(result, null, rejected);
                                }
                            });
        } catch (RuntimeException failure) {
            finishChange(result, null, failure);
        }
        return result.minimalCompletionStage();
    }

    private <T> void finishChange(CompletableFuture<T> expected, T value, Throwable failure) {
        synchronized (this) {
            if (pendingChange != expected) return;
            pendingChange = null;
        }
        if (failure == null) expected.complete(value);
        else expected.completeExceptionally(failure);
    }

    public CompletionStage<Void> resetRound() {
        return changeIdleEvent(plugin.getRankManager()::resetGameOrder);
    }

    /**
     * @return whether this game has an implementation for the formal-event command surface.
     */
    public boolean supportsFormalEvent(@NotNull GameTypeEnum gameTypeEnum) {
        return FormalScheduleRegistry.supportedGames().contains(gameTypeEnum)
                || FinaleGameRegistry.isRegistered(gameTypeEnum);
    }

    /**
     * Starts an ordinary formal event or stops it when it is already running, for emergency
     * operation.
     */
    public EventAction startOrStopFormalEvent(@NotNull GameTypeEnum gameTypeEnum) {
        if (!supportsFormalEvent(gameTypeEnum) || FinaleGameRegistry.isRegistered(gameTypeEnum))
            return EventAction.UNSUPPORTED;
        if (isFormalEventRunning(gameTypeEnum)) {
            // A repeated start is the emergency-stop form of this command.  Stop the
            // scheduler and release every instance, just like /cc event stop; leaving
            // instances in PREPARATION/PROGRESS keeps their participants unavailable.
            stopFormalEvent(gameTypeEnum);
            return EventAction.STOPPED;
        }
        if (pendingChange != null || pendingUndo != null) return EventAction.UNAVAILABLE;
        FormalSchedule schedule = schedules.get(gameTypeEnum);
        if (schedule == null) return EventAction.UNSUPPORTED;
        return schedule.startGame() ? EventAction.STARTED : EventAction.UNAVAILABLE;
    }

    /** Returns the concrete preflight rejection when a game exposes one. */
    public @Nullable String getFormalEventStartFailure(GameTypeEnum game) {
        FormalSchedule schedule = schedules.get(game);
        return schedule == null ? null : schedule.startFailureReason();
    }

    /** Stops the formal schedule and force-ends any actively running game instance. */
    public boolean stopFormalEvent(@NotNull GameTypeEnum gameTypeEnum) {
        if (FinaleGameRegistry.isRegistered(gameTypeEnum)) return stopFinale(gameTypeEnum);
        if (!supportsFormalEvent(gameTypeEnum) || !isFormalEventRunning(gameTypeEnum)) return false;
        endGameSchedule(gameTypeEnum);
        plugin.getGameManager().forceEndEventAreas(gameTypeEnum);
        return true;
    }

    /**
     * Closes a formal schedule when its external execution plane aborts before producing a result.
     */
    public boolean abortFormalEvent(@NotNull GameTypeEnum gameTypeEnum, @NotNull String reason) {
        if (!supportsFormalEvent(gameTypeEnum) || !isFormalEventRunning(gameTypeEnum)) return false;
        endGameSchedule(gameTypeEnum);
        plugin.getLogger()
                .warning(
                        LogText.formatGameLog(
                                gameTypeEnum,
                                "-",
                                MessageConfig.codeText("schedule-manager.abort-formal-event-1"),
                                MessageConfig.codeText("schedule-manager.abort-formal-event-2"),
                                reason));
        return true;
    }

    public boolean isFormalEventRunning(@NotNull GameTypeEnum gameTypeEnum) {
        if (FinaleGameRegistry.isRegistered(gameTypeEnum)) return isFinaleRunning(gameTypeEnum);
        FormalSchedule schedule = schedules.get(gameTypeEnum);
        return schedule != null && schedule.isEnabled();
    }

    public boolean hasRunningFormalEvent() {
        if (pendingChange != null || pendingUndo != null) return true;
        for (GameTypeEnum game : GameTypeEnum.values()) {
            if (supportsFormalEvent(game) && isFormalEventRunning(game)) return true;
        }
        return false;
    }

    public synchronized boolean isFinaleRunning(@NotNull GameTypeEnum gameType) {
        if (!FinaleGameRegistry.isRegistered(gameType)) return false;
        return (finale != null && finale.game == gameType)
                || plugin.getGameManager().hasActiveEventAreas(gameType);
    }

    public synchronized boolean stopFinale(@NotNull GameTypeEnum gameType) {
        if (!isFinaleRunning(gameType)) return false;
        endGameSchedule(gameType);
        if (plugin.getGameManager().hasActiveEventAreas(gameType))
            plugin.getGameManager().forceEndEventAreas(gameType);
        return true;
    }

    private boolean isAnyFinaleRunning() {
        for (FinaleGameDefinition definition : FinaleGameRegistry.definitions()) {
            if (isFinaleRunning(definition.gameType())) return true;
        }
        return false;
    }

    /** Whether a completed instance belongs to a formal schedule that will assign another round. */
    public boolean hasNextRound(@NotNull GameTypeEnum gameTypeEnum) {
        FormalSchedule schedule = schedules.get(gameTypeEnum);
        return schedule != null && schedule.hasNextRound();
    }

    public void settleEventRound(
            GameTypeEnum gameType,
            List<BaseGameInstance> instances,
            boolean hasNextRound,
            Runnable afterSettlement,
            long resultDisplayTicks) {
        if (instances.isEmpty()) {
            afterSettlement.run();
            return;
        }
        // The arena lifecycle must not depend on the rank database. Score writes and the final
        // leaderboard may be slow, but leaving participantStatus owned by an END instance would
        // reject every subsequent game start. Reserve the result-display window immediately;
        // ranking output is scheduled independently below.
        cancelRoundSettlement(gameType);
        EventRoundSettlement settlement = new EventRoundSettlement(instances);
        roundSettlements.put(gameType, settlement);
        try {
            settlement.attach(
                    scheduler.runTaskLater(
                            plugin,
                            () -> {
                                if (!roundSettlements.remove(gameType, settlement)) return;
                                try {
                                    if (!settlement.complete(
                                            hasNextRound && isFormalEventRunning(gameType),
                                            afterSettlement))
                                        abortFormalEvent(
                                                gameType, "Arena was replaced during settlement");
                                } catch (RuntimeException failure) {
                                    plugin.getLogger()
                                            .log(
                                                    Level.SEVERE,
                                                    "Round settlement failed for "
                                                            + gameType.name(),
                                                    failure);
                                    abortFormalEvent(gameType, "Round settlement failed");
                                }
                            },
                            Math.max(0L, resultDisplayTicks)));
        } catch (RuntimeException rejected) {
            if (roundSettlements.remove(gameType, settlement)) {
                try {
                    settlement.complete(false, () -> {});
                } catch (RuntimeException cleanup) {
                    if (cleanup != rejected) rejected.addSuppressed(cleanup);
                }
                abortFormalEvent(gameType, "Cannot schedule result display");
            }
            throw rejected;
        }

        // Every copy has submitted its rows. The last round already refreshes in the broadcast.
        if (hasNextRound) {
            plugin.getRankManager().refreshAfterPendingPointWrites();
            return;
        }

        CoreMessages.playSoundToAllPlayers(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 1F);
        CoreMessages.sendTitleToAllPlayers(
                GameMessages.GAME_ROUND_END_TITLE.replace("%game%", gameType.toString()),
                GameMessages.GAME_ROUND_END_SUBTITLE,
                60);
        plugin.getRankManager().broadcastFinalRankings(gameType);
    }

    /** Invalidate progression before releasing any admitted arenas. */
    public void endGameSchedule(GameTypeEnum gameTypeEnum) {
        cancelRoundSettlement(gameTypeEnum);
        FormalSchedule schedule = schedules.get(gameTypeEnum);
        if (schedule != null && schedule.isEnabled()) schedule.endSchedule();
        if (finale != null && finale.game == gameTypeEnum) finale.cancel();
        presentation().clear(gameTypeEnum);
    }

    /** Resolve the latest database row, stop only its formal arenas, then invalidate scores. */
    public CompletionStage<Optional<GameTypeEnum>> undoLatestGame() {
        if (pendingChange != null || pendingUndo != null || finale != null)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Another event operation is pending"));
        var rank = plugin.getRankManager();
        var request = new EventUndo(action -> scheduler.runTask(plugin, action));
        pendingUndo = request;
        return request.execute(
                        rank::latestGame,
                        game -> {
                            endGameSchedule(game);
                            return plugin.getGameManager().abortEventAreas(game);
                        },
                        rank::undoGame)
                .whenComplete(
                        (ignored, failure) -> {
                            if (pendingUndo == request) pendingUndo = null;
                        });
    }

    /**
     * Selects finalists from a fresh leaderboard and dispatches to the registered finale
     * implementation.
     */
    public synchronized void requestFinale(
            @NotNull GameTypeEnum gameType,
            String requestedArea,
            ChampionshipTeam requestedRight,
            ChampionshipTeam requestedLeft,
            @NotNull CommandSender requester,
            boolean forcePartialRoster) {
        FinaleGameDefinition definition = FinaleGameRegistry.definition(gameType);
        if (definition == null) {
            CoreMessages.sendAdminError(
                    requester, EventMessages.SCHEDULE_FINALE_GAME_NOT_REGISTERED);
            return;
        }
        if (!plugin.getGameManager().isGameEnabled(gameType)) {
            CoreMessages.sendAdminError(
                    requester,
                    EventMessages.SCHEDULE_FINALE_GAME_DISABLED.replace("%game%", gameType.name()));
            return;
        }
        if (forcePartialRoster && !definition.supportsPartialRoster()) {
            CoreMessages.sendAdminError(
                    requester, EventMessages.SCHEDULE_FINALE_PARTIAL_ROSTER_UNSUPPORTED);
            return;
        }
        if (isFinaleRunning(gameType)) {
            stopFinale(gameType);
            CoreMessages.sendAdminInfo(
                    requester,
                    EventMessages.SCHEDULE_FINALE_EMERGENCY_STOPPED.replace(
                            "%game%", gameType.name()));
            return;
        }
        if (pendingChange != null || pendingUndo != null || isAnyFinaleRunning()) {
            CoreMessages.sendAdminError(requester, EventMessages.SCHEDULE_FINALE_OTHER_RUNNING);
            return;
        }

        finale = new FinaleStart(plugin, this, gameType, requester, forcePartialRoster);
        finale.select(requestedArea, requestedRight, requestedLeft);
    }

    public String getScheduleStrings(GameTypeEnum gameTypeEnum) {
        if (gameTypeEnum == GameTypeEnum.CraftingFeast)
            return CoreMessages.getMessage(ScheduleMessageConfig.CRAFTING_FEAST);
        if (gameTypeEnum == GameTypeEnum.IAmNotARobot)
            return CoreMessages.getMessage(ScheduleMessageConfig.ROBOT);
        if (gameTypeEnum == GameTypeEnum.TNTRun)
            return CoreMessages.getMessage(ScheduleMessageConfig.TNT_RUN);
        if (gameTypeEnum == GameTypeEnum.TGTTOS)
            return CoreMessages.getMessage(ScheduleMessageConfig.TGTTOS);
        if (gameTypeEnum == GameTypeEnum.LaserShowdown)
            return CoreMessages.getMessage(ScheduleMessageConfig.LASER_SHOWDOWN);
        if (gameTypeEnum == GameTypeEnum.SkyWars)
            return CoreMessages.getMessage(ScheduleMessageConfig.SKY_WARS);
        if (gameTypeEnum == GameTypeEnum.SkyBlockle)
            return CoreMessages.getMessage(ScheduleMessageConfig.SKY_BLOCKLE);
        if (gameTypeEnum == GameTypeEnum.ParkourWarrior)
            return CoreMessages.getMessage(ScheduleMessageConfig.PARKOUR_WARRIOR);
        if (gameTypeEnum == GameTypeEnum.Bingo)
            return CoreMessages.getMessage(ScheduleMessageConfig.BINGO);
        if (gameTypeEnum == GameTypeEnum.AceRace)
            return CoreMessages.getMessage(ScheduleMessageConfig.ACE_RACE);
        if (gameTypeEnum == GameTypeEnum.BuildMart)
            return CoreMessages.getMessage(ScheduleMessageConfig.BUILD_MART);
        if (gameTypeEnum == GameTypeEnum.RiptideRush)
            return CoreMessages.getMessage(ScheduleMessageConfig.RIPTIDE_RUSH);

        if (gameTypeEnum == GameTypeEnum.FrostbiteFrenzy)
            return CoreMessages.getMessage(ScheduleMessageConfig.FROSTBITE);
        if (gameTypeEnum == GameTypeEnum.FrostbiteConquest)
            return CoreMessages.getMessage(ScheduleMessageConfig.CONQUEST);
        if (gameTypeEnum == GameTypeEnum.LaserBox)
            return CoreMessages.getMessage(ScheduleMessageConfig.LASER_BOX);
        if (gameTypeEnum == GameTypeEnum.HotyCodyDusky)
            return CoreMessages.getMessage(ScheduleMessageConfig.HOTY_CODY_DUSKY);
        if (gameTypeEnum == GameTypeEnum.BattleBox)
            return CoreMessages.getMessage(ScheduleMessageConfig.BATTLE_BOX);
        if (gameTypeEnum == GameTypeEnum.ParkourTag)
            return CoreMessages.getMessage(ScheduleMessageConfig.PARKOUR_TAG);
        return "";
    }

    public String getSchedulePointsStrings(GameTypeEnum gameTypeEnum) {
        if (gameTypeEnum == GameTypeEnum.CraftingFeast)
            return CoreMessages.getMessage(ScheduleMessageConfig.CRAFTING_FEAST_POINTS);
        if (gameTypeEnum == GameTypeEnum.IAmNotARobot)
            return CoreMessages.getMessage(ScheduleMessageConfig.ROBOT_POINTS);
        if (gameTypeEnum == GameTypeEnum.TNTRun)
            return CoreMessages.getMessage(ScheduleMessageConfig.TNT_RUN_POINTS);
        if (gameTypeEnum == GameTypeEnum.TGTTOS)
            return CoreMessages.getMessage(ScheduleMessageConfig.TGTTOS_POINTS);
        if (gameTypeEnum == GameTypeEnum.LaserShowdown)
            return CoreMessages.getMessage(ScheduleMessageConfig.LASER_SHOWDOWN_POINTS);
        if (gameTypeEnum == GameTypeEnum.SkyWars)
            return CoreMessages.getMessage(ScheduleMessageConfig.SKY_WARS_POINTS);
        if (gameTypeEnum == GameTypeEnum.SkyBlockle)
            return CoreMessages.getMessage(ScheduleMessageConfig.SKY_BLOCKLE_POINTS);
        if (gameTypeEnum == GameTypeEnum.ParkourWarrior)
            return CoreMessages.getMessage(ScheduleMessageConfig.PARKOUR_WARRIOR_POINTS);
        if (gameTypeEnum == GameTypeEnum.Bingo)
            return CoreMessages.getMessage(ScheduleMessageConfig.BINGO_POINTS);
        if (gameTypeEnum == GameTypeEnum.AceRace)
            return CoreMessages.getMessage(ScheduleMessageConfig.ACE_RACE_POINTS);
        if (gameTypeEnum == GameTypeEnum.BuildMart)
            return CoreMessages.getMessage(ScheduleMessageConfig.BUILD_MART_POINTS);
        if (gameTypeEnum == GameTypeEnum.RiptideRush)
            return CoreMessages.getMessage(ScheduleMessageConfig.RIPTIDE_RUSH_POINTS);

        if (gameTypeEnum == GameTypeEnum.FrostbiteFrenzy)
            return CoreMessages.getMessage(ScheduleMessageConfig.FROSTBITE_POINTS);
        if (gameTypeEnum == GameTypeEnum.FrostbiteConquest)
            return CoreMessages.getMessage(ScheduleMessageConfig.CONQUEST_POINTS);
        if (gameTypeEnum == GameTypeEnum.LaserBox)
            return CoreMessages.getMessage(ScheduleMessageConfig.LASER_BOX_POINTS);
        if (gameTypeEnum == GameTypeEnum.HotyCodyDusky)
            return CoreMessages.getMessage(ScheduleMessageConfig.HOTY_CODY_DUSKY_POINTS);
        if (gameTypeEnum == GameTypeEnum.BattleBox)
            return CoreMessages.getMessage(ScheduleMessageConfig.BATTLE_BOX_POINTS);
        if (gameTypeEnum == GameTypeEnum.ParkourTag)
            return CoreMessages.getMessage(ScheduleMessageConfig.PARKOUR_TAG_POINTS);
        return "";
    }
}
