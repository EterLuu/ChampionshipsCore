package ink.ziip.championshipscore.api.game.skywars.runtime;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockTypes;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.event.SingleGameEndEvent;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.skywars.config.SkyWarsConfig;
import ink.ziip.championshipscore.api.game.skywars.geometry.SkyWarsMapGeometry;
import ink.ziip.championshipscore.api.game.skywars.mechanics.SkyWarsBoundaryRules;
import ink.ziip.championshipscore.api.game.skywars.mechanics.SkyWarsHappyGhastSpeed;
import ink.ziip.championshipscore.api.game.skywars.model.SkyWarsShrink;
import ink.ziip.championshipscore.api.game.skywars.model.SkyWarsVariant;
import ink.ziip.championshipscore.api.player.ChampionshipPlayer;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.SkyWarsMessages;
import ink.ziip.championshipscore.configuration.location.LocationConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Chest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class SkyWarsTeamArea extends BaseMultiTeamGameInstance {
    @Getter private final List<UUID> deathPlayer = new ArrayList<>();
    private final Map<ChampionshipTeam, Integer> teamDeathPlayers = new ConcurrentHashMap<>();
    private final List<SkyWarsShrink> shrinkTimes = new ArrayList<>();
    private final Map<ChampionshipTeam, Location> teamSpawnLocations = new HashMap<>();
    private final Map<ChampionshipTeam, HappyGhast> teamHappyGhasts = new HashMap<>();

    /** Short-lived kill attribution for players thrown off a happy ghast. */
    private final Map<UUID, HappyGhastKillCredit> happyGhastKillCredits = new ConcurrentHashMap<>();

    private static final long HAPPY_GHAST_KILL_CREDIT_MILLIS = 10_000L;
    @Getter private int timer;
    private BukkitTask startGameProgressTask;
    private BukkitTask borderCheckTask;
    private BukkitTask happyGhastSpeedTask;
    private boolean lastTeamEndCheckScheduled;
    private double radius;
    private double shrink;
    private double height;
    private double heightShrink;
    private double low;
    private double lowShrink;
    private final SkyWarsVariantRegistry variantRegistry;
    private SkyWarsVariant resolvedVariant;
    private SkyWarsMapGeometry mapGeometry;
    private SkyWarsArenaSnapshot eventSnapshot;

    @Override
    public void resetArea() {
        deathPlayer.clear();
        teamDeathPlayers.clear();
        teamSpawnLocations.clear();
        cleanupHappyGhasts();

        startGameProgressTask = null;
        borderCheckTask = null;
        lastTeamEndCheckScheduled = false;

        if (isRoundTransitionPending()) {
            if (eventSnapshot == null)
                throw new IllegalStateException("Missing SkyWars event arena snapshot");
            try {
                eventSnapshot.restore();
            } finally {
                closeEventSnapshot();
            }
            reloadShrinkTimes();
        } else {
            closeEventSnapshot();
            preloadMap();
        }
    }

    private void closeEventSnapshot() {
        if (eventSnapshot != null) eventSnapshot.close();
        eventSnapshot = null;
    }

    @Override
    public void dispose() {
        closeEventSnapshot();
        cleanupHappyGhasts();
        super.dispose();
    }

    @Override
    public void resetGame() {
        invalidateParticipantCallbacks();
        cancelIntroduction();
        cancelFinalCountdown();
        resetBaseArea();
        playerPoints.clear();
        clearSettlementParticipants();
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return mapGeometry().getBoundaryCenter();
    }

    public SkyWarsTeamArea(
            ChampionshipsCore plugin,
            SkyWarsConfig skyWarsConfig,
            boolean firstTime,
            String areaName) {
        this(plugin, skyWarsConfig, firstTime, areaName, null);
    }

    public SkyWarsTeamArea(
            ChampionshipsCore plugin,
            SkyWarsConfig skyWarsConfig,
            boolean firstTime,
            String areaName,
            SkyWarsVariantRegistry variantRegistry) {
        super(plugin, GameTypeEnum.SkyWars, new SkyWarsHandler(plugin), skyWarsConfig);
        this.variantRegistry = variantRegistry;

        getGameHandler().setSkyWarsArea(this);
        skyWarsConfig.setAreaName(areaName);

        if (firstTime) {
            getGameHandler().register();
            setGameStageEnum(GameStageEnum.WAITING);
        }
    }

    /** Preloads a clean arena at startup and immediately after each completed game. */
    public void preloadMap() {
        // loadMap teleports retained spectators after recreating the world. Do not let that
        // teleport
        // resolve through a Location cached against the world instance which is about to be
        // unloaded.
        mapGeometry = null;
        resolvedVariant = null;
        loadPublishedMapOrDraft(World.Environment.NORMAL)
                .thenAccept(
                        loaded -> {
                            if (!loaded) return;
                            resolvedVariant = resolveVariant();
                            mapGeometry = getGameConfig().resolveMapGeometry();
                            reloadShrinkTimes();
                        });
    }

    private SkyWarsVariant variant() {
        if (resolvedVariant == null) {
            resolvedVariant = resolveVariant();
        }
        return resolvedVariant;
    }

    private SkyWarsVariant resolveVariant() {
        return variantRegistry == null
                ? getGameConfig().resolveInlineVariant()
                : variantRegistry.resolve(getGameConfig());
    }

    @Override
    protected List<List<String>> getIntroductionRules() {
        return variant().presentation().ruleSections();
    }

    private SkyWarsMapGeometry mapGeometry() {
        if (mapGeometry == null) {
            mapGeometry = getGameConfig().resolveMapGeometry();
        }
        return mapGeometry;
    }

    private void reloadShrinkTimes() {
        shrinkTimes.clear();
        List<String> configuredShrinkTimes = variant().rules().boundary().shrinkSchedule();
        if (configuredShrinkTimes != null) {
            for (String key : configuredShrinkTimes) {
                String[] shrinkTimeSetting = key.split(":");
                if (shrinkTimeSetting.length == 4) {
                    try {
                        int start = Integer.parseInt(shrinkTimeSetting[0]);
                        int end = Integer.parseInt(shrinkTimeSetting[1]);
                        int toRadius = Integer.parseInt(shrinkTimeSetting[2]);
                        int toHeight = Integer.parseInt(shrinkTimeSetting[3]);
                        shrinkTimes.add(new SkyWarsShrink(start, end, toRadius, toHeight));
                    } catch (NumberFormatException e) {
                        logGame(
                                Level.WARNING,
                                MessageConfig.codeText("sky-wars-team-area.reload-shrink-times-1"),
                                MessageConfig.codeText(
                                        "sky-wars-team-area.reload-shrink-times-2", key));
                    }
                } else {
                    logGame(
                            Level.WARNING,
                            MessageConfig.codeText("sky-wars-team-area.reload-shrink-times-1"),
                            MessageConfig.codeText(
                                    "sky-wars-team-area.reload-shrink-times-2", key));
                }
            }
        }
    }

    @Override
    public void startGamePreparation() {
        boolean needsRoundReset = isEventRun();
        if (isFormalEventRun()) {
            var schedule = plugin.getScheduleManager().getSkyWarsScheduleManager();
            needsRoundReset = schedule.getSubRound() < schedule.getTotalRounds();
        }
        if (needsRoundReset && eventSnapshot == null)
            eventSnapshot = SkyWarsArenaSnapshot.capture(mapGeometry());
        setGameStageEnum(GameStageEnum.PREPARATION);

        // Rule-introduction phase (if configured): gather players at the introduction spawn point
        // and
        // broadcast the configured rule sections, then run the normal preparation below.
        startGameIntroduction(this::startFormalPreparation);
    }

    /** Normal preparation: spawn assignment + countdown, runs after the rule-introduction phase. */
    private void startFormalPreparation() {

        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);

        assignTeamSpawnPoints();
        teleportAllPlayersToAssignedTeamSpawns();

        resetPlayerHealthFoodEffectLevelInventory();

        announceGamePreparation(
                SkyWarsMessages.SKY_WARS_START_PREPARATION,
                SkyWarsMessages.SKY_WARS_START_PREPARATION_TITLE,
                SkyWarsMessages.SKY_WARS_START_PREPARATION_SUBTITLE);

        SkyWarsBoundaryRules boundary = variant().rules().boundary();
        setBorderShrinkTask(
                boundary.enableAtRemainingSeconds(),
                0,
                boundary.radius(),
                boundary.defaultHeight(),
                boundary.lowestHeight(),
                boundary.radius(),
                boundary.middleHeight());

        startGameProgress();
    }

    protected void startGameProgress() {
        int offlinePlayers = 0;
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                deathPlayer.add(uuid);
                offlinePlayers++;
            }
        }
        addPointsToAllSurvivePlayers(
                offlinePlayers * variant().scoring().playerEliminationSurvival());

        for (UUID uuid : deathPlayer) {
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
            if (championshipTeam != null) {
                addTeamDeathPlayer(championshipTeam, false);
                logGame(
                        Level.INFO,
                        MessageConfig.codeText("sky-wars-team-area.start-game-progress-1"),
                        MessageConfig.codeText(
                                "sky-wars-team-area.start-game-progress-2",
                                playerManager.getPlayerName(uuid),
                                uuid));
            }
        }

        changeGameModelForAllGamePlayers(GameMode.SURVIVAL);

        resetPlayerHealthFoodEffectLevelInventory();

        giveItemToAllGamePlayers();

        startFinalCountdown(
                variant().lifecycle().countdownSeconds(),
                SkyWarsMessages.SKY_WARS_GAME_START_SOON_TITLE,
                SkyWarsMessages.SKY_WARS_GAME_START_TITLE,
                SkyWarsMessages.SKY_WARS_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        if (variant().rules().glassCage()) {
            for (ChampionshipTeam championshipTeam : gameTeams) {
                for (Player player : championshipTeam.getOnlinePlayers()) {
                    clearGlassCages(player);
                    break;
                }
            }
        }

        int duration = variant().lifecycle().durationSeconds();
        startGameProgressTask =
                startRemainingTimer(
                        duration,
                        seconds -> {
                            timer = seconds;
                            updateGameTimerBossBar(skyWarsBossBarTitle(), timer, duration);

                            if (timer == 0) return;

                            announceUpcomingTimedEvent();

                            if (timer == variant().rules().boundary().enableAtRemainingSeconds()) {
                                startBorderShrink();
                            }

                            Integer spawnHappyGhastTime =
                                    variant().rules().spawnHappyGhastAtRemainingSeconds();
                            if (spawnHappyGhastTime != null && timer == spawnHappyGhastTime) {
                                if (spawnTeamHappyGhasts() > 0) {
                                    sendMessageToAllGamePlayers(
                                            SkyWarsMessages.SKY_WARS_HAPPY_GHAST_SPAWNED);
                                    sendActionBarToAllGamePlayers(
                                            SkyWarsMessages
                                                    .SKY_WARS_HAPPY_GHAST_SPAWNED_ACTION_BAR);
                                    playSoundToAllGamePlayers(Sound.BLOCK_BELL_USE, 1, 1.2F);
                                }
                            }

                            for (SkyWarsShrink skyWarsShrink : shrinkTimes) {
                                if (timer == skyWarsShrink.getStartTime()) {
                                    setBorderShrinkTask(
                                            skyWarsShrink.getStartTime(),
                                            skyWarsShrink.getEndTime(),
                                            radius,
                                            height,
                                            low,
                                            skyWarsShrink.getToRadius(),
                                            skyWarsShrink.getToHeight());
                                    sendMessageToAllGamePlayers(
                                            SkyWarsMessages.SKY_WARS_BOARD_SHRINK);
                                    sendActionBarToAllGamePlayers(
                                            SkyWarsMessages.SKY_WARS_BOARD_SHRINK);
                                    playSoundToAllGamePlayers(Sound.BLOCK_ANVIL_USE, 1, 12F);
                                }
                                if (timer == skyWarsShrink.getEndTime()) {
                                    lowShrink = 0;
                                    heightShrink = 0;
                                    shrink = 0;
                                    sendMessageToAllGamePlayers(
                                            SkyWarsMessages.SKY_WARS_STOP_BOARD_SHRINK);
                                    if (!hasShrinkStartingAt(timer))
                                        sendActionBarToAllGamePlayers(
                                                SkyWarsMessages.SKY_WARS_STOP_BOARD_SHRINK);
                                    playSoundToAllGamePlayers(Sound.BLOCK_BELL_USE, 1, 12F);
                                }
                            }

                            if (timer
                                    == variant().rules().disableHealthRegainAtRemainingSeconds()) {
                                sendMessageToAllGamePlayers(
                                        SkyWarsMessages.SKY_WARS_DEDUCT_FOOD_LEVEL);
                                sendActionBarToAllGamePlayers(
                                        SkyWarsMessages.SKY_WARS_DEDUCT_FOOD_LEVEL);
                            }

                            if (timer
                                    <= variant().rules().disableHealthRegainAtRemainingSeconds()) {
                                damageAllPlayers();
                            }
                        },
                        this::endGame);

        scheduleEndIfOneTeamRemains();
    }

    private String skyWarsBossBarTitle() {
        boolean shrink = activeShrink() != null;
        boolean drain = timer <= variant().rules().disableHealthRegainAtRemainingSeconds();
        if (shrink && drain) {
            return SkyWarsMessages.SKY_WARS_BOSS_BAR_SHRINK_DRAIN
                    .replace("%time%", CoreMessages.bossBarTime(timer))
                    .replace(
                            "%shrink-time%",
                            CoreMessages.bossBarTime(
                                    Math.max(0, timer - activeShrink().getEndTime())));
        }
        if (shrink) {
            return SkyWarsMessages.SKY_WARS_BOSS_BAR_SHRINK
                    .replace("%time%", CoreMessages.bossBarTime(timer))
                    .replace(
                            "%shrink-time%",
                            CoreMessages.bossBarTime(
                                    Math.max(0, timer - activeShrink().getEndTime())));
        }
        if (drain)
            return SkyWarsMessages.SKY_WARS_BOSS_BAR_DRAIN.replace(
                    "%time%", CoreMessages.bossBarTime(timer));
        return SkyWarsMessages.SKY_WARS_BOSS_BAR.replace("%time%", CoreMessages.bossBarTime(timer));
    }

    private void announceUpcomingTimedEvent() {
        Integer happyGhastTime = variant().rules().spawnHappyGhastAtRemainingSeconds();
        if (happyGhastTime != null) {
            int warning = timer - happyGhastTime;
            if (warning >= 1 && warning <= 10) {
                sendActionBarToAllGamePlayers(
                        SkyWarsMessages.SKY_WARS_HAPPY_GHAST_COUNT_DOWN.replace(
                                "%time%", String.valueOf(warning)));
                return;
            }
        }

        for (SkyWarsShrink shrinkTime : shrinkTimes) {
            int warning = timer - shrinkTime.getStartTime();
            if (warning >= 1 && warning <= 10) {
                sendActionBarToAllGamePlayers(
                        SkyWarsMessages.SKY_WARS_BOARD_SHRINK_COUNT_DOWN.replace(
                                "%time%", String.valueOf(warning)));
                return;
            }
        }

        int healthDrainWarning = timer - variant().rules().disableHealthRegainAtRemainingSeconds();
        if (healthDrainWarning >= 1 && healthDrainWarning <= 10) {
            sendActionBarToAllGamePlayers(
                    SkyWarsMessages.SKY_WARS_HEALTH_DRAIN_COUNT_DOWN.replace(
                            "%time%", String.valueOf(healthDrainWarning)));
        }
    }

    private SkyWarsShrink activeShrink() {
        for (SkyWarsShrink shrinkTime : shrinkTimes) {
            if (timer <= shrinkTime.getStartTime() && timer > shrinkTime.getEndTime())
                return shrinkTime;
        }
        return null;
    }

    private boolean hasShrinkStartingAt(int remainingSeconds) {
        for (SkyWarsShrink shrinkTime : shrinkTimes) {
            if (shrinkTime.getStartTime() == remainingSeconds) return true;
        }
        return false;
    }

    private void setBorderShrinkTask(
            int start,
            int end,
            double startRadius,
            double startHeight,
            double startLow,
            int toRadius,
            int toHeight) {
        radius = startRadius;
        shrink = (radius - toRadius) / (start - end);

        height = startHeight;
        low = startLow;

        heightShrink = (height - toHeight) / (start - end);
        lowShrink = heightShrink;
    }

    protected void startBorderShrink() {
        final List<UUID> gamePlayersCopy = new ArrayList<>(gamePlayers);
        borderCheckTask =
                scheduler.runTaskTimer(
                        plugin,
                        () -> {
                            Location center = mapGeometry().getBoundaryCenter();

                            for (UUID uuid : gamePlayersCopy) {
                                Player player = Bukkit.getPlayer(uuid);

                                if (player != null && isGameplayParticipant(player)) {
                                    Location location = player.getLocation();
                                    ChampionshipPlayer championshipPlayer =
                                            plugin.getPlayerManager().getPlayer(player);

                                    double distance =
                                            Math.hypot(
                                                    center.getX() - location.getX(),
                                                    center.getZ() - location.getZ());

                                    if (radius - 10 < distance && distance < radius + 10) {
                                        setParticles(
                                                player,
                                                center.clone(),
                                                location.clone(),
                                                radius,
                                                !(radius <= 20));
                                    }

                                    if (location.getY() > height - 10
                                            || location.getY() < low + 10) {
                                        setHeightParticles(player, location.clone(), height);
                                        setHeightParticles(player, location.clone(), low);
                                    }

                                    if (distance >= radius
                                            || location.getY() > height
                                            || location.getY() < low) {
                                        player.damage(1);
                                        championshipPlayer.setRedScreen();
                                        championshipPlayer.sendActionBar(
                                                SkyWarsMessages.SKY_WARS_OUT_OF_BORDER);
                                    } else {
                                        championshipPlayer.removeRedScreen();
                                    }
                                }
                            }
                            height = height - heightShrink;
                            low = low + lowShrink;
                            radius = radius - shrink;
                            if (radius < 0) radius = 0;
                            int middleHeight = variant().rules().boundary().middleHeight();
                            if (height < middleHeight) height = middleHeight;
                            if (low > middleHeight) low = middleHeight;
                        },
                        0,
                        20L);
    }

    private void setParticles(
            Player player,
            Location center,
            Location location,
            double radiusSnapshot,
            boolean byAngle) {
        // This method is called by the synchronous border task. Bukkit/Paper entity and
        // world particle APIs must remain on the server thread; doing this asynchronously
        // can race player death/respawn and world/chunk teardown.
        World world = location.getWorld();

        double x = center.getX();
        double z = center.getZ();
        double x1 = location.getX();
        double z1 = location.getZ();
        double y = location.getY();

        if (world != null) {
            double alpha = Math.atan2(z1 - z, x1 - x);

            for (double h = y - 3; h < y + 5; h++) {
                double beta, endBeta, increment;
                if (byAngle) {
                    beta = alpha - 0.0872;
                    endBeta = alpha + 0.0872;
                    increment = 0.01;
                } else {
                    beta = 0;
                    endBeta = 20;
                    increment = 1;
                }
                for (; beta <= endBeta; beta += increment) {
                    double x2 = center.getX() + radiusSnapshot * Math.cos(beta);
                    double z2 = center.getZ() + radiusSnapshot * Math.sin(beta);
                    Location particleLoc = new Location(center.getWorld(), x2, h, z2);
                    player.spawnParticle(
                            Particle.DUST,
                            particleLoc,
                            1,
                            new Particle.DustOptions(Color.fromRGB(0xff0000), 1));
                }
            }
        }
    }

    private void setHeightParticles(Player player, Location location, double y) {
        // Called by the synchronous border task; keep the Bukkit calls on that thread.
        World world = location.getWorld();
        if (world != null) {
            for (int radius = 1; radius < 5; radius++) {
                for (double beta = 0; beta <= 20; beta += 1) {
                    double x2 = location.getX() + radius * Math.cos(beta);
                    double z2 = location.getZ() + radius * Math.sin(beta);
                    Location particleLoc = new Location(location.getWorld(), x2, y, z2);
                    player.spawnParticle(
                            Particle.DUST,
                            particleLoc,
                            1,
                            new Particle.DustOptions(Color.fromRGB(0xff0000), 1));
                }
            }
        }
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        if (startGameProgressTask != null) startGameProgressTask.cancel();
        if (borderCheckTask != null) borderCheckTask.cancel();

        cleanupHappyGhasts();
        teamSpawnLocations.clear();

        if (isSettlementAllowed()) calculatePoints();

        setGameStageEnum(GameStageEnum.END);

        announceGameEnd(
                SkyWarsMessages.SKY_WARS_GAME_END_TITLE,
                SkyWarsMessages.SKY_WARS_GAME_END_SUBTITLE);

        beginPostGameSettlement();
        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);

        resetPlayerHealthFoodEffectLevelInventory();

        publishGameEndEvent(new SingleGameEndEvent(this, gameTeams));
        finishPostGameAfterEndEvent();
    }

    protected void calculatePoints() {
        for (UUID uuid : gamePlayers) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, variant().scoring().survive());
            }
        }

        sendMessageToAllGamePlayers(getTeamPointsRank());
        addPlayerPointsToDatabase();
    }

    private void addTeamDeathPlayer(ChampionshipTeam championshipTeam, boolean addedPoints) {
        teamDeathPlayers.put(
                championshipTeam, teamDeathPlayers.getOrDefault(championshipTeam, 0) + 1);
        Integer deathPlayer = teamDeathPlayers.get(championshipTeam);
        logGame(
                Level.INFO,
                MessageConfig.codeText("sky-wars-team-area.add-team-death-player-1"),
                MessageConfig.codeText(
                        "sky-wars-team-area.add-team-death-player-2",
                        championshipTeam.getName(),
                        deathPlayer));
        if (deathPlayer != null) {
            if (deathPlayer == getParticipatingTeamSize(championshipTeam)) {
                sendMessageToAllGamePlayers(
                        SkyWarsMessages.SKY_WARS_WHOLE_TEAM_WAS_KILLED.replace(
                                "%team%", championshipTeam.getColoredName()));
                killTeamHappyGhast(championshipTeam);
                if (addedPoints)
                    addPointsToAllSurvivePlayers(variant().scoring().teamEliminationSurvival());
            }
        }
    }

    protected void addDeathPlayer(Player player) {
        addDeathPlayer(player.getUniqueId());
    }

    private synchronized void addDeathPlayer(UUID uuid) {
        if (deathPlayer.contains(uuid)) return;

        deathPlayer.add(uuid);
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
        if (championshipTeam != null) {
            addTeamDeathPlayer(championshipTeam, true);
        }
        addPointsToAllSurvivePlayers(variant().scoring().playerEliminationSurvival());
        scheduleEndIfOneTeamRemains();
    }

    private int getParticipatingTeamSize(ChampionshipTeam team) {
        int participants = 0;
        for (UUID uuid : team.getMembers()) {
            if (gamePlayers.contains(uuid)) participants++;
        }
        return participants;
    }

    private int countSurvivingTeams() {
        int survivingTeams = 0;
        for (ChampionshipTeam team : gameTeams) {
            for (UUID uuid : team.getMembers()) {
                if (gamePlayers.contains(uuid) && !deathPlayer.contains(uuid)) {
                    survivingTeams++;
                    break;
                }
            }
        }
        return survivingTeams;
    }

    /**
     * Defers the terminal check until the current death/quit event has finished awarding kill
     * points and broadcasting its death message. Multiple eliminations in the same tick share one
     * recheck.
     */
    private void scheduleEndIfOneTeamRemains() {
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || lastTeamEndCheckScheduled
                || countSurvivingTeams() > 1) {
            return;
        }

        lastTeamEndCheckScheduled = true;
        long generation = captureGameGeneration();
        scheduler.runTask(
                plugin,
                () -> {
                    if (generation != captureGameGeneration() || isDisposed()) return;
                    lastTeamEndCheckScheduled = false;
                    if (getGameStageEnum() == GameStageEnum.PROGRESS
                            && countSurvivingTeams() <= 1) {
                        logGame(
                                Level.INFO,
                                MessageConfig.codeText(
                                        "sky-wars-team-area.schedule-end-if-one-team-remains-1"),
                                MessageConfig.codeText(
                                        "sky-wars-team-area.schedule-end-if-one-team-remains-2",
                                        countSurvivingTeams()));
                        endGame();
                    }
                });
    }

    private void addPointsToAllSurvivePlayers(int points) {
        for (UUID uuid : gamePlayers) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, points);
            }
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            scheduleParticipantRespawn(
                    player,
                    () -> {
                        if (!isGameplayParticipant(player)) return;
                        if (!restoreSharedPreGameParticipant(event.getEntity())) {
                            teleportPlayerToAssignedTeamSpawn(event.getEntity());
                            event.getEntity().setGameMode(GameMode.ADVENTURE);
                        }
                    });
            return;
        }

        scheduleParticipantRespawn(
                player,
                () -> {
                    plugin.getGameManager()
                            .getSpectatorManager()
                            .enterParticipantSpectator(
                                    event.getEntity(), this, getSpectatorSpawnLocation());
                });

        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        spawnTomb(player, event.getDrops());

        Player assailant = player.getKiller();
        EntityDamageEvent entityDamageEvent = player.getLastDamageCause();
        UUID assailantUuid = assailant == null ? null : assailant.getUniqueId();
        if (entityDamageEvent != null
                && (entityDamageEvent.getCause() == EntityDamageEvent.DamageCause.FALL
                        || entityDamageEvent.getCause() == EntityDamageEvent.DamageCause.VOID)) {
            UUID happyGhastKiller = consumeHappyGhastKiller(player);
            if (happyGhastKiller != null) {
                assailantUuid = happyGhastKiller;
            }
        }

        addDeathPlayer(player);

        if (assailantUuid != null) {
            ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(player);
            ChampionshipTeam assailantTeam = plugin.getTeamManager().getTeamByPlayer(assailantUuid);

            if (playerTeam == null || assailantTeam == null) return;

            String message = SkyWarsMessages.SKY_WARS_KILL_PLAYER;

            if (entityDamageEvent != null) {
                EntityDamageEvent.DamageCause damageCause = entityDamageEvent.getCause();
                if (damageCause == EntityDamageEvent.DamageCause.VOID) {
                    message = SkyWarsMessages.SKY_WARS_KILL_PLAYER_BY_VOID;
                }
            }

            if (playerTeam.equals(assailantTeam)) {
                message = SkyWarsMessages.SKY_WARS_KILL_TEAM_PLAYER;
                message =
                        message.replace("%player%", CoreMessages.formatPlayerName(player))
                                .replace("%killer%", CoreMessages.formatPlayerName(assailantUuid));
                sendMessageToAllGamePlayers(message);
                return;
            }

            message =
                    message.replace("%player%", CoreMessages.formatPlayerName(player))
                            .replace("%killer%", CoreMessages.formatPlayerName(assailantUuid));

            sendMessageToAllGamePlayers(message);

            addPlayerPoints(assailantUuid, variant().scoring().kill());
        } else {

            String message = SkyWarsMessages.SKY_WARS_PLAYER_DEATH;

            if (entityDamageEvent != null) {
                EntityDamageEvent.DamageCause damageCause = entityDamageEvent.getCause();
                if (damageCause == EntityDamageEvent.DamageCause.VOID) {
                    message = SkyWarsMessages.SKY_WARS_PLAYER_DEATH_BY_VOID;
                }
            }

            message = message.replace("%player%", CoreMessages.formatPlayerName(player));
            sendMessageToAllGamePlayers(message);
        }
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        sendMessageToAllGamePlayers(
                SkyWarsMessages.SKY_WARS_PLAYER_LEAVE.replace(
                        "%player%", CoreMessages.formatPlayerName(player)));
        addDeathPlayer(player);
    }

    @Override
    public void handlePlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            if (!restoreSharedPreGameParticipant(player)) {
                teleportPlayerToAssignedTeamSpawn(player);
                player.setGameMode(GameMode.ADVENTURE);
            }
            return;
        }

        if ((getGameStageEnum() == GameStageEnum.COUNTDOWN
                        || getGameStageEnum() == GameStageEnum.PROGRESS)
                && !deathPlayer.contains(player.getUniqueId())) {
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
            Location spawn = team == null ? null : teamSpawnLocations.get(team);
            if (spawn != null) {
                player.teleport(spawn);
                player.setGameMode(GameMode.SURVIVAL);
                return;
            }
        }
        if (getGameStageEnum() == GameStageEnum.END) {
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
    }

    public int getPlayerBoarderDistance(Player player) {
        Location location = player.getLocation();
        Location center = mapGeometry().getBoundaryCenter();
        double distance =
                Math.hypot(center.getX() - location.getX(), center.getZ() - location.getZ());
        return (int) Math.abs(radius - distance);
    }

    public void spawnTomb(Player player, List<ItemStack> items) {
        if (player == null || !gamePlayers.contains(player.getUniqueId())) {
            return;
        }

        Location location = player.getLocation();
        World world = location.getWorld();

        if (world != null) {
            if (world.getBlockAt(location).getType() != Material.AIR) {
                for (int i = 1; i <= 5; i++) {
                    Location belowLocation = location.clone().add(0, i, 0);
                    if (world.getBlockAt(belowLocation).getType() == Material.AIR) {
                        location = belowLocation;
                        break;
                    }
                }
            }

            if (world.getBlockAt(location).getType() != Material.AIR) {
                return;
            }

            world.getBlockAt(location).setType(Material.CHEST);
            // The death event owns the remaining drops if the chest cannot hold everything.
            world.spawnParticle(
                    Particle.DUST,
                    location.clone().add(0.5, 0.5, 0.5),
                    100,
                    new Particle.DustOptions(Color.fromRGB(0xff0000), 1));

            Chest chest = (Chest) world.getBlockAt(location).getState();
            List<ItemStack> overflow = new ArrayList<>();
            for (ItemStack item : items) {
                if (item != null && item.getType() != Material.AIR) {
                    overflow.addAll(chest.getBlockInventory().addItem(item.clone()).values());
                }
            }

            items.clear();
            items.addAll(overflow);
        }
    }

    public int getSurvivedPlayerNums() {
        return gamePlayers.size() - deathPlayer.size();
    }

    public int getSurvivedTeamNums() {
        int i = 0;
        for (ChampionshipTeam championshipTeam : teamDeathPlayers.keySet()) {
            if (teamDeathPlayers.get(championshipTeam) == championshipTeam.getMembers().size()) i++;
        }
        return gameTeams.size() - i;
    }

    private void assignTeamSpawnPoints() {
        Iterator<String> spawnPointsI = mapGeometry().getTeamSpawns().iterator();

        Collections.shuffle(gameTeams);

        for (ChampionshipTeam championshipTeam : gameTeams) {
            if (!spawnPointsI.hasNext()) {
                spawnPointsI = mapGeometry().getTeamSpawns().iterator();
            }
            Location location = LocationConfig.readLocation(spawnPointsI.next());
            // Record the raw spawn point (without player offsets) so the team's
            // happy ghast can be spawned exactly here later in the game.
            teamSpawnLocations.put(championshipTeam, location.clone());
        }
    }

    private void teleportAllPlayersToAssignedTeamSpawns() {
        for (ChampionshipTeam team : gameTeams) {
            Location location = teamSpawnLocations.get(team);
            if (location == null) continue;
            List<Player> onlinePlayers = team.getOnlinePlayers();
            for (int i = 0; i < onlinePlayers.size(); i++) {
                Player player = onlinePlayers.get(i);
                Location spawn = location.clone();
                spawn.setX(spawn.getX() + (i % 2 == 0 ? -1 : 1));
                spawn.setZ(spawn.getZ() + (i < 2 ? -1 : 1));
                player.teleport(spawn);
            }
        }
    }

    public void teleportPlayerToAssignedTeamSpawn(@NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        Location assigned = team == null ? null : teamSpawnLocations.get(team);
        Location fallback = assigned == null ? getSpectatorSpawnLocation() : assigned;
        player.teleport(getPreparationTeleportLocation(fallback));
    }

    /**
     * Spawns each team's 50-HP happy ghast; area2 restores vanilla flight with slower unridden
     * movement.
     */
    private int spawnTeamHappyGhasts() {
        int spawned = 0;
        boolean vanillaFlight = "area2".equalsIgnoreCase(getGameConfig().getAreaName());
        for (Map.Entry<ChampionshipTeam, Location> entry : teamSpawnLocations.entrySet()) {
            ChampionshipTeam team = entry.getKey();
            if (teamDeathPlayers.getOrDefault(team, 0) >= team.getMembers().size()) {
                continue;
            }

            Location baseLocation = entry.getValue();
            World world = baseLocation.getWorld();
            if (world == null) {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-wars-team-area.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-wars-team-area.spawn-team-happy-ghasts-2", team.getName()));
                continue;
            }

            Location spawnLocation = baseLocation.clone().add(0, 2, 0);
            HappyGhast happyGhast =
                    (HappyGhast) world.spawnEntity(spawnLocation, EntityType.HAPPY_GHAST);
            if (happyGhast == null) {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-wars-team-area.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-wars-team-area.spawn-team-happy-ghasts-3", team.getName()));
                continue;
            }

            happyGhast.setAI(vanillaFlight);
            // Keep team mounts until the game's end/reset/dispose cleanup removes them.
            happyGhast.setPersistent(true);
            happyGhast.setRemoveWhenFarAway(false);
            happyGhast.setAdult();
            if (vanillaFlight) {
                happyGhast.setGravity(true);
                SkyWarsHappyGhastSpeed.update(happyGhast);
            }

            // Team-colored harness in the BODY slot (same slot as llama carpet / wolf armor).
            Material harnessMaterial = Material.getMaterial(team.getColorName() + "_HARNESS");
            if (harnessMaterial != null) {
                EntityEquipment equipment = happyGhast.getEquipment();
                if (equipment != null) {
                    equipment.setItem(EquipmentSlot.BODY, new ItemStack(harnessMaterial));
                }
            } else {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-wars-team-area.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-wars-team-area.spawn-team-happy-ghasts-4",
                                team.getName(),
                                team.getColorName()));
            }

            // 50 HP: raise max health first so setHealth(50) is not capped.
            AttributeInstance maxHealth = happyGhast.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                maxHealth.setBaseValue(50.0);
                happyGhast.setHealth(50.0);
            }

            HappyGhast previousHappyGhast = teamHappyGhasts.put(team, happyGhast);
            if (previousHappyGhast != null && !previousHappyGhast.isDead()) {
                previousHappyGhast.remove();
            }

            logGame(
                    Level.INFO,
                    MessageConfig.codeText("sky-wars-team-area.spawn-team-happy-ghasts-1"),
                    MessageConfig.codeText(
                            "sky-wars-team-area.spawn-team-happy-ghasts-5",
                            team.getName(),
                            team.getColorName()));
            spawned++;
        }
        if (vanillaFlight && spawned > 0) {
            if (happyGhastSpeedTask != null) happyGhastSpeedTask.cancel();
            happyGhastSpeedTask =
                    scheduler.runTaskTimer(
                            plugin,
                            () -> {
                                if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
                                for (HappyGhast ghast : teamHappyGhasts.values()) {
                                    if (ghast.isValid() && !ghast.isDead())
                                        SkyWarsHappyGhastSpeed.update(ghast);
                                }
                            },
                            1L,
                            1L);
        }
        return spawned;
    }

    public boolean isTeamHappyGhast(HappyGhast happyGhast) {
        return teamHappyGhasts.containsValue(happyGhast);
    }

    /**
     * Records players carried by or standing on a team happy ghast when it is killed. A player
     * standing on its collision box is not a Bukkit passenger, but will fall for exactly the same
     * reason once the ghast dies.
     */
    public void recordHappyGhastKill(@NotNull HappyGhast happyGhast, @NotNull UUID killerUuid) {
        long expiresAt = System.currentTimeMillis() + HAPPY_GHAST_KILL_CREDIT_MILLIS;
        for (Entity passenger : happyGhast.getPassengers()) {
            if (passenger instanceof Player player) {
                recordHappyGhastKillCredit(player, killerUuid, expiresAt);
            }
        }
        BoundingBox happyGhastBounds = happyGhast.getBoundingBox();
        for (UUID playerUuid : gamePlayers) {
            Player player = Bukkit.getPlayer(playerUuid);
            if (player != null && isStandingOnHappyGhast(player, happyGhastBounds)) {
                recordHappyGhastKillCredit(player, killerUuid, expiresAt);
            }
        }
    }

    private void recordHappyGhastKillCredit(
            @NotNull Player player, @NotNull UUID killerUuid, long expiresAt) {
        UUID playerUuid = player.getUniqueId();
        if (gamePlayers.contains(playerUuid) && !deathPlayer.contains(playerUuid)) {
            happyGhastKillCredits.put(playerUuid, new HappyGhastKillCredit(killerUuid, expiresAt));
        }
    }

    private boolean isStandingOnHappyGhast(
            @NotNull Player player, @NotNull BoundingBox happyGhastBounds) {
        BoundingBox playerBounds = player.getBoundingBox();
        boolean horizontalOverlap =
                playerBounds.getMaxX() > happyGhastBounds.getMinX()
                        && playerBounds.getMinX() < happyGhastBounds.getMaxX()
                        && playerBounds.getMaxZ() > happyGhastBounds.getMinZ()
                        && playerBounds.getMinZ() < happyGhastBounds.getMaxZ();
        double feetY = playerBounds.getMinY();
        return horizontalOverlap
                && feetY >= happyGhastBounds.getMaxY() - 0.25
                && feetY <= happyGhastBounds.getMaxY() + 1.5;
    }

    /** Consumes a pending happy-ghast kill credit, if the fall happened soon enough. */
    UUID consumeHappyGhastKiller(@NotNull Player player) {
        HappyGhastKillCredit credit = happyGhastKillCredits.remove(player.getUniqueId());
        if (credit == null || credit.expiresAt() < System.currentTimeMillis()) {
            return null;
        }
        return credit.killerUuid();
    }

    private record HappyGhastKillCredit(UUID killerUuid, long expiresAt) {}

    public int getKillPoints() {
        return variant().scoring().kill();
    }

    public boolean canRideTeamHappyGhast(Player player, HappyGhast happyGhast) {
        UUID playerId = player.getUniqueId();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || !gamePlayers.contains(playerId)
                || deathPlayer.contains(playerId)) {
            return false;
        }

        ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(playerId);
        return playerTeam != null && happyGhast.equals(teamHappyGhasts.get(playerTeam));
    }

    private void killTeamHappyGhast(ChampionshipTeam team) {
        HappyGhast happyGhast = teamHappyGhasts.remove(team);
        if (happyGhast != null && !happyGhast.isDead()) {
            happyGhast.setHealth(0);
            logGame(
                    Level.INFO,
                    MessageConfig.codeText("sky-wars-team-area.spawn-team-happy-ghasts-1"),
                    MessageConfig.codeText(
                            "sky-wars-team-area.kill-team-happy-ghast-1", team.getName()));
        }
    }

    /** Shared cleanup for match end, map reset and instance disposal. */
    private void cleanupHappyGhasts() {
        if (happyGhastSpeedTask != null) {
            happyGhastSpeedTask.cancel();
            happyGhastSpeedTask = null;
        }
        for (HappyGhast happyGhast : teamHappyGhasts.values()) {
            if (happyGhast != null && !happyGhast.isDead()) {
                happyGhast.remove();
            }
        }
        teamHappyGhasts.clear();
        happyGhastKillCredits.clear();
    }

    private void damageAllPlayers() {
        Collections.shuffle(gamePlayers);

        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);

            if (player != null) {
                if (!deathPlayer.contains(player.getUniqueId())) {
                    int level = player.getFoodLevel() - 1;
                    player.setFoodLevel(Math.max(level, 0));
                }
            }
        }
    }

    private void clearGlassCages(Player player) {
        com.sk89q.worldedit.world.World world = BukkitAdapter.adapt(player.getWorld());

        try (EditSession editSession = WorldEdit.getInstance().newEditSession(world)) {
            Location playerLocation = player.getLocation();
            int radius = 5;
            BlockVector3 pos1 =
                    BukkitAdapter.asBlockVector(
                            playerLocation.clone().add(-radius, -radius, -radius));
            BlockVector3 pos2 =
                    BukkitAdapter.asBlockVector(playerLocation.clone().add(radius, radius, radius));

            Region region = new CuboidRegion(pos1, pos2);
            Set<BaseBlock> baseBlocks = new HashSet<>();
            baseBlocks.add(
                    new BaseBlock(BukkitAdapter.asBlockState(new ItemStack(Material.GLASS))));
            editSession.replaceBlocks(region, baseBlocks, BlockTypes.AIR);
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            "Unable to clear SkyWars cage for " + player.getUniqueId(),
                            failure);
        }
    }

    private void giveItemToAllGamePlayers() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                PlayerInventory inventory = player.getInventory();
                ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
                if (championshipTeam != null) {
                    inventory.setBoots(championshipTeam.getBoots());
                }
            }
        }
    }

    @Override
    public SkyWarsConfig getGameConfig() {
        return (SkyWarsConfig) gameConfig;
    }

    @Override
    public SkyWarsHandler getGameHandler() {
        return (SkyWarsHandler) gameHandler;
    }

    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }
}
