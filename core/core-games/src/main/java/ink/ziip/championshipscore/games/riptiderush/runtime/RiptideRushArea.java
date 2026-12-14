package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlanner;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseReveal;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideMathRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptidePassRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideRhythmRun;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.RoundPreparer;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

public final class RiptideRushArea extends BaseMultiTeamGameInstance implements RoundPreparer {
    private final RiptideCourseTick courseTick = new RiptideCourseTick(this, playerManager, plugin);

    final RiptideNotices notices = new RiptideNotices();
    private final Map<UUID, Location> playerSpawnLocations = new ConcurrentHashMap<>();
    final Set<UUID> raftShields = ConcurrentHashMap.newKeySet();
    final RiptideRoundLedger roundLedger = new RiptideRoundLedger();

    final String visibilityOwner = "riptiderush:" + UUID.randomUUID();
    final Map<UUID, RiptideFallCheck> fallChecks = new ConcurrentHashMap<>();
    final RiptideDeparture departure = new RiptideDeparture();
    final RiptideCourseStops stops = new RiptideCourseStops(this, notices, departure);
    final RiptideMathSession math = new RiptideMathSession(this, notices);
    RiptideCourseGeometry geometry;
    double movementBudget;
    int completedSteps;
    private RiptideCoursePlan coursePlan;
    private long generationEpoch;
    boolean boostAnnounced;
    int announcedSpeedStage;
    boolean finalSprintAnnounced;
    private boolean ending;
    private RiptideIntroductionRun introductionRun;
    private CourseReservation upcomingCourse;
    private final Set<ArenaChunkPreloader.ChunkTicket> courseTickets = new java.util.HashSet<>();

    @Override
    public boolean retainsParticipantSpectatorsForNextRound() {
        return true;
    }

    @Override
    public boolean hasPendingPreparation() {
        return upcomingCourse != null;
    }

    @Override
    public void prepareParticipantForNextRound(@NotNull Player player) {
        plugin.getGameManager().getSpectatorManager().prepareParticipantTransition(player, this);
        teleportSpectatorAsync(player, roundWaitingSpawn());
    }

    @Override
    public boolean mayStart(@NotNull GameExecutionContext context) {
        return upcomingCourse == null || upcomingCourse.readyFor(context);
    }

    /** The schedule holds this exact reservation until admission or cancellation. */
    public final class CourseReservation
            implements AutoCloseable, ink.ziip.championshipscore.spi.game.RoundReservation {
        private final GameExecutionContext owner;
        private final CompletableFuture<Boolean> ready = new CompletableFuture<>();

        CourseReservation(GameExecutionContext owner) {
            if (!owner.formalEvent() || owner.ownerSessionId() == null)
                throw new IllegalArgumentException("A scheduled round is required");
            this.owner = owner;
        }

        public CompletionStage<Boolean> readiness() {
            return ready.minimalCompletionStage();
        }

        boolean readyFor(GameExecutionContext context) {
            return owner.equals(context)
                    && !ready.isCompletedExceptionally()
                    && Boolean.TRUE.equals(ready.getNow(false));
        }

        @Override
        public void close() {
            if (upcomingCourse == this) cancelCourse();
        }
    }

    public @Nullable CourseReservation prepareUpcomingEventRound(GameExecutionContext owner) {
        if (isDisposed()
                || !canSaveMap()
                || !owner.equals(plugin.getScheduleManager().formalRound(GameTypeEnum.RiptideRush))
                || !plugin.getPrepareSessionManager()
                        .canStart(GameTypeEnum.RiptideRush, getGameConfig().getConfigName()))
            return null;
        var mount = plugin.getScheduleManager().matchWorld(this, owner);
        var courseConfig =
                mount == null
                        ? getGameConfig()
                        : (RiptideRushConfig)
                                mount.project(mapDefinition(), templateId(), owner.roundNumber());
        var reservation = new CourseReservation(owner);
        upcomingCourse = reservation;
        prepareCourse(
                        courseConfig,
                        () ->
                                upcomingCourse == reservation
                                        && getGameStageEnum() == GameStageEnum.WAITING)
                .whenComplete(
                        (complete, failure) -> {
                            if (upcomingCourse != reservation) return;
                            if (failure == null) reservation.ready.complete(complete);
                            else reservation.ready.completeExceptionally(failure);
                        });
        return reservation;
    }

