package ink.ziip.championshipscore.api.game.acerace.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyRecordType;
import ink.ziip.championshipscore.api.game.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.api.game.acerace.config.AceRaceCourseLoader;
import ink.ziip.championshipscore.api.game.acerace.editor.AceRaceEditorPreview;
import ink.ziip.championshipscore.api.game.acerace.geometry.AceRaceSpeedStations;
import ink.ziip.championshipscore.api.game.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.api.game.acerace.mechanics.AceRaceLaunchPads;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceCourse;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceLine;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceProgress;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceProgress.PlacementRange;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceProgressPoint;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.AceRaceMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.DurationText;
import ink.ziip.championshipscore.util.Enchants;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A lap race with ordered progress gates and course-bound proximity respawn points. */
public class AceRaceArea extends BaseMultiTeamGameInstance {
    private static final int JUMP_BOOST_DURATION_TICKS = 14;
    private static final int SPEED_BOOST_DURATION_TICKS = 80;
    private static final int RED_SPEED_DURATION_TICKS = 6;
    private static final int ENVIRONMENTAL_EFFECT_DURATION_TICKS = 40;
    private static final int BASE_SPEED_AMPLIFIER = 0;
    private static final int YELLOW_SPEED_AMPLIFIER = 2;

    /** Potion amplifier 9 is Speed X (the Bukkit amplifier is one below the displayed level). */
    private static final int RED_SPEED_AMPLIFIER = 9;

    private static final int DEPTH_STRIDER_LEVEL = 3;
    private static final int DOLPHINS_GRACE_DEPTH_STRIDER_LEVEL = 1;
    private static final double RIPTIDE_EXTRA_MULTIPLIER = 0.01D;
    private AceRaceCourse course = AceRaceCourse.EMPTY;

    private final AceRaceEditorPreview mapEditPreview;
    private final AceRaceLaunchPads launchPads;
    private final AceRaceProgress raceProgress = new AceRaceProgress();
    private final Map<UUID, Long> lapStartedNanos = new HashMap<>();

    /** Completed lap durations in milliseconds, retained for the entire match for the sidebar. */
    private final Map<UUID, List<Long>> lapDurationsMillis = new HashMap<>();

    private final Map<UUID, Long> raceStartedNanos = new HashMap<>();
    private final Map<UUID, Location> latestRespawnLocations = new HashMap<>();
    private final Map<UUID, Set<Integer>> capturedRespawnPoints = new HashMap<>();
    private final Map<UUID, Integer> activeFallHeights = new HashMap<>();
    private final Map<UUID, Location> lastMoveLocations = new HashMap<>();

    /** A player must leave the start line before a finish-line crossing can count for the race. */
    private final Set<UUID> startLineArmed = new HashSet<>();

    private final Map<UUID, TrackFeatureContact> featureContacts = new HashMap<>();
    private final AceRacePresentation presentation;
    private final int copyIndex;
    @Getter private int timer;
    private BukkitTask progressTask;

    public AceRaceArea(ChampionshipsCore plugin, AceRaceConfig config) {
        this(plugin, config, 0, true);
    }

    public AceRaceArea(
            ChampionshipsCore plugin,
            AceRaceConfig config,
            int copyIndex,
            boolean initializeConfig) {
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
                        featureContacts::remove);
        this.mapEditPreview = new AceRaceEditorPreview(plugin, this, this::previewCourse);
        getGameHandler().setAceRaceArea(this);
        getGameHandler().register();
        loadCoursePoints();
        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public int getCopyIndex() {
        return copyIndex;
    }

