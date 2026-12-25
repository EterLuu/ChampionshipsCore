package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.game.flow.MultiBoutMatchFlow;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.game.venue.ProceduralCourseVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseReveal;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideMathRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptidePassRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideRhythmRun;
import ink.ziip.championshipscore.games.riptiderush.presentation.RiptideRushSidebar;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class RiptideRushSession extends MultiTeamMatchSession<RiptideRushConfig> {
    private final RiptideCourseTick courseTick =
            new RiptideCourseTick(this, plugin.getPlayerManager(), plugin);

    final RiptideNotices notices = new RiptideNotices();
    private final Map<UUID, Location> playerSpawnLocations = new ConcurrentHashMap<>();
    final Set<UUID> raftShields = ConcurrentHashMap.newKeySet();
    final RiptideRoundLedger roundLedger =
            new RiptideRoundLedger(config.games().riptideRush().scoring());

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

    private RiptideIntroductionRun introductionRun;
    private boolean lessonFinished;
    private final RiptideRushSlot arena;
    private RiptideCourseBuild course;

    @Override
    protected void onWorldsReady() {
        course = arena.takeCourse();
        course.plan(config);
        coursePlan = course.coursePlan;
        geometry = course.geometry;
    }

    private int[] stageSteps;

    @Override
    protected ProceduralCourseVenue createVenue() {
        if (coursePlan == null) return (ProceduralCourseVenue) slot.venue();
        var min = config.getAreaPos1();
        var max = config.getAreaPos2();
        var world = config.runtimeWorldName();
        var track = geometry;
        var steps =
                coursePlan.levels().stream()
                        .mapToInt(RiptideCoursePlan.Level::step)
                        .distinct()
                        .sorted()
                        .toArray();
        stageSteps = steps;
        return new ProceduralCourseVenue(
                steps.length + 1,
                index -> {
                    int start = index == 0 ? 0 : steps[index - 1];
                    double from = index == 0 ? Double.NEGATIVE_INFINITY : start;
                    double to = index == steps.length ? Double.POSITIVE_INFINITY : steps[index];
                    return new SingleArenaVenue(
                            List.of(track.centerAt(start)),
                            index == 0 ? config.getSpectatorSpawnPoint() : null,
                            at -> {
                                if (at.getWorld() == null
                                        || !at.getWorld().getName().equals(world)
                                        || min == null
                                        || max == null
                                        || !at.toVector().isInAABB(min, max)) return false;
                                double offset = track.forwardOffset(at, 0);
                                return offset >= from && offset < to;
                            });
                });
    }

    // Stage changes share the raft, clock and movement history. Mechanics still use the same plan.
    void advanceStage() {
        if (flow.index() < stageSteps.length
                && completedSteps >= stageSteps[flow.index()]
                && completedSteps < geometry.totalSteps()) finishBout();
        else if (courseReveal != null) courseReveal.tick(completedSteps);
    }

    private RiptideIntroductionSession introductionArena() {
        return arena.lesson();
    }

    @Override
    public Location lessonSpawn() {
        if (lessonFinished) return null;
        if (introductionRun != null) return introductionRun.respawn();
        if (slot.isEventRun()) {
            RiptideIntroductionSession arena = introductionArena();
            if (arena != null && arena.availableTo(this)) return arena.spawn();
        }
        return null;
    }

    @Override
    public boolean interactiveIntroduction() {
        RiptideIntroductionSession arena = introductionArena();
        return arena != null && arena.availableTo(this);
    }

    @Override
    public void onIntroductionStarted() {
        RiptideIntroductionSession arena = introductionArena();
        if (arena != null) introductionRun = arena.begin(this);
        if (introductionRun != null) {
            // Apply the teaching arena's participant visibility before the first teleport.  The
            // lesson re-applies this for newly admitted/reconnected players, but doing it here
            // closes the one-tick window in which opponents could remain visible from the lobby.
            applyIntroductionVisibility();
            slot.teleportAllSpectators(arena.spectatorSpawn());
            introductionRun.start(roundTasks());
        }
    }

    private void applyIntroductionVisibility() {
        if (!slot.isIntroductionPhase()) return;
        for (UUID uuid : participants()) {
            if (plugin.getGameManager().getBasePlayerArea(uuid) != slot) continue;
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.logText(
                                    "logs.games.RiptideRush.session.teammates-visible"));
            plugin.getVisibilityManager().reconcilePlayer(uuid);
        }
    }

    @Override
    public void onIntroductionStopped() {
        boolean hadActivity = introductionRun != null;
        if (introductionRun != null) introductionRun.close();
        introductionRun = null;
        if (hadActivity) {
            lessonFinished = true;
            Location waiting = arena.waitingSpawn();
            if (waiting != null) {
                boolean onCourse = inside(waiting);
                var waitingSlots =
                        SpawnScatterUtil.compact(
                                waiting,
                                participants(),
                                generationEpoch,
                                at -> !onCourse || inside(at));
                playerSpawnLocations.clear();
                playerSpawnLocations.putAll(waitingSlots);
                for (UUID uuid : participants()) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player == null || plugin.getGameManager().getBasePlayerArea(uuid) != slot)
                        continue;
                    if (isGameplayParticipant(player)) {
                        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
                        player.setFallDistance(0F);
                        player.teleport(waitingSlots.get(uuid).clone());
                    } else if (slot.isManagedSpectator(player))
                        slot.teleportSpectatorAsync(player, spectatorSpawn());
                }
            }
            slot.teleportAllSpectators(spectatorSpawn());
        }
    }

    void prepareIntroductionParticipant(Player player) {
        if (!slot.isIntroductionPhase() || !isGameplayParticipant(player)) return;
        disableSpawnCollision(player);
        applyIntroductionVisibility(player.getUniqueId());
    }

    private void applyIntroductionVisibility(UUID uuid) {
        if (!slot.isIntroductionPhase() || plugin.getGameManager().getBasePlayerArea(uuid) != slot)
            return;
        plugin.getVisibilityManager()
                .seeTeammates(
                        uuid,
                        visibilityOwner,
                        MessageConfig.logText("logs.games.RiptideRush.session.teammates-visible"));
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    @Override
    public boolean allowsSpectator(@NotNull Location location) {
        return introductionRun != null ? introductionArena().contains(location) : inside(location);
    }

    public RiptideRushSession(SessionContext<RiptideRushConfig> request) {
        super(
                request,
                new MultiBoutMatchFlow(s -> ((RiptideRushSession) s).finishedCourse(), false));
        arena = (RiptideRushSlot) slot;
    }

    @Override
    protected void onOpen() {
        var bindings = new RiptideRushEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.LOW, bindings::handleRoutedPlayerMoveLow);
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> locations = new ArrayList<>();
        addIfPresent(locations, config.getStartPoint());
        addIfPresent(locations, config.getFinishPoint());
        addIfPresent(locations, config.getSpectatorSpawnPoint());
        return locations;
    }

    private static void addIfPresent(List<Location> locations, Location location) {
        if (location != null) locations.add(location);
    }

    @Override
    public void prepareBout(int index) {
        if (index > 0) {
            if (courseReveal != null) courseReveal.tick(completedSteps);
            return;
        }
        var ready =
                course.generate(config, () -> current() && stage() == GameStageEnum.PREPARATION);
        long epoch = generationEpoch;
        ready.whenComplete(
                (built, error) -> {
                    if (!current()
                            || generationEpoch != epoch
                            || stage() != GameStageEnum.PREPARATION) return;
                    if (error != null || !Boolean.TRUE.equals(built)) {
                        slot.log(
                                Level.SEVERE,
                                MessageConfig.logText(
                                        "logs.games.RiptideRush.session.random-course"),
                                MessageConfig.logText(
                                        "logs.games.RiptideRush.session.generation-failed", error));
                        abortAndReset();
                        return;
                    }
                    try {
                        courseReveal = course.courseReveal;
                        finishFormalPreparation();
                    } catch (RuntimeException failure) {
                        slot.log(
                                Level.SEVERE,
                                MessageConfig.logText(
                                        "logs.games.RiptideRush.session.random-course"),
                                MessageConfig.logText(
                                        "logs.games.RiptideRush.session.preparation-failed",
                                        failure));
                        abortAndReset();
                    }
                });
    }

    private void finishFormalPreparation() {
        resolveGeneratedLevels();
        recovery.resetParticipants();
        for (UUID uuid : participants())
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.logText(
                                    "logs.games.RiptideRush.session.teammates-visible"));
        assignAndTeleportSpawns();
        audience.preparation(RiptideRushMessages.RIPTIDE_RUSH_START_PREPARATION);
        startFinalCountdown(
                5,
                slot.getGameTypeEnum().toString(),
                RiptideRushMessages.RIPTIDE_RUSH_GAME_START_TITLE,
                RiptideRushMessages.RIPTIDE_RUSH_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        passRun = new RiptidePassRun(geometry, coursePlan.levels(), config);
        rhythmRun = new RiptideRhythmRun(geometry, coursePlan.levels());
        captureStarters();
        notices.reset();

        math.start();

        if (!roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            refreshGameBar();
                        },
                        this::finishBout)) return;
        eachGameTick(0L, this::tickCourse);
    }

    /** Called once at the end of countdown, independently for each round. */
    void captureStarters() {
        roundLedger.start(
                participants(),
                id -> {
                    Player player = Bukkit.getPlayer(id);
                    return player != null && player.isOnline() && isGameplayParticipant(player);
                });
        raftShields.clear();
        for (UUID id : participants()) {
            if (roundLedger.out(id)) plugin.getVisibilityManager().release(id, visibilityOwner);
            else raftShields.add(id);
        }
    }

    private void tickCourse() {
        if (stage() != GameStageEnum.PROGRESS) return;
        try {
            courseTick.checkFallenPlayers();
            courseTick.tickCourseStep();
        } finally {
            if (stage() == GameStageEnum.PROGRESS && roundLedger.exhausted()) {
                // endGame performs a final position/math sample before flushing this same batch.
                finishBout();
            } else {
                courseTick.flushEliminations();
            }
        }
    }

    List<Player> coursePlayers() {
        return participants().stream()
                .filter(uuid -> !roundLedger.out(uuid))
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(this::isGameplayParticipant)
                .toList();
    }

    void logChallenge(Level level, String event, String message) {
        slot.log(level, event, message);
    }

    public boolean isColorFloorParticipant(Player player) {
        return (stops.floor()
                        || (introductionRun != null
                                && introductionRun.isColorFloorParticipant(player)))
                && isGameplayParticipant(player)
                && !roundLedger.out(player.getUniqueId());
    }

    private void refreshGameBar() {
        if (geometry == null || stage() != GameStageEnum.PROGRESS) return;
        String title =
                RiptideRushMessages.RIPTIDE_RUSH_BOSS_BAR
                        .replace("%alive%", String.valueOf(getSurvivedPlayerNums()))
                        .replace(
                                "%total%", String.valueOf(roundLedger.total(participants().size())))
                        .replace("%time%", CoreMessages.bossBarTime(remainingSeconds()))
                        .replace(
                                "%speed%",
                                String.format(
                                        java.util.Locale.ROOT, "%.1f", courseTick.currentSpeed()));
        timerBar.show(title, remainingSeconds(), config.getTimer());
    }

    /** MONITOR only records; all feedback and elimination happen in the following course tick. */
    public void recordMathMovement(Player player, Location from, Location to) {
        if (!isGameplayParticipant(player)) return;
        if (stage() != GameStageEnum.PROGRESS || roundLedger.out(player.getUniqueId())) return;
        math.record(player, from, to);
    }

    synchronized void eliminateBatch(
            @NotNull Collection<UUID> candidates, @NotNull String reason, boolean announce) {
        courseTick.eliminateBatch(candidates, reason, announce);
    }

    @Override
    protected void beforeSettlement() {
        // Finish accepted movement and offline/fall checks before awarding a timed-out round.
        if (stage() == GameStageEnum.PROGRESS) {
            courseTick.checkFallenPlayers();
            math.resolve();
        }
        courseTick.flushEliminations();
        cancelTasks();
        calculatePoints();
    }

    @Override
    protected void publishResult() {
        for (UUID winner : roundLedger.winners()) {
            audience.message(
                    RiptideRushMessages.RIPTIDE_RUSH_WINNER.replace(
                            "%player%",
                            Objects.toString(
                                    plugin.getPlayerManager().getPlayerName(winner),
                                    winner.toString().substring(0, 8))));
        }
        audience.message(slot.getTeamPointsRank());
        audience.end(
                RiptideRushMessages.RIPTIDE_RUSH_GAME_END_TITLE,
                RiptideRushMessages.RIPTIDE_RUSH_GAME_END_SUBTITLE);
    }

    private void calculatePoints() {
        roundLedger.placementBonuses().forEach(this::addPlayerPoints);
    }

    @Override
    public void resetArena() {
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

        if (!slot.isRoundTransitionPending())
            slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    RiptidePassRun passRun;
    RiptideRhythmRun rhythmRun;
    RiptideCourseReveal courseReveal;

    private void cancelTasks() {
        if (course != null) course.close();
        generationEpoch++;
        courseReveal = null;
        if (current()) slot.cancelIntroduction();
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
        plugin.getVisibilityManager().releaseAll(participants(), visibilityOwner);
        for (UUID uuid : new ArrayList<>(spawnCollisionStates.keySet()))
            restoreSpawnCollision(uuid);
        teamCollisions.close();
        roundClock().cancel();
    }

    @Override
    protected void onClose() {
        cancelTasks();
    }

    private void resolveGeneratedLevels() {
        stops.configure(geometry, coursePlan);
        math.configure(
                geometry,
                RiptideMathRun.gates(
                        geometry,
                        coursePlan.levels(),
                        config.getMinimumOperand(),
                        config.getMaximumOperand()));
    }

    private final Map<UUID, Boolean> spawnCollisionStates = new java.util.HashMap<>();
    private final RiptideTeamCollisions teamCollisions = new RiptideTeamCollisions();

    private void disableSpawnCollision(Player player) {
        spawnCollisionStates.putIfAbsent(player.getUniqueId(), player.isCollidable());
        player.setCollidable(false);
        // setCollidable alone does not disable the client's native-team pushing prediction.
        teamCollisions.disable(player);
    }

    void restoreSpawnCollision(UUID uuid) {
        teamCollisions.restore(uuid);
        Boolean previous = spawnCollisionStates.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (previous != null && player != null) player.setCollidable(previous);
    }

    private void assignAndTeleportSpawns() {
        playerSpawnLocations.clear();
        int index = 0;
        for (UUID uuid : participants().stream().sorted().toList()) {
            Location location = null;
            while (location == null && index < geometry.spawnCapacity())
                location =
                        SpawnScatterUtil.supported(
                                geometry.deckSpawn(index++),
                                at ->
                                        at.getY() == geometry.floorY() + 1
                                                && geometry.containsMovingRaftHorizontally(
                                                        at, 0, -.3));
            if (location == null) throw new IllegalStateException("Insufficient safe deck area");
            playerSpawnLocations.put(uuid, location);
        }
        for (var entry : playerSpawnLocations.entrySet()) {
            UUID uuid = entry.getKey();
            var location = entry.getValue().clone();
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                respawns.restore(
                        player,
                        () -> {
                            // Spectators already have collision disabled. Capture their original
                            // state only after the spectator snapshot has been restored.
                            if (!slot.isManagedSpectator(player)) disableSpawnCollision(player);
                            return player.teleport(location);
                        },
                        GameMode.ADVENTURE,
                        () -> disableSpawnCollision(player));
            }
        }
    }

    public void teleportPlayerToSpawnPoint(@NotNull Player player) {
        Location target =
                slot.isIntroductionPhase()
                        ? slot.getPreparationTeleportLocation(spectatorSpawn())
                        : playerSpawnLocations.getOrDefault(
                                player.getUniqueId(), config.getStartPoint());
        if (target != null) {
            if (!slot.isIntroductionPhase()) disableSpawnCollision(player);
            player.teleport(target);
        }
        player.setFallDistance(0F);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;
        GameStageEnum stage = stage();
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
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (generationEpoch != epoch) return;
                    GameStageEnum current = stage();
                    if (current == GameStageEnum.PREPARATION
                            || current == GameStageEnum.COUNTDOWN
                            || (stage != GameStageEnum.PROGRESS
                                    && current == GameStageEnum.PROGRESS
                                    && !roundLedger.out(player.getUniqueId()))) {
                        teleportPlayerToSpawnPoint(player);
                        player.setGameMode(GameMode.ADVENTURE);
                    } else if (current == GameStageEnum.PROGRESS) {
                        slot.recoveryMechanic().eliminate(player, spectatorSpawn());
                    } else {
                        recovery.returnToLobby(player);
                    }
                });
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        if (introductionRun != null) introductionRun.disconnected(event.getPlayer().getUniqueId());
        stops.restoreInventory(event.getPlayer());
        restoreSpawnCollision(event.getPlayer().getUniqueId());
        plugin.getVisibilityManager().release(event.getPlayer().getUniqueId(), visibilityOwner);
        if (stage() == GameStageEnum.PROGRESS && !slot.notAreaPlayer(event.getPlayer()))
            eliminateBatch(
                    List.of(event.getPlayer().getUniqueId()),
                    RiptideRushMessages.RIPTIDE_RUSH_REASON_DISCONNECTED,
                    true);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;
        GameStageEnum stage = stage();
        if (stage == GameStageEnum.PROGRESS || roundLedger.out(player.getUniqueId())) {
            // Reconnect is never an admission path, even if a quit callback was missed.
            if (stage == GameStageEnum.PROGRESS && !roundLedger.out(player.getUniqueId()))
                eliminateBatch(
                        List.of(player.getUniqueId()),
                        RiptideRushMessages.RIPTIDE_RUSH_REASON_DISCONNECTED,
                        false);
            slot.recoveryMechanic().eliminate(player, spectatorSpawn());
        } else if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
            teleportPlayerToSpawnPoint(player);
            player.setGameMode(GameMode.ADVENTURE);
        } else {
            recovery.teleportToLobby(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
        if ((stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN)
                && !roundLedger.out(player.getUniqueId()))
            plugin.getVisibilityManager()
                    .seeTeammates(
                            player.getUniqueId(),
                            visibilityOwner,
                            MessageConfig.logText(
                                    "logs.games.RiptideRush.session.teammates-visible"));
        else plugin.getVisibilityManager().release(player.getUniqueId(), visibilityOwner);
        plugin.getVisibilityManager().reconcilePlayer(player.getUniqueId());
    }

    public boolean isEliminated(@NotNull UUID uuid) {
        return contains(uuid) && roundLedger.out(uuid);
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        roundLedger.eliminate(Set.of(id));
        raftShields.remove(id);
    }

    public int getSurvivedPlayerNums() {
        return roundLedger.remaining(participants().size());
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
        if (stage() == GameStageEnum.END) return "ended";
        if (stage() != GameStageEnum.PROGRESS || geometry == null) return "waiting";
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
    public Location spectatorSpawn() {
        if (introductionRun != null) return introductionArena().spectatorSpawn();
        Location location = config.getSpectatorSpawnPoint();
        if (location != null) return location;
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world != null) return world.getSpawnLocation();
        return CCConfig.lobbyLocation();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        RiptideRushSidebar.contribute(this, sidebar);
    }

    private boolean finishedCourse() {
        return roundLedger.exhausted()
                || completedSteps >= geometry.totalSteps()
                || roundClock().remaining() == 0;
    }
}
