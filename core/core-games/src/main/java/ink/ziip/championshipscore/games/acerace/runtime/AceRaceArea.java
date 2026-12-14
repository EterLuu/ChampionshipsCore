package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AceRaceMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.daily.DailyRecordType;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.game.instance.multiteam.RaceCompletion;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.config.AceRaceCourseLoader;
import ink.ziip.championshipscore.games.acerace.editor.AceRaceCourseEditor;
import ink.ziip.championshipscore.games.acerace.editor.AceRaceEditorPreview;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceLaunchPads;
import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse;
import ink.ziip.championshipscore.games.acerace.model.AceRaceLine;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgress;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgress.PlacementRange;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgressPoint;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.shared.presentation.DurationText;
import ink.ziip.championshipscore.spi.game.CourseEditor;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A lap race with ordered progress gates and course-bound proximity respawn points. */
public class AceRaceArea extends BaseMultiTeamGameInstance implements CourseEditor {
    private final RaceTrackEffects equipment = new RaceTrackEffects(this, plugin);

    private static final double RIPTIDE_EXTRA_MULTIPLIER = 0.01D;
    AceRaceCourse course = AceRaceCourse.EMPTY;

    final AceRaceLaunchPads launchPads;
    final AceRaceProgress raceProgress = new AceRaceProgress();
    final Map<UUID, AceRaceTrackState> tracks = new HashMap<>();
    private final AceRacePresentation presentation;
    private final int copyIndex;

    public AceRaceArea(RuntimePlugin plugin, AceRaceConfig config) {
        this(plugin, config, 0, true);
    }

