package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.core.config.message.AceRaceMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.core.game.instance.multiteam.RaceCompletion;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.config.AceRaceCourseLoader;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceLaunchPads;
import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse;
import ink.ziip.championshipscore.games.acerace.model.AceRaceLine;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgress;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgress.PlacementRange;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgressPoint;
import ink.ziip.championshipscore.games.acerace.presentation.AceRaceSidebar;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.shared.presentation.DurationText;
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
public class AceRaceSession extends MultiTeamMatchSession<AceRaceConfig> {
    private final RaceTrackEffects equipment = new RaceTrackEffects(this, plugin);

    private static final double RIPTIDE_EXTRA_MULTIPLIER = 0.01D;
    AceRaceCourse course = AceRaceCourse.EMPTY;

    final AceRaceLaunchPads launchPads;
    final AceRaceProgress raceProgress = new AceRaceProgress();
    private Map<UUID, RaceStartAllocator.Seat> startSeats = Map.of();
    final Map<UUID, AceRaceTrackState> tracks = new HashMap<>();
    private final AceRacePresentation presentation;
    private final AceRaceEvents bindings = new AceRaceEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public AceRaceSession(SessionContext<AceRaceConfig> request) {
        super(request);
        presentation = new AceRacePresentation(plugin, this, raceProgress);
        this.launchPads =
                new AceRaceLaunchPads(
                        plugin,
                        roundTasks(),
                        player ->
                                current()
                                        && stage() == GameStageEnum.PROGRESS
                                        && player.getWorld() == Bukkit.getWorld(slot.getWorldName())
                                        && isGameplayParticipant(player)
                                        && !raceProgress.isFinished(player.getUniqueId()),
                        this::clearTrackContact);
    }

    private AceRaceCourse readCourse(int defaultFallY) {
        return AceRaceCourseLoader.load(
                config,
                config.runtimeWorldName(),
                defaultFallY,
                (action, detail) -> slot.log(java.util.logging.Level.WARNING, action, detail));
    }

    public List<AceRaceProgressPoint> getProgressPoints() {
        return course.progressPoints();
    }

    private AceRaceLine getStartLine() {
        return config.hasStartLine()
                ? new AceRaceLine(config.getStartLinePos1(), config.getStartLinePos2())
                : null;
    }

    private AceRaceLine getFinishLine() {
        return config.hasFinishLine()
                ? new AceRaceLine(config.getFinishLinePos1(), config.getFinishLinePos2())
                : null;
    }

    @Override
    public Collection<Location> preloadLocations() {
        // The editor refreshes the primary preview only. Freeze the current course for this run.
        var world = plugin.getServer().getWorld(slot.getWorldName());
        course = readCourse(world.getMinHeight());
        List<Location> locations = new ArrayList<>();
        if (config.getStartSpawnPoint() != null) locations.add(config.getStartSpawnPoint());
        if (config.getSpectatorSpawnPoint() != null) locations.add(config.getSpectatorSpawnPoint());
        for (AceRaceCourse.RespawnMarker marker : course.respawns())
            locations.add(marker.point().destination(world));
        return locations;
    }

    @Override
    public void resetArena() {
        presentation.close();
        launchPads.stop();
        raceProgress.reset();
        tracks.clear();
        startSeats = Map.of();
    }

    void clearTrackContact(UUID id) {
        var state = tracks.get(id);
        if (state != null) state.clearContact();
    }

    @Override
    public void prepareArena() {
        bindings.preparation(phaseEvents(GameStageEnum.PREPARATION));

        if (course.progressPoints().isEmpty()
                || course.respawns().isEmpty()
                || config.getStartSpawnPoint() == null
                || !config.hasStartLine()
                || !config.hasFinishLine()) {
            slot.log(
                    java.util.logging.Level.WARNING,
                    MessageConfig.logText("logs.games.AceRace.session.start-tag"),
                    MessageConfig.logText("logs.games.AceRace.session.incomplete-course"));
            abortAndReset();
            return;
        }

        presentation.hideAllRacersForPreparation();
    }

    @Override
    public void prepareBout(int index) {
        Location start = config.getStartSpawnPoint();
        startSeats =
                RaceStartAllocator.allocate(
                        start,
                        getStartLine(),
                        participants(),
                        slot.captureGameGeneration(),
                        at ->
                                config.getAreaPos1() == null
                                        || config.getAreaPos2() == null
                                        || inside(at));
        placeRacers(false);
        recovery.setMode(GameMode.ADVENTURE);
        recovery.resetParticipants();
        audience.preparation(AceRaceMessages.ACE_RACE_START_PREPARATION);
        startGameProgress();
    }

    private void placeRacers(boolean launch) {
        startSeats.forEach(
                (id, seat) -> {
                    var p = Bukkit.getPlayer(id);
                    if (p != null && isGameplayParticipant(p))
                        place(p, launch ? seat.launch() : seat.staging());
                });
    }