    private RiptideIntroductionArena introductionArena() {
        return plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH).getIntroductionArena();
    }

    @Override
    protected Location resolveIntroductionSpawnPoint() {
        if (introductionRun != null) return introductionRun.respawn();
        if (isEventRun()) {
            RiptideIntroductionArena arena = introductionArena();
            if (arena != null && arena.availableTo(this)) return arena.spawn();
        }
        return super.resolveIntroductionSpawnPoint();
    }

    @Override
    protected boolean isInteractiveIntroduction() {
        RiptideIntroductionArena arena = introductionArena();
        return arena != null && arena.availableTo(this);
    }

    @Override
    protected GameMode participantIntroductionMode() {
        return isInteractiveIntroduction()
                ? GameMode.ADVENTURE
                : super.participantIntroductionMode();
    }

    @Override
    protected void onIntroductionStarted() {
        RiptideIntroductionArena arena = introductionArena();
        if (arena != null) introductionRun = arena.begin(this);
        if (introductionRun != null) {
            // Apply the teaching arena's participant visibility before the first teleport.  The
            // lesson re-applies this for newly admitted/reconnected players, but doing it here
            // closes the one-tick window in which opponents could remain visible from the lobby.
            applyIntroductionVisibility();
            teleportAllSpectators(arena.spectatorSpawn());
            introductionRun.start(roundTasks());
        }
    }

    private void applyIntroductionVisibility() {
        if (!isIntroductionPhase()) return;
        for (UUID uuid : getParticipantUniqueIds()) {
            if (plugin.getGameManager().getBasePlayerArea(uuid) != this) continue;
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.codeText(
                                    "riptide-rush-area.finish-formal-preparation-1"));
            plugin.getVisibilityManager().reconcilePlayer(uuid);
        }
    }

    @Override
    protected void onIntroductionStopped() {
        boolean hadActivity = introductionRun != null;
        if (introductionRun != null) introductionRun.close();
        introductionRun = null;
        if (hadActivity) {
            Location waiting = super.resolveIntroductionSpawnPoint();
            if (waiting != null)
                for (UUID uuid : getParticipantUniqueIds()) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player == null || plugin.getGameManager().getBasePlayerArea(uuid) != this)
                        continue;
                    if (isGameplayParticipant(player)) {
                        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
                        player.setFallDistance(0F);
                        player.teleport(waiting);
                    } else if (isManagedSpectator(player))
                        teleportSpectatorAsync(player, getSpectatorSpawnLocation());
                }
            teleportAllSpectators(getSpectatorSpawnLocation());
        }
    }

    void prepareIntroductionParticipant(Player player) {
        if (!isIntroductionPhase() || !isGameplayParticipant(player)) return;
        disableSpawnCollision(player);
        applyIntroductionVisibility(player.getUniqueId());
    }

    private void applyIntroductionVisibility(UUID uuid) {
        if (!isIntroductionPhase() || plugin.getGameManager().getBasePlayerArea(uuid) != this)
            return;
        plugin.getVisibilityManager()
                .seeTeammates(
                        uuid,
                        visibilityOwner,
                        MessageConfig.codeText("riptide-rush-area.finish-formal-preparation-1"));
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    @Override
    public boolean isSpectatorLocationAllowed(@NotNull Location location) {
        return introductionRun != null
                ? introductionArena().contains(location)
                : super.isSpectatorLocationAllowed(location);
    }

    public RiptideRushArea(
            RuntimePlugin plugin, RiptideRushConfig config, boolean firstTime, String areaName) {
        super(plugin, GameTypeEnum.RiptideRush, new RiptideRushHandler(plugin), config);
        getGameHandler().setArea(this);
        config.setAreaName(areaName);
        if (firstTime) {
            transitionTo(GameStageEnum.WAITING);
        }
    }

    @Override
    public void onWorldMounted() {
        if (upcomingCourse == null) geometry = null;
    }

    private String lessonName;

    @Override
    protected ArenaLease acquireAuxiliaryWorlds() {
        if (!introductionRequested()) return ArenaLease.empty();
        var manager = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH);
        return manager == null
                ? ArenaLease.empty()
                : manager.acquireLesson(name -> lessonName = name);
    }

    @Override
    protected void onWorldReleased() {
        lessonName = null;
    }

    @Override
    public java.util.Set<String> eventWorlds() {
        var manager = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH);
        String lesson = lessonName;
        if (lesson == null
                && manager != null
                && manager.lessonEnabled()
                && !manager.publishedLesson()) lesson = "riptide_introduction";
        return lesson != null && !lesson.equals(getWorldName())
                ? java.util.Set.of(getWorldName(), lesson)
                : super.eventWorlds();
    }

    public void preloadMap() {
        geometry = null;
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> locations = new ArrayList<>();
        addIfPresent(locations, getGameConfig().getStartPoint());
        addIfPresent(locations, getGameConfig().getFinishPoint());
        addIfPresent(locations, getGameConfig().getSpectatorSpawnPoint());
        return locations;
    }

    private static void addIfPresent(List<Location> locations, Location location) {
        if (location != null) locations.add(location);
    }

    @Override
    protected void startFormalPreparation() {
        CompletableFuture<Boolean> ready;
        if (upcomingCourse == null) {
            ready =
                    prepareCourse(
                            getGameConfig(), () -> getGameStageEnum() == GameStageEnum.PREPARATION);
        } else {
            if (!upcomingCourse.readyFor(getExecutionContext())) {
                failCurrentRun(
                        new IllegalStateException("Riptide course belongs to another round"));
                return;
            }
            ready = upcomingCourse.ready;
            upcomingCourse = null;
        }
        long epoch = generationEpoch;
        ready.whenComplete(
                (built, error) -> {
                    if (generationEpoch != epoch || getGameStageEnum() != GameStageEnum.PREPARATION)
                        return;
                    if (error != null || !Boolean.TRUE.equals(built)) {
                        logGame(
                                Level.SEVERE,
                                MessageConfig.codeText(
                                        "riptide-rush-area.start-formal-preparation-3"),
                                MessageConfig.codeText(
                                        "riptide-rush-area.start-formal-preparation-5", error));
                        abortAndReset();
                        return;
                    }
                    try {
                        finishFormalPreparation();
                    } catch (RuntimeException failure) {
                        logGame(
                                Level.SEVERE,
                                MessageConfig.codeText(
                                        "riptide-rush-area.start-formal-preparation-3"),
                                MessageConfig.codeText(
                                        "riptide-rush-area.start-formal-preparation-4", failure));
                        abortAndReset();
                    }
                });
    }

    private CompletableFuture<Boolean> prepareCourse(
            RiptideRushConfig config, BooleanSupplier phase) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        long epoch = ++generationEpoch;
        long gameGeneration = captureGameGeneration();
        BooleanSupplier current =
                () ->
                        generationEpoch == epoch
                                && captureGameGeneration() == gameGeneration
                                && plugin.isLoaded()
                                && phase.getAsBoolean();
        try {
            coursePlan = RiptideCoursePlanner.plan(config, config.nextCourseSeed());
            geometry = config.resolveGeometry(coursePlan);
            logGame(
                    Level.INFO,
                    MessageConfig.codeText("riptide-rush-area.start-formal-preparation-3"),
                    "seed="
                            + coursePlan.seed()
                            + " generator="
                            + coursePlan.algorithmVersion()
                            + " ticks="
                            + coursePlan.estimatedTicks()
                            + " length="
                            + coursePlan.totalSteps()
                            + " mathMin="
                            + config.getMinimumOperand()
                            + " mathMax="
                            + config.getMaximumOperand()
                            + " plan="
                            + new com.google.gson.Gson().toJson(coursePlan.logLevels()));
            List<Location> chunks = new ArrayList<>();
            var reserved = config.resolveGenerationGeometry();
            for (int step = -geometry.halfLength(); step <= reserved.totalSteps(); step += 16)
                chunks.add(geometry.centerAt(step));
            chunks.add(geometry.centerAt(reserved.totalSteps() + geometry.halfLength()));
            var finishPlatform = config.resolveFinishPlatform();
            if (finishPlatform != null) chunks.addAll(finishPlatform.preloadLocations(geometry));
            ArenaChunkPreloader.preload(plugin, chunks, 1, courseTickets, current)
                    .whenComplete(
                            (unused, preloadFailure) -> {
                                if (!current.getAsBoolean()) {
                                    result.complete(false);
                                    return;
                                }
                                if (preloadFailure != null) {
                                    result.completeExceptionally(preloadFailure);
                                    return;
                                }
                                RiptideCourseGenerator.generateAsync(
                                                plugin, config, coursePlan, current)
                                        .whenComplete(
                                                (built, failure) -> {
                                                    if (!current.getAsBoolean()) {
                                                        result.complete(false);
                                                        return;
                                                    }
                                                    if (failure != null) {
                                                        result.completeExceptionally(failure);
                                                        return;
                                                    }
                                                    if (!Boolean.TRUE.equals(built)) {
                                                        result.complete(false);
                                                        return;
                                                    }
                                                    try {
                                                        courseReveal =
                                                                new RiptideCourseReveal(
                                                                        config,
                                                                        geometry,
                                                                        coursePlan.levels());
                                                        result.complete(true);
                                                    } catch (RuntimeException error) {
                                                        result.completeExceptionally(error);
                                                    }
                                                });
                            });
        } catch (RuntimeException exception) {
            result.completeExceptionally(exception);
        }
        return result;
    }

    private void finishFormalPreparation() {
        resolveGeneratedLevels();
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null)
                plugin.getGameManager().getSpectatorManager().resumeParticipant(player, this);
        }
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();
        for (UUID uuid : gamePlayers)
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.codeText(
                                    "riptide-rush-area.finish-formal-preparation-1"));
        assignAndTeleportSpawns();
        announceGamePreparation(RiptideRushMessages.RIPTIDE_RUSH_START_PREPARATION);
        startFinalCountdown(
                GameMessages.GAME_RIPTIDE_RUSH,
                RiptideRushMessages.RIPTIDE_RUSH_GAME_START_TITLE,
                RiptideRushMessages.RIPTIDE_RUSH_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        passRun = new RiptidePassRun(geometry, coursePlan.levels(), getGameConfig());
        rhythmRun = new RiptideRhythmRun(geometry, coursePlan.levels());
        captureStarters();
        notices.reset();

        math.start();

        if (!roundClock()
                .start(
                        getGameConfig().getTimer(),
                        seconds -> {
                            refreshGameBar();
                        },
                        this::endGame)) return;
        eachGameTick(0L, this::tickCourse);
    }

    /** Called once at the end of countdown, independently for each round. */
    void captureStarters() {
        roundLedger.start(
                gamePlayers,
                id -> {
                    Player player = Bukkit.getPlayer(id);
                    return player != null
                            && player.isOnline()
                            && !player.isDead()
                            && isGameplayParticipant(player);
                });
        raftShields.clear();
        for (UUID id : gamePlayers) {
            if (roundLedger.out(id)) plugin.getVisibilityManager().release(id, visibilityOwner);
            else raftShields.add(id);
        }
    }

    private void tickCourse() {
        if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
        try {
            courseTick.checkFallenPlayers();
            courseTick.tickCourseStep();
        } finally {
            if (getGameStageEnum() == GameStageEnum.PROGRESS && roundLedger.exhausted()) {
                // endGame performs a final position/math sample before flushing this same batch.
                endGame();
            } else {
                courseTick.flushEliminations();
            }
        }
    }

    List<Player> coursePlayers() {
        return gamePlayers.stream()
                .filter(uuid -> !roundLedger.out(uuid))
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(this::isGameplayParticipant)
                .toList();
    }

    void logChallenge(Level level, String event, String message) {
        logGame(level, event, message);
    }

    public boolean isColorFloorParticipant(Player player) {
        return (stops.floor()
                        || (introductionRun != null
                                && introductionRun.isColorFloorParticipant(player)))
                && isGameplayParticipant(player)
                && !roundLedger.out(player.getUniqueId());
    }

    private void refreshGameBar() {
        if (geometry == null || getGameStageEnum() != GameStageEnum.PROGRESS) return;
        String title =
                RiptideRushMessages.RIPTIDE_RUSH_BOSS_BAR
                        .replace("%alive%", String.valueOf(getSurvivedPlayerNums()))
                        .replace("%total%", String.valueOf(roundLedger.total(gamePlayers.size())))
                        .replace("%time%", CoreMessages.bossBarTime(getTimer()))
                        .replace(
                                "%speed%",
                                String.format(
                                        java.util.Locale.ROOT, "%.1f", courseTick.currentSpeed()));
        timerBar.show(title, getTimer(), getGameConfig().getTimer());
    }

    /** MONITOR only records; all feedback and elimination happen in the following course tick. */
    public void recordMathMovement(Player player, Location from, Location to) {
        if (!isGameplayParticipant(player)) return;
        if (getGameStageEnum() != GameStageEnum.PROGRESS || roundLedger.out(player.getUniqueId()))
            return;
        math.record(player, from, to);
    }

    synchronized void eliminateBatch(
            @NotNull Collection<UUID> candidates, @NotNull String reason, boolean announce) {
        courseTick.eliminateBatch(candidates, reason, announce);
    }

    @Override
    public synchronized void endGame() {
        if (ending
                || getGameStageEnum() == GameStageEnum.WAITING
                || getGameStageEnum() == GameStageEnum.END) return;
        ending = true;
        // Finish accepted movement and offline/fall checks before awarding a timed-out round.
        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            courseTick.checkFallenPlayers();
            math.resolve();
        }
        courseTick.flushEliminations();
        cancelTasks();
        if (isSettlementAllowed()) calculatePoints();
        beginPostGameSettlement();

        if (!isFormalEventRun()
                || !plugin.getScheduleManager().hasNextRound(GameTypeEnum.RiptideRush)) {
            setParticipantMode(GameMode.ADVENTURE);
            resetParticipants();
        }
        finishGameSettlement(
                () -> {
                    for (UUID winner : roundLedger.winners()) {
                        audience()
                                .message(
                                        RiptideRushMessages.RIPTIDE_RUSH_WINNER.replace(
                                                "%player%",
                                                Objects.toString(
                                                        playerManager.getPlayerName(winner),
                                                        winner.toString().substring(0, 8))));
                    }
                    audience().message(getTeamPointsRank());
                    announceGameEnd(
                            RiptideRushMessages.RIPTIDE_RUSH_GAME_END_TITLE,
                            RiptideRushMessages.RIPTIDE_RUSH_GAME_END_SUBTITLE);
                });
    }

    private void calculatePoints() {
        roundLedger.placementBonuses().forEach(this::addPlayerPoints);
    }

    @Override
    public void resetArea() {
        cancelTasks();
        playerSpawnLocations.clear();
        notices.reset();
        raftShields.clear();
        roundLedger.clear();
        fallChecks.clear();
        departure.clear();
        coursePlan = null;
        geometry = null;
        movementBudget = 0D;
        completedSteps = 0;
        boostAnnounced = false;
        announcedSpeedStage = 0;
        finalSprintAnnounced = false;
        ending = false;
        if (!isRoundTransitionPending()) preloadMap();
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> abortAndReset() {
        if (!Bukkit.isPrimaryThread()) return super.abortAndReset();
        if (upcomingCourse != null
                && !isFormalEventRun()
                && upcomingCourse.owner.equals(
                        plugin.getScheduleManager().formalRound(GameTypeEnum.RiptideRush)))
            plugin.getScheduleManager().endGameSchedule(GameTypeEnum.RiptideRush);
        return super.abortAndReset();
    }

    RiptidePassRun passRun;
    RiptideRhythmRun rhythmRun;
    RiptideCourseReveal courseReveal;

    private void cancelCourse() {
        var pending = upcomingCourse;
        upcomingCourse = null;
        generationEpoch++;
        try {
            RiptideCourseGenerator.cancel(
                    geometry == null ? getWorld() : geometry.centerAt(0).getWorld());
            if (courseReveal != null) {
                courseReveal.close();
                courseReveal = null;
            }
            ArenaChunkPreloader.release(plugin, courseTickets);
        } finally {
            if (pending != null) {
                coursePlan = null;
                geometry = null;
                pending.ready.complete(false);
            }
        }
    }

    private void cancelTasks() {
        cancelCourse();
        cancelIntroduction();
        if (passRun != null) {
            passRun.close();
            passRun = null;
        }
        if (rhythmRun != null) {
            rhythmRun.close();
            rhythmRun = null;
        }
        stops.close();
        math.clear();
        fallChecks.clear();
        departure.clear();
        plugin.getVisibilityManager().releaseAll(gamePlayers, visibilityOwner);
        for (UUID uuid : new ArrayList<>(spawnCollisionStates.keySet()))
            restoreSpawnCollision(uuid);
        teamCollisions.close();
        roundClock().cancel();
    }

    @Override
    public void dispose() {
        cancelTasks();
        super.dispose();
    }

    private void resolveGeneratedLevels() {
        stops.configure(geometry, coursePlan);
        math.configure(
                geometry,
                RiptideMathRun.gates(
                        geometry,
                        coursePlan.levels(),
                        getGameConfig().getMinimumOperand(),
                        getGameConfig().getMaximumOperand()));
    }

    private final Map<UUID, Boolean> spawnCollisionStates = new java.util.HashMap<>();
    private final RiptideTeamCollisions teamCollisions = new RiptideTeamCollisions();

    private void disableSpawnCollision(Player player) {
        spawnCollisionStates.putIfAbsent(player.getUniqueId(), player.isCollidable());
        player.setCollidable(false);
        // setCollidable alone does not disable the client's native-team pushing prediction.
        teamCollisions.disable(player);
    }

    private void restoreSpawnCollision(UUID uuid) {
        teamCollisions.restore(uuid);
        Boolean previous = spawnCollisionStates.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (previous != null && player != null) player.setCollidable(previous);
    }

    @Override
    protected void onParticipantCleared(Player player) {
        restoreSpawnCollision(player.getUniqueId());
    }

    private void assignAndTeleportSpawns() {
        for (ChampionshipTeam team : gameTeams) {
            List<UUID> members = gamePlayers.stream().filter(team::isTeamMember).sorted().toList();
            for (int index = 0; index < members.size(); index++) {
                UUID uuid = members.get(index);
                Location location = geometry.teamSpawn(index);
                playerSpawnLocations.put(uuid, location);
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    disableSpawnCollision(player);
                    plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
                    player.setFallDistance(0F);
                    player.teleport(location);
                }
            }
        }
    }

    public void teleportPlayerToSpawnPoint(@NotNull Player player) {
        Location target =
                isIntroductionPhase()
                        ? getPreparationTeleportLocation(getSpectatorSpawnLocation())
                        : playerSpawnLocations.getOrDefault(
                                player.getUniqueId(), getGameConfig().getStartPoint());
        if (target != null) {
            if (!isIntroductionPhase()) disableSpawnCollision(player);
            player.teleport(target);
        }
        player.setFallDistance(0F);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) return;
        GameStageEnum stage = getGameStageEnum();
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        event.getDrops().clear();
        if (stage == GameStageEnum.PROGRESS)
            eliminateBatch(
                    List.of(player.getUniqueId()),
                    RiptideRushMessages.RIPTIDE_RUSH_REASON_FELL,
                    true);
        long epoch = generationEpoch;
        scheduleParticipantRespawn(
                player,
                () -> {
                    if (generationEpoch != epoch) return;
                    GameStageEnum current = getGameStageEnum();
                    if (current == GameStageEnum.PREPARATION
                            || current == GameStageEnum.COUNTDOWN) {
                        teleportPlayerToSpawnPoint(player);
                        player.setGameMode(GameMode.ADVENTURE);
                    } else if (current == GameStageEnum.PROGRESS) {
                        recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
                    } else {
                        recovery().returnToLobby(player);
                    }
                });
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        if (introductionRun != null) introductionRun.disconnected(event.getPlayer().getUniqueId());
        stops.restoreInventory(event.getPlayer());
        restoreSpawnCollision(event.getPlayer().getUniqueId());
        plugin.getVisibilityManager().release(event.getPlayer().getUniqueId(), visibilityOwner);
        if (getGameStageEnum() == GameStageEnum.PROGRESS && !notAreaPlayer(event.getPlayer()))
            eliminateBatch(
                    List.of(event.getPlayer().getUniqueId()),
                    RiptideRushMessages.RIPTIDE_RUSH_REASON_DISCONNECTED,
                    true);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;
        GameStageEnum stage = getGameStageEnum();
        if (stage == GameStageEnum.PROGRESS || roundLedger.out(player.getUniqueId())) {
            // Reconnect is never an admission path, even if a quit callback was missed.
            if (stage == GameStageEnum.PROGRESS && !roundLedger.out(player.getUniqueId()))
                eliminateBatch(
                        List.of(player.getUniqueId()),
                        RiptideRushMessages.RIPTIDE_RUSH_REASON_DISCONNECTED,
                        false);
            recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
        } else if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
            teleportPlayerToSpawnPoint(player);
            player.setGameMode(GameMode.ADVENTURE);
        } else {
            recovery().teleportToLobby(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
        if ((stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN)
                && !roundLedger.out(player.getUniqueId()))
            plugin.getVisibilityManager()
                    .seeTeammates(
                            player.getUniqueId(),
                            visibilityOwner,
                            MessageConfig.codeText(
                                    "riptide-rush-area.finish-formal-preparation-1"));
        else plugin.getVisibilityManager().release(player.getUniqueId(), visibilityOwner);
        plugin.getVisibilityManager().reconcilePlayer(player.getUniqueId());
    }

    public boolean isEliminated(@NotNull UUID uuid) {
        return gamePlayers.contains(uuid) && roundLedger.out(uuid);
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        roundLedger.eliminate(Set.of(id));
        raftShields.remove(id);
    }

    public int getSurvivedPlayerNums() {
        return roundLedger.remaining(gamePlayers.size());
    }

    public int getCourseProgressPercent() {
        return geometry == null
                ? 0
                : (int) Math.clamp(100D * completedSteps / geometry.totalSteps(), 0D, 100D);
    }

    public String getColorFloorRoundProgress() {
        return stops.floorProgress();
    }

    /**
     * Reads the existing runtime state; sidebar refreshes must never regenerate or validate a
     * course.
     */
    public String getCurrentChallengeKey() {
        if (getGameStageEnum() == GameStageEnum.END) return "ended";
        if (getGameStageEnum() != GameStageEnum.PROGRESS || geometry == null) return "waiting";
        if (departure.active()) return "departing";
        if (passRun != null && passRun.active())
            return passRun.sideMathActive() ? "side-math" : "side-sweep";
        if (stops.floor()) return "color-floor";
        if (stops.dodging()) return "dodge";
        if (notices.hasQuestion()) return "math";
        if (coursePlan != null) {
            for (var level : coursePlan.levels()) {
                if (!level.stopsRaft()
                        && completedSteps + geometry.halfLength() >= level.step()
                        && completedSteps
                                <= level.step() + level.extent() + geometry.halfLength()) {
                    return level.kind().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
                }
            }
        }
        return "moving";
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        if (introductionRun != null) return introductionArena().spectatorSpawn();
        Location location = getGameConfig().getSpectatorSpawnPoint();
        if (location != null) return location;
        World world = Bukkit.getWorld(getWorldName());
        if (world != null) return world.getSpawnLocation();
        return CCConfig.lobbyLocation();
    }

    @Override
    public Location getAdminTeleportLocation() {
        Location start = getGameConfig().getStartPoint();
        return start == null ? getSpectatorSpawnLocation() : start;
    }

    @Override
    public RiptideRushConfig getGameConfig() {
        return (RiptideRushConfig) gameConfig;
    }

    @Override
    public RiptideRushHandler getGameHandler() {
        return (RiptideRushHandler) gameHandler;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        sidebar.put("riptide.progress", getCourseProgressPercent() + "%");
        sidebar.put("riptide.alive", Integer.toString(getSurvivedPlayerNums()));
        String key = getCurrentChallengeKey();
        sidebar.put(
                "riptide.challenge",
                sidebar.value("riptide.challenge." + key, "-")
                        .replace("{round}", getColorFloorRoundProgress()));
    }
}