    public AceRaceArea(
            RuntimePlugin plugin, AceRaceConfig config, int copyIndex, boolean initializeConfig) {
        super(plugin, GameTypeEnum.AceRace, new AceRaceHandler(plugin), config);
        if (initializeConfig) getGameConfig().initializeConfiguration(plugin.getFolder());
        this.copyIndex = copyIndex;
        presentation = new AceRacePresentation(plugin, this, gamePlayers, raceProgress);
        this.launchPads =
                new AceRaceLaunchPads(
                        plugin,
                        player ->
                                !isDisposed()
                                        && getGameStageEnum() == GameStageEnum.PROGRESS
                                        && player.getWorld() == Bukkit.getWorld(getWorldName())
                                        && isGameplayParticipant(player)
                                        && !raceProgress.isFinished(player.getUniqueId()),
                        this::clearTrackContact);

        getGameHandler().setAceRaceArea(this);
        course = readCourse();
        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public int getCopyIndex() {
        return copyIndex;
    }

    @Override
    protected boolean sharesOverlappingTrackCoordinates() {
        var manager = plugin.getGameManager().getAreaManager(GameTypeEnum.AceRace);
        return manager != null
                && manager.getMapInstances(getGameConfig().getConfigName()).size() > 1;
    }

    @Override
    public void onWorldMounted() {
        plugin.getServer()
                .getWorld(getWorldName())
                .setGameRule(org.bukkit.GameRules.FALL_DAMAGE, false);
        editor().preview(this).ifPresent(AceRaceEditorPreview::refresh);
    }

    public void loadCoursePoints() {
        course = readCourse();
        editor().preview(this).ifPresent(AceRaceEditorPreview::refresh);
    }

    private AceRaceCourse readCourse() {
        return readCourse(-64);
    }

    private AceRaceCourse readCourse(int defaultFallY) {
        return AceRaceCourseLoader.load(
                getGameConfig(),
                getGameConfig().getConfiguredWorld(),
                defaultFallY,
                (action, detail) -> logGame(java.util.logging.Level.WARNING, action, detail));
    }

    public List<AceRaceProgressPoint> getProgressPoints() {
        return course.progressPoints();
    }

    private AceRaceLine getStartLine() {
        AceRaceConfig config = getGameConfig();
        return config.hasStartLine()
                ? new AceRaceLine(config.getStartLinePos1(), config.getStartLinePos2())
                : null;
    }

    private AceRaceLine getFinishLine() {
        AceRaceConfig config = getGameConfig();
        return config.hasFinishLine()
                ? new AceRaceLine(config.getFinishLinePos1(), config.getFinishLinePos2())
                : null;
    }

    public int getRespawnPointBinding(int configIndex) {
        return course.bindingForConfig(configIndex);
    }

    public int getRespawnPointIndexForConfig(int configIndex) {
        return course.loadedIndexForConfig(configIndex);
    }

    public boolean setRespawnPointBinding(int index, int binding) {
        int loadedIndex = getRespawnPointIndexForConfig(index);
        if (loadedIndex < 0
                || index < 0
                || index >= getGameConfig().ensureRespawnPoints().size()
                || binding < -1
                || binding >= course.progressPoints().size()) return false;
        getGameConfig().setRespawnProgressPointBinding(index, binding);
        loadCoursePoints();
        return true;
    }

    private AceRaceCourseEditor editor() {
        return plugin.getGameManager().manager(GameModule.ACE_RACE).getEditor();
    }

    public boolean toggleMapEditPreview(@NotNull Player viewer) {
        return editor().toggle(this, viewer, this::previewCourse);
    }

    public boolean isMapEditPreviewEnabled(EditorSession<?> session) {
        return editor().preview(this).map(preview -> preview.enabled(session)).orElse(false);
    }

    public void disableMapEditPreview(EditorSession<?> session) {
        editor().end(this, session);
    }

    public int mapEditPreviewRespawnIndex(@NotNull Entity entity) {
        return editor().preview(this).map(preview -> preview.markerIndex(entity)).orElse(-1);
    }

    public int mapEditPreviewRespawnIndex(Player viewer, Entity entity) {
        return editor().preview(this)
                .map(preview -> preview.markerIndex(viewer, entity))
                .orElse(-1);
    }

    private AceRaceEditorPreview.Course previewCourse() {
        var world = plugin.getServer().getWorld(getWorldName());
        var markers = new ArrayList<AceRaceEditorPreview.Marker>();
        for (AceRaceCourse.RespawnMarker marker : course.respawns()) {
            markers.add(
                    new AceRaceEditorPreview.Marker(
                            marker.point().destination(world),
                            marker.configIndex(),
                            marker.binding()));
        }
        return new AceRaceEditorPreview.Course(
                world, getGameConfig().getAreaName(), markers, course.progressPoints());
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        // The editor refreshes the primary preview only. Freeze the current course for this run.
        var world = plugin.getServer().getWorld(getWorldName());
        course = readCourse(world.getMinHeight());
        List<Location> locations = new ArrayList<>();
        if (getGameConfig().getStartSpawnPoint() != null)
            locations.add(getGameConfig().getStartSpawnPoint());
        if (getGameConfig().getSpectatorSpawnPoint() != null)
            locations.add(getGameConfig().getSpectatorSpawnPoint());
        for (AceRaceCourse.RespawnMarker marker : course.respawns())
            locations.add(marker.point().destination(world));
        return locations;
    }

    @Override
    public void resetArea() {
        editor().detach(this);
        presentation.close();
        launchPads.stop();
        raceProgress.reset();
        tracks.clear();
    }

    void clearTrackContact(UUID id) {
        var state = tracks.get(id);
        if (state != null) state.clearContact();
    }

    @Override
    protected void prepareArena() {
        editor().detach(this);
        if (course.progressPoints().isEmpty()
                || course.respawns().isEmpty()
                || getGameConfig().getStartSpawnPoint() == null
                || !getGameConfig().hasStartLine()
                || !getGameConfig().hasFinishLine()) {
            logGame(
                    java.util.logging.Level.WARNING,
                    MessageConfig.codeText("ace-race-area.start-game-preparation-1"),
                    MessageConfig.codeText("ace-race-area.start-game-preparation-2"));
            abortAndReset();
            return;
        }

        presentation.hideAllRacersForPreparation();
    }

    @Override
    protected void startFormalPreparation() {
        Location start = getGameConfig().getStartSpawnPoint();
        teleportAllPlayers(start);
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();
        announceGamePreparation(AceRaceMessages.ACE_RACE_START_PREPARATION);
        startGameProgress();
    }

    private void startGameProgress() {
        Location start = getGameConfig().getStartSpawnPoint();
        raceProgress.reset();
        for (UUID uuid : gamePlayers) {
            tracks.put(uuid, new AceRaceTrackState(start, getGameConfig().getStartFallY()));
        }
        startFinalCountdown(
                GameTypeEnum.AceRace.toString(),
                AceRaceMessages.ACE_RACE_GAME_START_TITLE,
                AceRaceMessages.ACE_RACE_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        presentation.scheduleRacerVisibilityUnlock();
        launchPads.start();
        equipment.giveTeamArmor();
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) equipment.handleEnvironmentalEffects(player);
        }
        // The preparation countdown owns the shared timer bar. Ace Race needs a personal lap
        // stopwatch in the same bar, so replace it with one bar per viewer before the live timer
        // starts.
        timerBar.clear();
        roundClock()
                .start(
                        getGameConfig().getTimer(),
                        seconds -> {
                            equipment.refreshEnvironmentalEffects();
                            presentation.updateAceRaceTimerBossBars(seconds);
                        },
                        this::endGame);
    }