    public void loadCoursePoints() {
        course =
                AceRaceCourseLoader.load(
                        getGameConfig(),
                        getWorldName(),
                        plugin.getServer(),
                        (action, detail) ->
                                logGame(java.util.logging.Level.WARNING, action, detail));
        mapEditPreview.refresh();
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

    public boolean toggleMapEditPreview(@NotNull Player viewer) {
        return mapEditPreview.toggle(viewer);
    }

    public boolean isMapEditPreviewEnabled(PrepareSession session) {
        return mapEditPreview.enabled(session);
    }

    public void disableMapEditPreview(PrepareSession session) {
        mapEditPreview.stopSession(session);
    }

    public int mapEditPreviewRespawnIndex(@NotNull Entity entity) {
        return mapEditPreview.markerIndex(entity);
    }

    public int mapEditPreviewRespawnIndex(Player viewer, Entity entity) {
        return mapEditPreview.markerIndex(viewer, entity);
    }

    private AceRaceEditorPreview.Course previewCourse() {
        var markers = new ArrayList<AceRaceEditorPreview.Marker>();
        for (AceRaceCourse.RespawnMarker marker : course.respawns()) {
            markers.add(
                    new AceRaceEditorPreview.Marker(
                            marker.point().destination(), marker.configIndex(), marker.binding()));
        }
        return new AceRaceEditorPreview.Course(
                Bukkit.getWorld(getWorldName()),
                getGameConfig().getAreaName(),
                markers,
                course.progressPoints());
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> locations = new ArrayList<>();
        if (getGameConfig().getStartSpawnPoint() != null)
            locations.add(getGameConfig().getStartSpawnPoint());
        if (getGameConfig().getSpectatorSpawnPoint() != null)
            locations.add(getGameConfig().getSpectatorSpawnPoint());
        for (AceRaceCourse.RespawnMarker marker : course.respawns())
            locations.add(marker.point().destination());
        return locations;
    }

    @Override
    public void resetArea() {
        mapEditPreview.stop();
        presentation.close();
        launchPads.stop();
        raceProgress.reset();
        lapStartedNanos.clear();
        lapDurationsMillis.clear();
        raceStartedNanos.clear();
        latestRespawnLocations.clear();
        capturedRespawnPoints.clear();
        activeFallHeights.clear();
        lastMoveLocations.clear();
        startLineArmed.clear();
        featureContacts.clear();
        progressTask = null;
    }

    @Override
    protected void prepareArena() {
        mapEditPreview.stop();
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
        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);
        resetPlayerHealthFoodEffectLevelInventory();
        announceGamePreparation(
                AceRaceMessages.ACE_RACE_START_PREPARATION,
                AceRaceMessages.ACE_RACE_START_PREPARATION_TITLE,
                AceRaceMessages.ACE_RACE_START_PREPARATION_SUBTITLE);
        startGameProgress();
    }

