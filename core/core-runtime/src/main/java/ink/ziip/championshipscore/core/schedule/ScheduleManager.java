package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.GameStartArguments;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitScheduler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;

public class ScheduleManager extends BaseManager {
    /** A rank entry may outlive multiple starts of the same game. */
    static final class Registration {
        private final UUID sessionId = UUID.randomUUID();
        private final CompletableFuture<UUID> scoringRun;
        private final Map<Class<?>, Object> history = new HashMap<>();

        Registration(CompletableFuture<UUID> run) {
            scoringRun = run;
        }

        <T> T history(Class<T> type, Supplier<T> create) {
            return type.cast(history.computeIfAbsent(type, ignored -> create.get()));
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
        var selected = selection(game);
        return selected == null
                ? List.copyOf(plugin.getTeamManager().getTeamList())
                : selected.roster().teams();
    }

    public boolean reservesCopy(GameTypeEnum game, String map, int copyIndex) {
        var request = finale;
        if (request != null && request.game == game) return request.usesMap(map) && copyIndex == 0;
        var plan = selection(game);
        return plan != null && plan.usesCopy(map, copyIndex);
    }

    public @Nullable EventStartSelection selection(GameTypeEnum game) {
        var schedule = schedules.get(game);
        return schedule == null ? null : schedule.selection();
    }

    /** Releases every schedule-owned hold after its listeners and clocks have stopped. */
    public void releaseSchedule(GameTypeEnum game) {
        var lease = scheduleLeases.remove(game);
        try {
            cancelRoundSettlement(game);
            registrations.remove(game);
            if (game == GameTypeEnum.Bingo && plugin.getRemoteWorldManager() != null)
                plugin.getRemoteWorldManager().releaseFinishedEventMatches();
            presentation().clear(game);
            plugin.getGameManager().getSpectatorManager().routes().releaseEvent(game);
            plugin.getGameManager().releaseRoundTransitionHolds(game);
            if (plugin.getTeamManager() != null) plugin.getTeamManager().retryDeferredRoster();
        } finally {
            if (lease != null) lease.close();
        }
    }

    private void cancelRoundSettlement(GameTypeEnum game) {
        EventRoundSettlement settlement = roundSettlements.remove(game);
        if (settlement != null) settlement.cancel();
    }

    public EventAction startOrStopFormalEvent(GameStartArguments arguments) {
        return startOrStopFormalEvent(arguments, ignored -> {});
    }

    public EventAction startOrStopFormalEvent(
            GameStartArguments arguments, java.util.function.Consumer<String> warning) {
        GameTypeEnum game = arguments.game();
        if (!supportsFormalEvent(game) || FinaleGameRegistry.isRegistered(game))
            return EventAction.UNSUPPORTED;
        if (isFormalEventRunning(game)) {
            stopFormalEvent(game);
            return EventAction.STOPPED;
        }
        return startSchedule(FormalEventMapResolver.plan(plugin, arguments, warning));
    }

    private final Map<GameTypeEnum, ScheduleWorlds> scheduleLeases =
            new EnumMap<>(GameTypeEnum.class);

    public @Nullable MatchWorld matchWorld(ArenaSlot<?> area, GameExecutionContext context) {
        var game = area.getGameTypeEnum();
        if (context.ownerSessionId() == null) return finale == null ? null : finale.world(area);
        if (!context.equals(formalRound(game))) throw new IllegalStateException("Expired round");
        var worlds = scheduleLeases.get(game);
        return worlds == null ? null : worlds.world(area, context.roundNumber());
    }

    EventAction startSchedule(EventStartSelection plan) {
        if (pendingChange != null || pendingUndo != null) return EventAction.UNAVAILABLE;
        FormalSchedule schedule = schedules.get(plan.game());
        if (schedule == null) return EventAction.UNSUPPORTED;
        return schedule.startGame(plan) && schedule.isEnabled()
                ? EventAction.STARTED
                : EventAction.UNAVAILABLE;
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

    private final RoundPresentation presentation =
            new RoundPresentation(
                    this::totalRounds,
                    () -> plugin.getConfigurationManager().getGameIntroductions());

    RoundPresentation presentation() {
        return presentation;
    }

    private final Map<GameTypeEnum, EventRoundSettlement> roundSettlements =
            new EnumMap<>(GameTypeEnum.class);

    public ScheduleManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        scheduler = championshipsCore.getServer().getScheduler();
    }

    public int roundNumber(GameTypeEnum game) {
        FormalSchedule schedule = schedules.get(game);
        return schedule == null ? 0 : schedule.getSubRound();
    }