    private void place(Player racer, Location at) {
        if (!racer.teleport(at.clone()))
            throw new IllegalStateException("Race start teleport cancelled");
        racer.setFallDistance(0);
        plugin.getMovementAuthority().setVelocity(racer, new Vector(), 5);
    }

    private void startGameProgress() {
        raceProgress.reset();
        for (UUID uuid : participants()) {
            tracks.put(
                    uuid,
                    new AceRaceTrackState(startSeats.get(uuid).launch(), config.getStartFallY()));
        }
        startFinalCountdown(
                5,
                GameTypeEnum.AceRace.toString(),
                AceRaceMessages.ACE_RACE_GAME_START_TITLE,
                AceRaceMessages.ACE_RACE_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        placeRacers(true);
        long released = ServerTickClock.SERVER.nanos();
        for (UUID id : startSeats.keySet()) raceProgress.startLap(id, released);
        bindings.progress(phaseEvents(GameStageEnum.PROGRESS));
        presentation.startProgress(roundTasks());
        launchPads.start();
        equipment.giveTeamArmor();
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && isGameplayParticipant(player))
                equipment.handleEnvironmentalEffects(player);
        }
        // The preparation countdown owns the shared timer bar. Ace Race needs a personal lap
        // stopwatch in the same bar, so replace it with one bar per viewer before the live timer
        // starts.
        timerBar.clear();
        startRaceClock(config.getTimer());
    }

    private void startRaceClock(int duration) {
        roundClock()
                .start(
                        duration,
                        seconds -> {
                            equipment.refreshEnvironmentalEffects();
                            presentation.updateAceRaceTimerBossBars(seconds);
                        },
                        this::finishBout);
    }

    long currentLapElapsedSeconds(@NotNull UUID uuid, long nowNanos) {
        return raceProgress.currentLapSeconds(uuid, nowNanos);
    }

    public void handlePlayerMove(@NotNull PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!isGameplayParticipant(player)) return;
        if (stage() != GameStageEnum.PROGRESS || raceProgress.isFinished(player.getUniqueId()))
            return;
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
        if (hasReachedActiveFallHeight(player) || slot.notInArea(current)) {
            returnToLatestRespawnPoint(player);
            return;
        }
        equipment.handleTrackBlockFeature(player);

        int before = raceProgress.nextPoint(uuid);
        int markers = track.captured.size();
        handleProgressPoint(player, previous, current);
        handleRespawnPoints(player, previous, current);
        int reached = raceProgress.nextPoint(uuid);
        // A single movement may cross several gates and a respawn marker together.
        if (reached > before || track.captured.size() > markers) {
            boolean gate = reached > before;
            CoreMessages.pushToast(
                    player,
                    "race",
                    CoreMessages.pill(
                            "games.AceRace.checkpoint-progress",
                            Map.of(
                                    "cp",
                                    gate ? reached : track.captured.size(),
                                    "total",
                                    gate
                                            ? course.progressPoints().size()
                                            : course.respawns().size())));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .22f, 1.24f);
        }
        handleStartAndFinishLines(player, previous, current);
    }

    /**
     * A normal jump during the arm window wins over the delayed pad impulse; it is never cancelled
     * itself.
     */
    public void handlePlayerJump(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        if (stage() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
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
            track.respawn =
                    marker.point().destination(plugin.getServer().getWorld(slot.getWorldName()));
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
                raceProgress.startLap(uuid, ServerTickClock.SERVER.nanos());
            return;
        }
        if (raceProgress.nextPoint(uuid) < course.progressPoints().size()
                || !crossedFinishForward(finishLine, previous, current, startLine)) return;

        var result = raceProgress.completeLap(uuid, ServerTickClock.SERVER.nanos());
        int lap = result.number();
        if (slot.getRunMode() == GameRunMode.DAILY) {
            var stats = plugin.getDailyManager().statsManager();
            stats.recordPlayerTime(
                    slot, uuid, DailyRecordType.ACERACE_FASTEST_LAP, result.lapMillis());
            if (lap == 3 && config.getLaps() == 3)
                stats.recordPlayerTime(
                        slot,
                        uuid,
                        DailyRecordType.ACERACE_FASTEST_THREE_LAPS,
                        result.raceMillis());
        }
        if (lap < config.getLaps()) {
            resetLapProgress(player, current);
            presentation.updateAceRaceTimerBossBars(slot.getTimer());
            String message =
                    AceRaceMessages.ACE_RACE_LAP_COMPLETED
                            .replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                            .replace("%lap%", String.valueOf(lap))
                            .replace("%total%", String.valueOf(config.getLaps()));
            audience.message(message);
        } else finishPlayer(player);
        long tenths = (Math.max(0L, result.lapMillis()) + 50) / 100;
        String split =
                String.format(
                        java.util.Locale.ROOT,
                        "%02d:%02d.%d",
                        tenths / 600,
                        (tenths / 10) % 60,
                        tenths % 10);
        CoreMessages.pushToast(
                player,
                "race",
                CoreMessages.pill("games.AceRace.lap-time", Map.of("lap", lap, "time", split)));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .22f, 1.36f);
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
                .reset(config.getStartSpawnPoint(), config.getStartFallY(), movementBaseline);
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
            Location startSpawn = config.getStartSpawnPoint();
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
        return track != null && triggers.atOrBelow(player.getLocation(), track.fallY);
    }

    public void applyIntermediateRiptideBoost(@NotNull PlayerRiptideEvent event) {
        Player player = event.getPlayer();
        if (stage() != GameStageEnum.PROGRESS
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
        var settings = config.games().aceRace();
        if (place == 1 && remainingSeconds() > settings.rules().postFirstFinishSeconds())
            startRaceClock(settings.rules().postFirstFinishSeconds());
        var scoring = settings.scoring();
        int tier = place <= 3 ? place - 1 : place <= 9 ? 3 : place <= 14 ? 4 : place <= 19 ? 5 : -1;
        int bonus = tier >= 0 && tier < scoring.bonuses().size() ? scoring.bonuses().get(tier) : 0;
        int points =
                Math.max(
                                scoring.minimumFinish(),
                                scoring.firstPlace() - (place - 1) * scoring.placementDecrement())
                        + bonus;
        addPlayerPoints(uuid, points);
        audience.message(
                AceRaceMessages.ACE_RACE_FINISHED
                        .replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                        .replace("%place%", String.valueOf(place)));
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
        equipment.applyProgressPointEquipment(player, AceRaceEquipment.NONE);
        presentation.restoreRacerVisibility(player);
        respawns.eliminate(player, spectatorSpawn());
        checkCompletion();
    }

    @Override
    protected void checkCompletion() {
        if (RaceCompletion.ready(slot, raceProgress::isFinished)) finishBout();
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
        if (stage() != GameStageEnum.PROGRESS || raceProgress.isFinished(player.getUniqueId()))
            return;
        launchPads.cancelPlayer(player.getUniqueId());
        var track = tracks.get(player.getUniqueId());
        if (track == null || track.respawn == null) return;
        respawns.teleport(player, track.respawn);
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
        return raceProgress.placement(uuid, participants(), course.progressPoints().size());
    }

    public List<UUID> getFinishedPlayers() {
        return raceProgress.finishedPlayers();
    }

    public int getCurrentLap(@NotNull UUID uuid) {
        if (!contains(uuid)) return 0;
        if (raceProgress.isFinished(uuid)) return config.getLaps();
        return Math.min(config.getLaps(), raceProgress.completedLaps(uuid) + 1);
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
        return contains(uuid) ? raceProgress.nextPoint(uuid) : 0;
    }

    @Override
    protected void beforeSettlement() {
        roundClock().cancel();
        launchPads.stop();
        presentation.close();
        recovery.clearInventories();
    }

    @Override
    protected void publishResult() {
        audience.end(
                AceRaceMessages.ACE_RACE_GAME_END_TITLE,
                AceRaceMessages.ACE_RACE_GAME_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;
        launchPads.cancelPlayer(player.getUniqueId());
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        launchPads.cancelPlayer(player.getUniqueId());
        if (!slot.notAreaPlayer(player)) {
            presentation.releaseRacerVisibility(player);
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;
        if (!raceProgress.isFinished(player.getUniqueId())) {
            presentation.rejoin(player);
        }
        if (stage() == GameStageEnum.PREPARATION) {
            player.teleport(slot.getPreparationTeleportLocation(config.getStartSpawnPoint()));
            player.setGameMode(GameMode.ADVENTURE);
        } else if (stage() == GameStageEnum.COUNTDOWN || stage() == GameStageEnum.PROGRESS) {
            if (raceProgress.isFinished(player.getUniqueId())) {
                respawns.eliminate(player, spectatorSpawn());
            } else {
                player.setGameMode(GameMode.ADVENTURE);
                if (stage() == GameStageEnum.COUNTDOWN)
                    place(player, startSeats.get(player.getUniqueId()).staging());
                else returnToLatestRespawnPoint(player);
                equipment.restoreRacerEquipment(player);
                equipment.applyBaseSpeed(player, true);
            }
        } else {
            presentation.releaseRacerVisibility(player);
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    AceRacePresentation presentation() {
        return presentation;
    }

    public void handleRiptideStart(@NotNull Player player) {
        if (stage() != GameStageEnum.PROGRESS || !isGameplayParticipant(player)) return;
        launchPads.releaseFlight(player.getUniqueId());
        presentation.handleRiptideStart(player);
    }

    @Override
    protected void onClose() {
        launchPads.close();
        presentation.close();
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_INSTANCE
                .replace("%area%", area)
                .replace("%token%", token);
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        AceRaceSidebar.contribute(this, sidebar);
    }
}