    long currentLapElapsedSeconds(@NotNull UUID uuid, long nowNanos) {
        return raceProgress.currentLapSeconds(uuid, nowNanos);
    }

    public void handlePlayerMove(@NotNull PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!isGameplayParticipant(player)) return;
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || raceProgress.isFinished(player.getUniqueId())) return;
        UUID uuid = player.getUniqueId();
        Location current = event.getTo();
        if (current == null) return;
        var track = tracks.get(uuid);
        if (track == null) return;
        Location previous = track.move(current);
        equipment.handleEnvironmentalEffects(player);
        // Apply stations before fall recovery as well: a fast jump into a water ring may cross the
        // station before the next movement event that would otherwise refresh its short effect.
        equipment.handleRedSpeedStation(player, previous, current);
        if (hasReachedActiveFallHeight(player) || notInArea(current)) {
            returnToLatestRespawnPoint(player);
            return;
        }
        equipment.handleTrackBlockFeature(player);

        handleProgressPoint(player, previous, current);
        handleRespawnPoints(player, previous, current);
        handleStartAndFinishLines(player, previous, current);
    }

    /**
     * A normal jump during the arm window wins over the delayed pad impulse; it is never cancelled
     * itself.
     */
    public void handlePlayerJump(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || raceProgress.isFinished(uuid)
                || !launchPads.hasPending(uuid)) return;
        launchPads.cancelPending(uuid);
        clearTrackContact(uuid);
    }

    private void handleProgressPoint(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        int expected = raceProgress.nextPoint(player.getUniqueId());
        // A fast riptide/elytra movement event can cross several gates before Bukkit emits the next
        // movement event. Consume every consecutive gate intersected by this same trajectory
        // instead
        // of leaving the later gates behind the player's new position forever.
        while (expected < course.progressPoints().size()
                && course.progressPoints().get(expected).crossed(previous, current)) {
            advanceProgressPoint(player, expected);
            expected++;
        }
    }

    private void advanceProgressPoint(@NotNull Player player, int progressIndex) {
        AceRaceProgressPoint progressPoint = course.progressPoints().get(progressIndex);
        tracks.get(player.getUniqueId()).fallY = progressPoint.fallY();
        raceProgress.reachPoint(player.getUniqueId(), progressIndex + 1);
        equipment.applyProgressPointEquipment(player, progressPoint.equipment());
        equipment.announceProgressPointEquipment(player, progressPoint.equipment());
        player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.7F, 1F);
    }

    private void handleRespawnPoints(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        UUID uuid = player.getUniqueId();
        var track = tracks.get(uuid);
        if (track == null) return;
        Set<Integer> captured = track.captured;
        for (int index : course.crossedRespawns(previous, current, captured)) {
            AceRaceCourse.RespawnMarker marker = course.respawns().get(index);
            int boundProgressPoint = marker.binding();
            int expected = raceProgress.nextPoint(uuid);
            // A marker may repair exactly one missed gate. Later-course markers cannot be used to
            // shortcut several gates, and markers from an older segment cannot move respawn
            // backward.
            if (boundProgressPoint == expected && expected < course.progressPoints().size()) {
                advanceProgressPoint(player, expected);
                expected++;
            }
            if (boundProgressPoint != expected - 1) continue;

            captured.add(index);
            track.respawn = marker.point().destination(plugin.getServer().getWorld(getWorldName()));
            CoreMessages.sendActionBar(player, MessageConfig.codeText("ux-p3.acerace-checkpoint"));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5F, 1.4F);
        }
    }

    private void handleStartAndFinishLines(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        AceRaceLine startLine = getStartLine();
        AceRaceLine finishLine = getFinishLine();
        if (startLine == null || finishLine == null) return;
        UUID uuid = player.getUniqueId();
        if (!raceProgress.lapRunning(uuid)) {
            if (startLine.crossedAtOrAbove(previous, current))
                raceProgress.startLap(uuid, System.nanoTime());
            return;
        }
        if (raceProgress.nextPoint(uuid) < course.progressPoints().size()
                || !crossedFinishForward(finishLine, previous, current, startLine)) return;

        var result = raceProgress.completeLap(uuid, System.nanoTime());
        int lap = result.number();
        if (getRunMode() == GameRunMode.DAILY) {
            var stats = plugin.getDailyManager().statsManager();
            stats.recordPlayerTime(
                    this, uuid, DailyRecordType.ACERACE_FASTEST_LAP, result.lapMillis());
            if (lap == 3 && getGameConfig().getLaps() == 3)
                stats.recordPlayerTime(
                        this,
                        uuid,
                        DailyRecordType.ACERACE_FASTEST_THREE_LAPS,
                        result.raceMillis());
        }
        if (lap < getGameConfig().getLaps()) {
            resetLapProgress(player, current);
            presentation.updateAceRaceTimerBossBars(getTimer());
            String message =
                    AceRaceMessages.ACE_RACE_LAP_COMPLETED
                            .replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                            .replace("%lap%", String.valueOf(lap))
                            .replace("%total%", String.valueOf(getGameConfig().getLaps()));
            audience().message(message);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1F);
            int nextLap = lap + 1;
            int totalLaps = getGameConfig().getLaps();
            long lapMs = Math.max(0L, result.lapMillis());
            long lapMinutes = lapMs / 60_000L;
            double lapSec = (lapMs % 60_000L) / 1000.0;
            String split = String.format(java.util.Locale.ROOT, "%02d:%04.1f", lapMinutes, lapSec);
            String lapSub =
                    MessageConfig.codeText("ux-p3.acerace-lap-split", nextLap, totalLaps, split);
            if (nextLap == totalLaps) {
                player.sendTitle(
                        ink.ziip.championshipscore.platform.bukkit.text.LegacyText
                                .translateColorCodes(
                                        MessageConfig.codeText("ux-p3.acerace-final-lap")),
                        ink.ziip.championshipscore.platform.bukkit.text.LegacyText
                                .translateColorCodes(lapSub),
                        0,
                        35,
                        10);
            } else {
                CoreMessages.sendActionBar(player, lapSub);
            }
            return;
        }
        finishPlayer(player);
    }

    /**
     * Starts a new lap without carrying any ordered gate or respawn marker state across the line.
     */
    private void resetLapProgress(@NotNull Player player, @NotNull Location movementBaseline) {
        UUID uuid = player.getUniqueId();
        raceProgress.reachPoint(uuid, 0);
        launchPads.cancelPlayer(uuid);
        player.removePotionEffect(PotionEffectType.SPEED);
        equipment.handleEnvironmentalEffects(player);
        equipment.applyProgressPointEquipment(player, AceRaceEquipment.NONE);
        tracks.get(uuid)
                .reset(
                        getGameConfig().getStartSpawnPoint(),
                        getGameConfig().getStartFallY(),
                        movementBaseline);
    }

    private boolean crossedFinishForward(
            @NotNull AceRaceLine finishLine,
            @NotNull Location previous,
            @NotNull Location current,
            @NotNull AceRaceLine startLine) {
        if (!finishLine.crossedAtOrAbove(previous, current)) return false;
        World world = current.getWorld();
        if (world == null) return false;
        Location startCenter = startLine.center(world);
        if (finishLine.sameGeometry(startLine)) {
            Location startSpawn = getGameConfig().getStartSpawnPoint();
            return startSpawn != null
                    && finishLine.crossedTowardReferenceSide(previous, current, startSpawn);
        }
        if (finishLine.side(startCenter) != 0)
            return finishLine.crossedTowardReferenceSide(previous, current, startCenter);
        Location finishCenter = finishLine.center(world);
        Vector towardStart = startCenter.toVector().subtract(finishCenter.toVector());
        towardStart.setY(0D);
        Vector movement = current.toVector().subtract(previous.toVector());
        movement.setY(0D);
        return towardStart.lengthSquared() > 0.0001D && movement.dot(towardStart) > 0D;
    }

    /** Each progress segment owns the threshold at which fall recovery becomes active. */
    private boolean hasReachedActiveFallHeight(@NotNull Player player) {
        var track = tracks.get(player.getUniqueId());
        return track != null && triggers().atOrBelow(player.getLocation(), track.fallY);
    }

    public void applyIntermediateRiptideBoost(@NotNull PlayerRiptideEvent event) {
        Player player = event.getPlayer();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
                || raceProgress.isFinished(player.getUniqueId())) return;
        if (event.getItem().getEnchantmentLevel(Enchants.get(EnchantmentKeys.RIPTIDE)) != 1) return;

        // Paper fires this event immediately before adding the vanilla riptide vector. Keep only a
        // small course-specific lift above vanilla Riptide I so the boost does not overshoot rings.
        Vector extraVelocity = event.getVelocity().multiply(RIPTIDE_EXTRA_MULTIPLIER);
        plugin.getMovementAuthority()
                .applyRiptideVelocity(player, player.getVelocity().add(extraVelocity), 20);
    }

    private void finishPlayer(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        if (raceProgress.isFinished(uuid)) return;
        launchPads.cancelPlayer(uuid);
        int place = raceProgress.finish(uuid);
        int points =
                Math.max(
                                getGameConfig().getMinimumFinishPoints(),
                                getGameConfig().getFirstPlacePoints()
                                        - (place - 1) * getGameConfig().getPlacementDecrement())
                        + getGameConfig().getPlacementBonus(place);
        addPlayerPoints(uuid, points);
        audience()
                .message(
                        AceRaceMessages.ACE_RACE_FINISHED
                                .replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                                .replace("%place%", String.valueOf(place)));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.4F);
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
        equipment.applyProgressPointEquipment(player, AceRaceEquipment.NONE);
        presentation.restoreRacerVisibility(player);
        recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
        checkCompletion();
    }

    @Override
    protected void checkCompletion() {
        if (RaceCompletion.ready(this, raceProgress::isFinished)) endGame();
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        launchPads.cancelPlayer(id);
        tracks.remove(id);
        raceProgress.leave(id);
        presentation.leave(id, player);
    }

    public void returnToLatestRespawnPoint(@NotNull Player player) {
        if (!isGameplayParticipant(player)) return;
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || raceProgress.isFinished(player.getUniqueId())) return;
        launchPads.cancelPlayer(player.getUniqueId());
        var track = tracks.get(player.getUniqueId());
        if (track == null || track.respawn == null) return;
        recoveryMechanic().teleport(player, track.respawn);
        player.setFallDistance(0F);
        track.move(track.respawn);
        if (track.respawn.getWorld() != null) {
            track.respawn
                    .getWorld()
                    .spawnParticle(
                            Particle.CLOUD,
                            track.respawn.clone().add(0, 0.5, 0),
                            12,
                            0.3,
                            0.3,
                            0.3,
                            0.03);
            player.playSound(track.respawn, Sound.BLOCK_NOTE_BLOCK_BASS, 0.75F, 0.75F);
        }
        CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_RETURNED_TO_RESPAWN_POINT);
    }

    /**
     * Displays a shared placement interval when multiple unfinished racers have reached the same
     * lap and ordered progress point. Finished racers always retain their exact finish position.
     */
    public @NotNull String getPlayerPositionDisplay(@NotNull UUID uuid) {
        PlacementRange range = getPlayerPlacementRange(uuid);
        return range.first() == range.last()
                ? String.valueOf(range.first())
                : range.first() + "-" + range.last();
    }

    private @NotNull PlacementRange getPlayerPlacementRange(@NotNull UUID uuid) {
        return raceProgress.placement(uuid, gamePlayers, course.progressPoints().size());
    }

    public List<UUID> getFinishedPlayers() {
        return raceProgress.finishedPlayers();
    }

    public int getCurrentLap(@NotNull UUID uuid) {
        if (!gamePlayers.contains(uuid)) return 0;
        if (raceProgress.isFinished(uuid)) return getGameConfig().getLaps();
        return Math.min(getGameConfig().getLaps(), raceProgress.completedLaps(uuid) + 1);
    }

    /** Returns a completed lap duration in the same mm:ss format used by the live clocks. */
    public @NotNull String getLapDurationDisplay(@NotNull UUID uuid, int lap) {
        return lapDisplay(uuid, lap, ScoreMessages.PLACEHOLDER_NONE);
    }

    private String lapDisplay(UUID uuid, int lap, String missing) {
        var duration = raceProgress.lapMillis(uuid, lap);
        return duration.isPresent()
                ? DurationText.minutesSeconds(duration.getAsLong() / 1_000L)
                : missing;
    }

    /** Returns the three fixed sidebar slots, preserving a dash until each lap is completed. */
    public @NotNull String getLapDurationsDisplay(@NotNull UUID uuid) {
        List<String> slots = new ArrayList<>(3);
        for (int lap = 1; lap <= 3; lap++) slots.add(lapDisplay(uuid, lap, "-"));
        return String.join(" / ", slots);
    }

    public int getReachedProgressPoint(@NotNull UUID uuid) {
        return gamePlayers.contains(uuid) ? raceProgress.nextPoint(uuid) : 0;
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        roundClock().cancel();
        launchPads.stop();
        presentation.close();
        recovery().clearInventories();

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            AceRaceMessages.ACE_RACE_GAME_END_TITLE,
                            AceRaceMessages.ACE_RACE_GAME_END_SUBTITLE);
                    audience().message(getTeamPointsRank());
                });
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) return;
        launchPads.cancelPlayer(player.getUniqueId());
        event.setKeepInventory(true);
        event.getDrops().clear();
        scheduleParticipantRespawn(
                player,
                () -> {
                    if (getGameStageEnum() == GameStageEnum.PROGRESS
                            && isGameplayParticipant(player)) {
                        player.setGameMode(GameMode.ADVENTURE);
                        returnToLatestRespawnPoint(player);
                        equipment.restoreRacerEquipment(player);
                        equipment.applyBaseSpeed(player, true);
                    }
                });
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        launchPads.cancelPlayer(player.getUniqueId());
        if (!notAreaPlayer(player)) {
            presentation.releaseRacerVisibility(player);
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;
        if (!raceProgress.isFinished(player.getUniqueId())) {
            presentation.rejoin(player);
        }
        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            player.teleport(getPreparationTeleportLocation(getGameConfig().getStartSpawnPoint()));
            player.setGameMode(GameMode.ADVENTURE);
        } else if (getGameStageEnum() == GameStageEnum.COUNTDOWN
                || getGameStageEnum() == GameStageEnum.PROGRESS) {
            if (raceProgress.isFinished(player.getUniqueId())) {
                recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
            } else {
                player.setGameMode(GameMode.ADVENTURE);
                returnToLatestRespawnPoint(player);
                equipment.restoreRacerEquipment(player);
                equipment.applyBaseSpeed(player, true);
            }
        } else {
            presentation.releaseRacerVisibility(player);
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    AceRacePresentation presentation() {
        return presentation;
    }

    public void handleRiptideStart(@NotNull Player player) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || !isGameplayParticipant(player)) return;
        launchPads.releaseFlight(player.getUniqueId());
        presentation.handleRiptideStart(player);
    }

    @Override
    public void dispose() {
        editor().detach(this);
        launchPads.close();
        presentation.close();
        super.dispose();
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    /** Keeps racers and spectators inside this course's region in the shared Ace Race world. */
    @Override
    public boolean notInArea(Location location) {
        return location == null
                || getGameConfig().getAreaPos1() == null
                || getGameConfig().getAreaPos2() == null
                || super.notInArea(location);
    }

    @Override
    public AceRaceConfig getGameConfig() {
        return (AceRaceConfig) gameConfig;
    }

    @Override
    public AceRaceHandler getGameHandler() {
        return (AceRaceHandler) gameHandler;
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_INSTANCE
                .replace("%area%", area)
                .replace("%token%", token);
    }
}