    public int totalRounds(GameTypeEnum game) {
        FormalSchedule schedule = schedules.get(game);
        return schedule == null ? 0 : schedule.getTotalRounds();
    }

    /** A pending or failed scoring registration blocks admission without blocking the server. */
    public @Nullable GameExecutionContext formalRound(GameTypeEnum game) {
        var registration = registrations.get(game);
        return registration == null ? null : registration.round(roundNumber(game));
    }

    /** Only the current admission may acquire state shared by this schedule's copies and rounds. */
    public <T> T roundHistory(
            GameTypeEnum game, GameExecutionContext owner, Class<T> type, Supplier<T> create) {
        var registration = registrations.get(game);
        if (registration == null || !owner.equals(registration.round(roundNumber(game))))
            throw new IllegalStateException("Expired formal round for " + game.name());
        return registration.history(type, create);
    }

    @Nullable
    UUID sessionId(GameTypeEnum game) {
        var registration = registrations.get(game);
        return registration == null ? null : registration.sessionId;
    }

    public @Nullable org.bukkit.Location waitingSpawn(ArenaSlot<?> area, java.util.UUID id) {
        var worlds = scheduleLeases.get(area.getGameTypeEnum());
        return worlds == null ? null : worlds.waitingSpawn(area, id);
    }

    public void track(ArenaSlot<?> instance) {
        FormalSchedule schedule = schedules.get(instance.getGameTypeEnum());
        if (schedule == null || !schedule.isEnabled())
            throw new IllegalStateException("Formal admission without a schedule");
        schedule.track(instance);
        var worlds = scheduleLeases.get(instance.getGameTypeEnum());
        if (worlds != null) worlds.admitted(instance, schedule.getSubRound());
    }

    @Override
    public void load() {
        schedules = FormalScheduleRegistry.create(plugin, this);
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
        presentation().clear();
        schedules.values().forEach(FormalSchedule::unload);
        var leases = List.copyOf(scheduleLeases.values());
        scheduleLeases.clear();
        leases.forEach(ScheduleWorlds::close);
        registrations.clear();
        schedules = Map.of();
    }

    /** The first countdown and the asynchronous rank registration can run in parallel. */
    CompletionStage<Boolean> registerSchedule(EventStartSelection plan) {
        var game = plan.game();
        var lease = new ScheduleWorlds(plugin);
        scheduleLeases.put(game, lease);
        var ready = lease.stage(plan);
        var registration = new Registration(plugin.getRankManager().openScoringRun(game));
        registrations.put(game, registration);
        return registration.scoringRun.thenCombine(ready, (id, ignored) -> id != null);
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

    /** Returns the concrete preflight rejection when a game exposes one. */
    public @Nullable String getFormalEventStartFailure(GameTypeEnum game) {
        FormalSchedule schedule = schedules.get(game);
        return schedule == null ? null : schedule.startFailureReason();
    }

    /** Stops the formal schedule and force-ends any actively running game instance. */
    public boolean stopFormalEvent(@NotNull GameTypeEnum gameTypeEnum) {
        if (FinaleGameRegistry.isRegistered(gameTypeEnum)) return stopFinale(gameTypeEnum);
        if (!supportsFormalEvent(gameTypeEnum) || !isFormalEventRunning(gameTypeEnum)) return false;
        stopScheduleAndArenas(gameTypeEnum);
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
                                MessageConfig.logText("logs.server.schedule.tag"),
                                MessageConfig.logText("logs.server.schedule.abort-tag"),
                                reason));
        return true;
    }

    public boolean isFormalEventRunning(@NotNull GameTypeEnum gameTypeEnum) {
        if (FinaleGameRegistry.isRegistered(gameTypeEnum)) return isFinaleRunning(gameTypeEnum);
        FormalSchedule schedule = schedules.get(gameTypeEnum);
        return schedule != null && schedule.isEnabled();
    }

    /**
     * Includes the first countdown and intermissions, when the selected map may still look idle.
     */
    public boolean usesMap(GameTypeEnum game, String name) {
        var requested = finale;
        if (requested != null && requested.game == game) return requested.usesMap(name);
        var schedule = schedules.get(game);
        return schedule != null && schedule.usesMap(name);
    }

    /**
     * Before a slot is admitted, the accepted plan already owns its registered teams and players.
     */
    public boolean reservesTeam(ChampionshipTeam team, @Nullable GameTypeEnum admittingEvent) {
        return reserved(admittingEvent, roster -> roster.includes(team));
    }

    public boolean reservesPlayer(UUID player, @Nullable GameTypeEnum admittingEvent) {
        return reserved(admittingEvent, roster -> roster.includes(player));
    }