    private void startGameProgress() {
        Location start = getGameConfig().getStartSpawnPoint();
        raceProgress.reset();
        for (UUID uuid : gamePlayers) {
            lapStartedNanos.remove(uuid);
            lapDurationsMillis.put(uuid, new ArrayList<>());
            raceStartedNanos.remove(uuid);
            latestRespawnLocations.put(uuid, start.clone());
            capturedRespawnPoints.put(uuid, new HashSet<>());
            activeFallHeights.put(uuid, getGameConfig().getStartFallY());
            lastMoveLocations.put(uuid, start.clone());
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
        giveTeamArmor();
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) handleEnvironmentalEffects(player);
        }
        // The preparation countdown owns the shared timer bar. Ace Race needs a personal lap
        // stopwatch in the same bar, so replace it with one bar per viewer before the live timer
        // starts.
        clearGameTimerBossBar();
        progressTask =
                startRemainingTimer(
                        getGameConfig().getTimer(),
                        seconds -> {
                            refreshEnvironmentalEffects();
                            timer = seconds;
                            presentation.updateAceRaceTimerBossBars(seconds);
                        },
                        this::endGame);
    }

    long currentLapElapsedSeconds(@NotNull UUID uuid, long nowNanos) {
        List<Long> completed = lapDurationsMillis.get(uuid);
        if (raceProgress.isFinished(uuid) && completed != null && !completed.isEmpty())
            return completed.getLast() / 1_000L;
        Long started = lapStartedNanos.get(uuid);
        return started == null ? 0L : Math.max(0L, (nowNanos - started) / 1_000_000_000L);
    }

    public void handlePlayerMove(@NotNull PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!isGameplayParticipant(player)) return;
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || raceProgress.isFinished(player.getUniqueId())) return;
        UUID uuid = player.getUniqueId();
        Location current = event.getTo();
        if (current == null) return;
        Location previous = lastMoveLocations.put(uuid, current.clone());
        if (previous == null) previous = current;
        handleEnvironmentalEffects(player);
        // Apply stations before fall recovery as well: a fast jump into a water ring may cross the
        // station before the next movement event that would otherwise refresh its short effect.
        handleRedSpeedStation(player, previous, current);
        if (hasReachedActiveFallHeight(player) || notInArea(current)) {
            returnToLatestRespawnPoint(player);
            return;
        }
        handleTrackBlockFeature(player);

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
        featureContacts.remove(uuid);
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
        activeFallHeights.put(player.getUniqueId(), progressPoint.fallY());
        raceProgress.reachPoint(player.getUniqueId(), progressIndex + 1);
        applyProgressPointEquipment(player, progressPoint.equipment());
        announceProgressPointEquipment(player, progressPoint.equipment());
        player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.7F, 1F);
    }

    private void handleRespawnPoints(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        UUID uuid = player.getUniqueId();
        Set<Integer> captured =
                capturedRespawnPoints.computeIfAbsent(uuid, ignored -> new HashSet<>());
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
            latestRespawnLocations.put(uuid, marker.point().destination());
        }
    }

    private void handleStartAndFinishLines(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        AceRaceLine startLine = getStartLine();
        AceRaceLine finishLine = getFinishLine();
        if (startLine == null || finishLine == null) return;
        UUID uuid = player.getUniqueId();
        if (!startLineArmed.contains(uuid)) {
            if (startLine.crossedAtOrAbove(previous, current)) {
                startLineArmed.add(uuid);
                long startedAt = System.nanoTime();
                lapStartedNanos.put(uuid, startedAt);
                raceStartedNanos.putIfAbsent(uuid, startedAt);
            }
            return;
        }
        if (raceProgress.nextPoint(uuid) < course.progressPoints().size()
                || !crossedFinishForward(finishLine, previous, current, startLine)) return;

        int lap = raceProgress.completeLap(uuid);
        long completedAt = System.nanoTime();
        // The next lap starts only when the racer crosses the start line again. Do not carry the
        // just-completed timestamp through the reset, otherwise time spent turning around at the
        // line
        // would be incorrectly added to the next lap.
        Long lapStarted = lapStartedNanos.remove(uuid);
        if (lapStarted != null) {
            long durationMillis = Math.max(0L, (completedAt - lapStarted) / 1_000_000L);
            lapDurationsMillis
                    .computeIfAbsent(uuid, ignored -> new ArrayList<>())
                    .add(durationMillis);
            if (getRunMode() == ink.ziip.championshipscore.api.game.model.GameRunMode.DAILY) {
                plugin.getDailyManager()
                        .statsManager()
                        .recordPlayerTime(
                                this, uuid, DailyRecordType.ACERACE_FASTEST_LAP, durationMillis);
            }
        }
        Long raceStarted = raceStartedNanos.get(uuid);
        if (lap == 3
                && getGameConfig().getLaps() == 3
                && raceStarted != null
                && getRunMode() == ink.ziip.championshipscore.api.game.model.GameRunMode.DAILY) {
            long durationMillis = Math.max(0L, (completedAt - raceStarted) / 1_000_000L);
            plugin.getDailyManager()
                    .statsManager()
                    .recordPlayerTime(
                            this, uuid, DailyRecordType.ACERACE_FASTEST_THREE_LAPS, durationMillis);
        }
        if (lap < getGameConfig().getLaps()) {
            resetLapProgress(player, current);
            presentation.updateAceRaceTimerBossBars(timer);
            String message =
                    AceRaceMessages.ACE_RACE_LAP_COMPLETED
                            .replace("%player%", CoreMessages.formatPlayerName(player))
                            .replace("%lap%", String.valueOf(lap))
                            .replace("%total%", String.valueOf(getGameConfig().getLaps()));
            sendMessageToAllGamePlayers(message);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1F);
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
        handleEnvironmentalEffects(player);
        activeFallHeights.put(uuid, getGameConfig().getStartFallY());
        applyProgressPointEquipment(player, AceRaceEquipment.NONE);
        Location start = getGameConfig().getStartSpawnPoint();
        if (start != null) latestRespawnLocations.put(uuid, start.clone());
        capturedRespawnPoints.computeIfAbsent(uuid, ignored -> new HashSet<>()).clear();
        startLineArmed.remove(uuid);
        lastMoveLocations.put(uuid, movementBaseline.clone());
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

    private void handleTrackBlockFeature(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        Block block = findTrackFeatureBlock(player.getLocation());
        if (block == null) {
            featureContacts.remove(uuid);
            launchPads.cancelPending(uuid);
            return;
        }
        Material material = block.getType();
        TrackFeatureContact featureContact = TrackFeatureContact.from(block);
        if (featureContact.equals(featureContacts.put(player.getUniqueId(), featureContact)))
            return;
        if (!AceRaceLaunchPads.isLaunchPad(material)) launchPads.cancelPending(uuid);

        switch (material) {
            case YELLOW_GLAZED_TERRACOTTA -> {
                player.addPotionEffect(
                        new PotionEffect(
                                PotionEffectType.SPEED,
                                SPEED_BOOST_DURATION_TICKS,
                                YELLOW_SPEED_AMPLIFIER,
                                true,
                                false,
                                false));
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.6F, 1.5F);
                CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_SPEED_BOOST);
            }
            case LIME_GLAZED_TERRACOTTA -> {
                player.addPotionEffect(
                        new PotionEffect(
                                PotionEffectType.JUMP_BOOST,
                                JUMP_BOOST_DURATION_TICKS,
                                7,
                                true,
                                false,
                                false));
                player.playSound(player.getLocation(), Sound.BLOCK_SLIME_BLOCK_FALL, 0.8F, 1.2F);
                CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_JUMP_PAD);
            }
            case RED_WOOL, ORANGE_WOOL -> launchPads.arm(player, material);
            default -> {}
        }
    }

    private static boolean isTrackFeature(@NotNull Material material) {
        return material == Material.YELLOW_GLAZED_TERRACOTTA
                || material == Material.LIME_GLAZED_TERRACOTTA
                || material == Material.RED_WOOL
                || material == Material.ORANGE_WOOL;
    }

    private static @Nullable Block findTrackFeatureBlock(@NotNull Location location) {
        Block playerBlock = location.getBlock();
        Block directlyBelow = playerBlock.getRelative(0, -1, 0);
        if (isTrackFeature(directlyBelow.getType())) return directlyBelow;
        Block twoBlocksBelow = playerBlock.getRelative(0, -2, 0);
        if (twoBlocksBelow.getType() == Material.YELLOW_GLAZED_TERRACOTTA) return twoBlocksBelow;
        return null;
    }

    private void refreshEnvironmentalEffects() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !isManagedSpectator(player)) handleEnvironmentalEffects(player);
        }
    }

    private void handleEnvironmentalEffects(@NotNull Player player) {
        if (player.isInWater()) {
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.CONDUIT_POWER,
                            ENVIRONMENTAL_EFFECT_DURATION_TICKS,
                            0,
                            true,
                            false,
                            false));
            applyWaterEnvironmentSpeed(player);
            return;
        }
        applyBaseSpeed(player, false);
    }

    private void applyWaterEnvironmentSpeed(@NotNull Player player) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (current != null && current.getAmplifier() == YELLOW_SPEED_AMPLIFIER) {
            player.removePotionEffect(PotionEffectType.SPEED);
        }
        applyBaseSpeed(player, false);
    }

    private void handleRedSpeedStation(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        // A pad launch can enter a pool before isInWater reflects the new feet block.
        boolean inWater = player.isInWater() || isWaterAt(previous) || isWaterAt(current);
        if (AceRaceSpeedStations.crossed(previous, current, inWater)) {
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.SPEED,
                            RED_SPEED_DURATION_TICKS,
                            RED_SPEED_AMPLIFIER,
                            true,
                            false,
                            false));
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.DOLPHINS_GRACE,
                            RED_SPEED_DURATION_TICKS,
                            0,
                            true,
                            false,
                            false));
            // Red terracotta is an intentional speed source. Do not let the launch-flight budget
            // immediately rescale away the first accelerated movement after a pad sends the racer
            // here.
            launchPads.releaseFlight(player.getUniqueId());
        }
    }

    private static boolean isWaterAt(@NotNull Location location) {
        World world = location.getWorld();
        if (world == null) return false;
        Block block = location.getBlock();
        return block.getType() == Material.WATER
                || block.getRelative(0, -1, 0).getType() == Material.WATER;
    }

    private void applyBaseSpeed(@NotNull Player player, boolean replaceCurrent) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (!replaceCurrent && current != null) return;
        if (replaceCurrent) player.removePotionEffect(PotionEffectType.SPEED);
        player.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SPEED,
                        PotionEffect.INFINITE_DURATION,
                        BASE_SPEED_AMPLIFIER,
                        true,
                        false,
                        false));
    }

    /** Each progress segment owns the threshold at which fall recovery becomes active. */
    private boolean hasReachedActiveFallHeight(@NotNull Player player) {
        return player.getLocation().getY()
                <= activeFallHeights.getOrDefault(
                        player.getUniqueId(), getGameConfig().getStartFallY());
    }

    private void giveTeamArmor() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) giveTeamArmor(player);
        }
    }

    private void giveTeamArmor(@NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player.getUniqueId());
        if (team == null) return;
        player.getInventory().setHelmet(unbreakable(team.getHelmet()));
        player.getInventory().setLeggings(unbreakableSwiftSneakLeggings(team.getLeggings()));
        player.getInventory().setBoots(unbreakableDepthStriderBoots(team.getBoots()));
    }

    private static @NotNull ItemStack unbreakable(@NotNull ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static @NotNull ItemStack unbreakableSwiftSneakLeggings(@NotNull ItemStack leggings) {
        ItemMeta meta = leggings.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SWIFT_SNEAK), 3, true);
            leggings.setItemMeta(meta);
        }
        return leggings;
    }

    private static @NotNull ItemStack unbreakableDepthStriderBoots(@NotNull ItemStack boots) {
        ItemMeta meta = boots.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER), DEPTH_STRIDER_LEVEL, true);
            boots.setItemMeta(meta);
        }
        return boots;
    }

    private static void setDepthStriderLevel(@NotNull PlayerInventory inventory, int level) {
        ItemStack boots = inventory.getBoots();
        if (boots == null) return;
        ItemMeta meta = boots.getItemMeta();
        if (meta == null) return;
        meta.removeEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER));
        meta.addEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER), level, true);
        boots.setItemMeta(meta);
        inventory.setBoots(boots);
    }

    /** Returns whether at least one trident was removed from any player inventory slot. */
    private boolean removeAllTridents(@NotNull Player player) {
        boolean removed = false;
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && item.getType() == Material.TRIDENT) {
                inventory.setItem(slot, null);
                removed = true;
            }
        }
        return removed;
    }

    /** Removes race-issued elytras that a player may have moved out of the chestplate slot. */
    private static void removeAllElytrasOutsideChestplate(@NotNull PlayerInventory inventory) {
        ItemStack[] storage = inventory.getStorageContents();
        for (int slot = 0; slot < storage.length; slot++) {
            ItemStack item = storage[slot];
            if (item != null && item.getType() == Material.ELYTRA) {
                inventory.setItem(slot, null);
            }
        }
        ItemStack offHand = inventory.getItemInOffHand();
        if (offHand.getType() == Material.ELYTRA) {
            inventory.setItemInOffHand(null);
        }
    }

    private static @NotNull ItemStack createRiptideTrident() {
        ItemStack trident = new ItemStack(Material.TRIDENT);
        trident.addEnchantment(Enchants.get(EnchantmentKeys.RIPTIDE), 1);
        ItemMeta meta = trident.getItemMeta();
        meta.setUnbreakable(true);
        trident.setItemMeta(meta);
        return trident;
    }

    public void applyIntermediateRiptideBoost(@NotNull PlayerRiptideEvent event) {
        Player player = event.getPlayer();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || notAreaPlayer(player)
                || raceProgress.isFinished(player.getUniqueId())) return;
        if (event.getItem().getEnchantmentLevel(Enchants.get(EnchantmentKeys.RIPTIDE)) != 1) return;

        // Paper fires this event immediately before adding the vanilla riptide vector. Keep only a
        // small course-specific lift above vanilla Riptide I so the boost does not overshoot rings.
        Vector extraVelocity = event.getVelocity().multiply(RIPTIDE_EXTRA_MULTIPLIER);
        player.setVelocity(player.getVelocity().add(extraVelocity));
    }

    private static @NotNull ItemStack createCourseElytra() {
        ItemStack elytra = new ItemStack(Material.ELYTRA);
        ItemMeta meta = elytra.getItemMeta();
        meta.setUnbreakable(true);
        elytra.setItemMeta(meta);
        return elytra;
    }

    private void applyProgressPointEquipment(
            @NotNull Player player, @NotNull AceRaceEquipment equipment) {
        PlayerInventory inventory = player.getInventory();
        setDepthStriderLevel(
                inventory,
                equipment == AceRaceEquipment.DOLPHINS_GRACE
                        ? DOLPHINS_GRACE_DEPTH_STRIDER_LEVEL
                        : DEPTH_STRIDER_LEVEL);
        // Elytra can be manually unequipped into storage/off-hand. Clear those copies whenever
        // the stage changes so an old elytra cannot be carried into a different equipment stage.
        removeAllElytrasOutsideChestplate(inventory);
        ItemStack chestplate = inventory.getChestplate();
        if (equipment != AceRaceEquipment.ELYTRA
                && chestplate != null
                && chestplate.getType() == Material.ELYTRA) {
            inventory.setChestplate(null);
        }
        if (equipment != AceRaceEquipment.TRIDENT) removeAllTridents(player);
        if (equipment != AceRaceEquipment.DOLPHINS_GRACE) {
            player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
        }

        if (equipment == AceRaceEquipment.ELYTRA) {
            if (chestplate == null || chestplate.getType() != Material.ELYTRA) {
                inventory.setChestplate(createCourseElytra());
                player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_ELYTRA, 1F, 1F);
            }
        } else if (equipment == AceRaceEquipment.TRIDENT && !hasTrident(player)) {
            inventory.addItem(createRiptideTrident());
        } else if (equipment == AceRaceEquipment.DOLPHINS_GRACE) {
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.DOLPHINS_GRACE,
                            PotionEffect.INFINITE_DURATION,
                            0,
                            true,
                            false,
                            false));
            if (player.isInWater()) applyWaterEnvironmentSpeed(player);
        }
    }

    /** Rebuilds the deterministic race loadout for players who were offline when the race began. */
    private void restoreRacerEquipment(@NotNull Player player) {
        player.getInventory().clear();
        giveTeamArmor(player);
        int reached = raceProgress.nextPoint(player.getUniqueId()) - 1;
        applyProgressPointEquipment(
                player,
                reached >= 0 && reached < course.progressPoints().size()
                        ? course.progressPoints().get(reached).equipment()
                        : AceRaceEquipment.NONE);
    }

    private void announceProgressPointEquipment(
            @NotNull Player player, @NotNull AceRaceEquipment equipment) {
        if (equipment == AceRaceEquipment.ELYTRA) {
            player.sendMessage(AceRaceMessages.ACE_RACE_RECEIVED_ELYTRA);
        } else if (equipment == AceRaceEquipment.TRIDENT) {
            player.sendMessage(AceRaceMessages.ACE_RACE_RECEIVED_TRIDENT);
        } else if (equipment == AceRaceEquipment.DOLPHINS_GRACE) {
            player.sendMessage(AceRaceMessages.ACE_RACE_RECEIVED_DOLPHINS_GRACE);
        }
    }

    private static boolean hasTrident(@NotNull Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == Material.TRIDENT) return true;
        }
        return false;
    }

    private record TrackFeatureContact(
            @NotNull UUID worldId, @NotNull Material material, int x, int y, int z) {
        private static @NotNull TrackFeatureContact from(@NotNull Block block) {
            Material material = block.getType();
            if (AceRaceLaunchPads.isLaunchPad(material)) {
                // Adjacent wool blocks form one pad. Keep it active until the player leaves the pad
                // so crossing a block boundary during takeoff cannot launch the player twice.
                return new TrackFeatureContact(block.getWorld().getUID(), material, 0, 0, 0);
            }
            return new TrackFeatureContact(
                    block.getWorld().getUID(), material, block.getX(), block.getY(), block.getZ());
        }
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
        sendMessageToAllGamePlayers(
                AceRaceMessages.ACE_RACE_FINISHED
                        .replace("%player%", CoreMessages.formatPlayerName(player))
                        .replace("%place%", String.valueOf(place)));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.4F);
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
        applyProgressPointEquipment(player, AceRaceEquipment.NONE);
        presentation.restoreRacerVisibility(player);
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
        // Formal matches retain the complete roster. DAILY runs treat a disconnected racer as
        // unable
        // to finish, so that UUID must not keep the remaining racers in PROGRESS.
        Collection<UUID> requiredParticipants =
                getRunMode() == ink.ziip.championshipscore.api.game.model.GameRunMode.DAILY
                        ? gamePlayers.stream()
                                .filter(participantId -> Bukkit.getPlayer(participantId) != null)
                                .toList()
                        : gamePlayers;
        if (allParticipantsFinished(requiredParticipants, raceProgress.finishedPlayers()))
            endGame();
    }

    /**
     * Uses roster membership rather than equal list sizes so duplicate or already-removed entries
     * cannot delay the end.
     */
    static boolean allParticipantsFinished(
            @NotNull Collection<UUID> participants, @NotNull Collection<UUID> finished) {
        return !participants.isEmpty() && finished.containsAll(participants);
    }

    public void returnToLatestRespawnPoint(@NotNull Player player) {
        if (!isGameplayParticipant(player)) return;
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || raceProgress.isFinished(player.getUniqueId())) return;
        launchPads.cancelPlayer(player.getUniqueId());
        Location destination =
                latestRespawnLocations.getOrDefault(
                        player.getUniqueId(), getGameConfig().getStartSpawnPoint());
        if (destination == null) return;
        player.teleport(destination);
        player.setFallDistance(0F);
        lastMoveLocations.put(player.getUniqueId(), destination.clone());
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
        if (lap < 1) return ScoreMessages.PLACEHOLDER_NONE;
        List<Long> durations = lapDurationsMillis.get(uuid);
        if (durations == null || lap > durations.size()) return ScoreMessages.PLACEHOLDER_NONE;
        return DurationText.minutesSeconds(durations.get(lap - 1) / 1_000L);
    }

    /** Returns the three fixed sidebar slots, preserving a dash until each lap is completed. */
    public @NotNull String getLapDurationsDisplay(@NotNull UUID uuid) {
        List<Long> durations = lapDurationsMillis.get(uuid);
        List<String> slots = new ArrayList<>(3);
        for (int index = 0; index < 3; index++) {
            slots.add(
                    durations != null && index < durations.size()
                            ? DurationText.minutesSeconds(durations.get(index) / 1_000L)
                            : "-");
        }
        return String.join(" / ", slots);
    }

    public int getReachedProgressPoint(@NotNull UUID uuid) {
        return gamePlayers.contains(uuid) ? raceProgress.nextPoint(uuid) : 0;
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        if (progressTask != null) progressTask.cancel();
        launchPads.stop();
        presentation.close();
        cleanInventoryForAllGamePlayers();

        beginPostGameSettlement();

        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);
        resetPlayerHealthFoodEffectLevelInventory();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            AceRaceMessages.ACE_RACE_GAME_END_TITLE,
                            AceRaceMessages.ACE_RACE_GAME_END_SUBTITLE);
                    sendMessageToAllGamePlayers(getTeamPointsRank());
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
                        restoreRacerEquipment(player);
                        applyBaseSpeed(player, true);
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
    public void handlePlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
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
                plugin.getGameManager()
                        .getSpectatorManager()
                        .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
            } else {
                player.setGameMode(GameMode.ADVENTURE);
                returnToLatestRespawnPoint(player);
                restoreRacerEquipment(player);
                applyBaseSpeed(player, true);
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
        mapEditPreview.close();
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
    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }
}