    private boolean reserved(
            @Nullable GameTypeEnum admittingEvent, Predicate<EventRoster> overlaps) {
        var request = finale;
        if (request != null
                && request.game != admittingEvent
                && request.roster() != null
                && overlaps.test(request.roster())) return true;
        for (var schedule : schedules.values()) {
            var plan = schedule.selection();
            if (plan != null && plan.game() != admittingEvent && overlaps.test(plan.roster()))
                return true;
        }
        return false;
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
        stopScheduleAndArenas(gameType);
        return true;
    }

    private void stopScheduleAndArenas(GameTypeEnum game) {
        var arenas = plugin.getGameManager().formalArenas(game);
        endGameSchedule(game);
        arenas.stop()
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.SEVERE,
                                                "Formal stop failed for " + game.name(),
                                                failure);
                        });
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
            List<ArenaSlot<?>> instances,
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
        var mounted = scheduleLeases.get(gameType);
        if (hasNextRound && mounted != null) instances.forEach(mounted::captureWaitingSpawns);
        EventRoundSettlement settlement = new EventRoundSettlement(instances);
        roundSettlements.put(gameType, settlement);
        try {
            settlement.attach(
                    scheduler.runTaskLater(
                            plugin,
                            () -> releaseRound(gameType, settlement, hasNextRound, afterSettlement),
                            Math.max(0L, resultDisplayTicks)));
        } catch (RuntimeException rejected) {
            if (roundSettlements.remove(gameType, settlement)) {
                settlement
                        .release(false)
                        .whenComplete(
                                (ok, error) -> {
                                    if (error != null)
                                        plugin.getLogger()
                                                .log(
                                                        Level.SEVERE,
                                                        "Arena cleanup failed for "
                                                                + gameType.name(),
                                                        error);
                                });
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
        plugin.getRankManager().broadcastFinalRankings(gameType);
    }

    private void releaseRound(
            GameTypeEnum game, EventRoundSettlement settlement, boolean next, Runnable advance) {
        if (roundSettlements.get(game) != settlement) return;
        var restored = settlement.release(next && isFormalEventRunning(game));
        restored.whenComplete(
                (ok, failure) -> {
                    Runnable finish =
                            () -> {
                                if (!roundSettlements.remove(game, settlement)) return;
                                try {
                                    if (failure != null)
                                        throw new IllegalStateException(
                                                "Arena restoration failed", failure);
                                    if (!Boolean.TRUE.equals(ok)) {
                                        abortFormalEvent(
                                                game,
                                                "Arena was replaced or failed to restore during"
                                                        + " settlement");
                                        return;
                                    }
                                    advance.run();
                                } catch (RuntimeException error) {
                                    plugin.getLogger()
                                            .log(
                                                    Level.SEVERE,
                                                    "Round settlement failed for " + game.name(),
                                                    error);
                                    abortFormalEvent(game, "Round settlement failed");
                                }
                            };
                    if (Bukkit.isPrimaryThread()) finish.run();
                    else if (plugin.isEnabled()) scheduler.runTask(plugin, finish);
                });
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
                            var arenas = plugin.getGameManager().formalArenas(game);
                            endGameSchedule(game);
                            return arenas.abort();
                        },
                        rank::undoGame)
                .whenComplete(
                        (undone, failure) -> {
                            if (pendingUndo == request) {
                                pendingUndo = null;
                                if (failure == null && plugin.getEventStateStore() != null)
                                    undone.filter(FinaleGameRegistry::isRegistered)
                                            .ifPresent(plugin.getEventStateStore()::clearFinale);
                            }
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
                    EventMessages.SCHEDULE_FINALE_GAME_DISABLED.replace(
                            "%game%", gameType.toString()));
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
                            "%game%", gameType.toString()));
            return;
        }
        if (pendingChange != null || pendingUndo != null || isAnyFinaleRunning()) {
            CoreMessages.sendAdminError(requester, EventMessages.SCHEDULE_FINALE_OTHER_RUNNING);
            return;
        }

        finale = new FinaleStart(plugin, this, gameType, requester, forcePartialRoster);
        finale.select(requestedArea, requestedRight, requestedLeft);
    }

    public boolean skipCountdown() {
        if (!org.bukkit.Bukkit.isPrimaryThread())
            throw new IllegalStateException("Schedule requires the server thread");
        if (finale != null && finale.skipCountdown()) return true;
        for (var schedule : schedules.values())
            if (schedule instanceof RoundSchedule rounds && rounds.skipCountdown()) return true;
        return false;
    }
}
