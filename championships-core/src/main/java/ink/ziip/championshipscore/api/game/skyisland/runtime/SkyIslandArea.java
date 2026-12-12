package ink.ziip.championshipscore.api.game.skyisland.runtime;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockTypes;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.api.game.skyisland.geometry.SkyIslandMapGeometry;
import ink.ziip.championshipscore.api.game.skyisland.mechanics.SkyIslandBoundaryRules;
import ink.ziip.championshipscore.api.game.skyisland.model.SkyIslandSettings;
import ink.ziip.championshipscore.api.player.ChampionshipPlayer;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.SkyIslandMessages;
import ink.ziip.championshipscore.configuration.location.LocationConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.block.Chest;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class SkyIslandArea extends BaseMultiTeamGameInstance {
    private final Set<UUID> deathPlayer = new LinkedHashSet<>();
    private final Map<ChampionshipTeam, Integer> teamDeathPlayers = new ConcurrentHashMap<>();
    private final Map<ChampionshipTeam, Location> teamSpawnLocations = new HashMap<>();
    private final SkyBlockleMounts mounts = new SkyBlockleMounts(this);

    SkyBlockleMounts mounts() {
        return mounts;
    }

    boolean eliminated(UUID uuid) {
        return deathPlayer.contains(uuid);
    }

    private boolean lastTeamEndCheckScheduled;
    private SkyIslandBoundaryRules.Frame border;
    private SkyIslandMapGeometry mapGeometry;
    private SkyIslandArenaSnapshot eventSnapshot;

    @Override
    public void resetArea() {
        deathPlayer.clear();
        teamDeathPlayers.clear();
        teamSpawnLocations.clear();
        mounts.clear();

        border = null;
        lastTeamEndCheckScheduled = false;

        if (isRoundTransitionPending()) {
            if (eventSnapshot == null)
                throw new IllegalStateException("Missing sky island event arena snapshot");
            try {
                eventSnapshot.restore();
            } finally {
                closeEventSnapshot();
            }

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
        mounts.clear();
        super.dispose();
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return mapGeometry().getSpectatorSpawn();
    }

    public SkyIslandArea(ChampionshipsCore plugin, SkyIslandConfig config, boolean firstTime) {
        super(plugin, config.getGame(), new SkyIslandHandler(plugin), config);
        getGameHandler().setArea(this);
        config.setAreaName(config.getConfigName());
        if (firstTime) {
            getGameHandler().register();
            transitionTo(GameStageEnum.WAITING);
        }
    }

    /** Preloads a clean arena at startup and immediately after each completed game. */
    public void preloadMap() {
        // loadMap teleports retained spectators after recreating the world. Do not let that
        // teleport
        // resolve through a Location cached against the world instance which is about to be
        // unloaded.
        mapGeometry = null;
        loadPublishedMapOrDraft(World.Environment.NORMAL)
                .thenAccept(
                        loaded -> {
                            if (!loaded) return;
                            mapGeometry = getGameConfig().resolveMapGeometry();
                        });
    }

    private SkyIslandSettings settings() {
        return getGameConfig().getSettings();
    }

    String message(String template) {
        return template.replace("%game%", getGameTypeEnum().toString());
    }

    private SkyIslandMapGeometry mapGeometry() {
        if (mapGeometry == null) {
            mapGeometry = getGameConfig().resolveMapGeometry();
        }
        return mapGeometry;
    }

    @Override
    protected void prepareArena() {
        boolean needsRoundReset = isEventRun();
        if (isFormalEventRun()) {
            needsRoundReset = plugin.getScheduleManager().hasNextRound(getGameTypeEnum());
        }
        if (needsRoundReset && eventSnapshot == null)
            eventSnapshot = SkyIslandArenaSnapshot.capture(mapGeometry());
    }

    @Override
    protected void startFormalPreparation() {

        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);

        assignTeamSpawnPoints();
        teleportAllPlayersToAssignedTeamSpawns();

        resetPlayerHealthFoodEffectLevelInventory();

        announceGamePreparation(
                message(SkyIslandMessages.START_PREPARATION),
                message(SkyIslandMessages.START_PREPARATION_TITLE),
                message(SkyIslandMessages.START_PREPARATION_SUBTITLE));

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
                offlinePlayers * settings().scoring().playerEliminationSurvival());

        for (UUID uuid : deathPlayer) {
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
            if (championshipTeam != null) {
                addTeamDeathPlayer(championshipTeam, false);
                logGame(
                        Level.INFO,
                        MessageConfig.codeText("sky-island.start-game-progress-1"),
                        MessageConfig.codeText(
                                "sky-island.start-game-progress-2",
                                playerManager.getPlayerName(uuid),
                                uuid));
            }
        }

        changeGameModelForAllGamePlayers(GameMode.SURVIVAL);

        resetPlayerHealthFoodEffectLevelInventory();

        giveItemToAllGamePlayers();

        startFinalCountdown(
                5,
                message(SkyIslandMessages.GAME_START_SOON_TITLE),
                message(SkyIslandMessages.GAME_START_TITLE),
                message(SkyIslandMessages.GAME_START_SUBTITLE),
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        if (settings().rules().glassCage()) {
            for (ChampionshipTeam championshipTeam : gameTeams) {
                for (Player player : championshipTeam.getOnlinePlayers()) {
                    if (!gamePlayers.contains(player.getUniqueId())) continue;
                    clearGlassCages(player);
                    break;
                }
            }
        }

        int duration = settings().durationSeconds();
        if (!roundClock()
                .start(
                        duration,
                        seconds -> {
                            border = settings().rules().boundary().at(seconds);
                            updateGameTimerBossBar(bossBarTitle(), seconds, duration);

                            if (seconds == 0) return;

                            announceUpcomingTimedEvent();

                            Integer spawnHappyGhastTime =
                                    settings().rules().spawnHappyGhastAtRemainingSeconds();
                            if (spawnHappyGhastTime != null && seconds == spawnHappyGhastTime) {
                                if (spawnTeamHappyGhasts() > 0) {
                                    sendMessageToAllGamePlayers(
                                            message(SkyIslandMessages.HAPPY_GHAST_SPAWNED));
                                    sendActionBarToAllGamePlayers(
                                            message(
                                                    SkyIslandMessages
                                                            .HAPPY_GHAST_SPAWNED_ACTION_BAR));
                                    playSoundToAllGamePlayers(Sound.BLOCK_BELL_USE, 1, 1.2F);
                                }
                            }

                            updateBorder();
                            if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
                            if (seconds
                                    == settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                sendMessageToAllGamePlayers(
                                        message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                                sendActionBarToAllGamePlayers(
                                        message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                            }

                            if (seconds
                                    <= settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                damageAllPlayers();
                            }
                        },
                        this::endGame)) return;

        scheduleEndIfOneTeamRemains();
    }

    private String bossBarTitle() {
        boolean drain = getTimer() <= settings().rules().disableHealthRegainAtRemainingSeconds();
        String template =
                border.remaining() > 0
                        ? (drain
                                ? SkyIslandMessages.BOSS_BAR_SHRINK_DRAIN
                                : SkyIslandMessages.BOSS_BAR_SHRINK)
                        : (drain ? SkyIslandMessages.BOSS_BAR_DRAIN : SkyIslandMessages.BOSS_BAR);
        return message(template)
                .replace("%time%", CoreMessages.bossBarTime(getTimer()))
                .replace("%shrink-time%", CoreMessages.bossBarTime(border.remaining()));
    }

    private void announceUpcomingTimedEvent() {
        var rules = settings().rules();
        Integer ghast = rules.spawnHappyGhastAtRemainingSeconds();
        if (ghast != null && warn(getTimer() - ghast, SkyIslandMessages.HAPPY_GHAST_COUNT_DOWN))
            return;
        if (!warn(border.untilNext(), SkyIslandMessages.BOARD_SHRINK_COUNT_DOWN))
            warn(
                    getTimer() - rules.disableHealthRegainAtRemainingSeconds(),
                    SkyIslandMessages.HEALTH_DRAIN_COUNT_DOWN);
    }

    private boolean warn(int seconds, String template) {
        if (seconds <= 0 || seconds > 10) return false;
        sendActionBarToAllGamePlayers(message(template).replace("%time%", String.valueOf(seconds)));
        return true;
    }

    private void updateBorder() {
        if (!border.enabled()) return;
        if (border.begins() || border.stops()) {
            String announcement =
                    message(
                            border.begins()
                                    ? SkyIslandMessages.BOARD_SHRINK
                                    : SkyIslandMessages.STOP_BOARD_SHRINK);
            sendMessageToAllGamePlayers(announcement);
            sendActionBarToAllGamePlayers(announcement);
            playSoundToAllGamePlayers(
                    border.begins() ? Sound.BLOCK_ANVIL_USE : Sound.BLOCK_BELL_USE, 1, 12F);
        }
        var bounds = border.bounds();
        Location center = mapGeometry().getBoundaryCenter();
        for (UUID uuid : List.copyOf(gamePlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !isGameplayParticipant(player)) continue;
            Location location = player.getLocation();
            double distance =
                    Math.hypot(center.getX() - location.getX(), center.getZ() - location.getZ());
            SkyIslandBorder.show(player, center, location, distance, bounds);
            ChampionshipPlayer participant = plugin.getPlayerManager().getPlayer(player);
            if (bounds.outside(distance, location.getY())) {
                player.damage(1);
                if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
                if (!isGameplayParticipant(player)) continue;
                participant.setRedScreen();
                participant.sendActionBar(message(SkyIslandMessages.OUT_OF_BORDER));
            } else participant.removeRedScreen();
        }
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        roundClock().cancel();

        mounts.clear();
        teamSpawnLocations.clear();

        if (isSettlementAllowed()) calculatePoints();

        beginPostGameSettlement();

        changeGameModelForAllGamePlayers(GameMode.ADVENTURE);

        resetPlayerHealthFoodEffectLevelInventory();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            message(SkyIslandMessages.GAME_END_TITLE),
                            message(SkyIslandMessages.GAME_END_SUBTITLE));
                });
    }

    protected void calculatePoints() {
        for (UUID uuid : gamePlayers) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, settings().scoring().survive());
            }
        }

        sendMessageToAllGamePlayers(getTeamPointsRank());
    }

    private void addTeamDeathPlayer(ChampionshipTeam championshipTeam, boolean addedPoints) {
        int eliminated = teamDeathPlayers.merge(championshipTeam, 1, Integer::sum);
        logGame(
                Level.INFO,
                MessageConfig.codeText("sky-island.add-team-death-player-1"),
                MessageConfig.codeText(
                        "sky-island.add-team-death-player-2",
                        championshipTeam.getName(),
                        eliminated));
        if (eliminated != getParticipatingTeamSize(championshipTeam)) return;
        sendMessageToAllGamePlayers(
                message(SkyIslandMessages.WHOLE_TEAM_WAS_KILLED)
                        .replace("%team%", championshipTeam.getColoredName()));
        killTeamHappyGhast(championshipTeam);
        if (addedPoints)
            addPointsToAllSurvivePlayers(settings().scoring().teamEliminationSurvival());
    }

    protected void addDeathPlayer(Player player) {
        addDeathPlayer(player.getUniqueId());
    }

    private synchronized void addDeathPlayer(UUID uuid) {
        if (!deathPlayer.add(uuid)) return;
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
        if (championshipTeam != null) {
            addTeamDeathPlayer(championshipTeam, true);
        }
        addPointsToAllSurvivePlayers(settings().scoring().playerEliminationSurvival());
        scheduleEndIfOneTeamRemains();
    }

    private int getParticipatingTeamSize(ChampionshipTeam team) {
        int participants = 0;
        for (UUID uuid : team.getMembers()) {
            if (gamePlayers.contains(uuid)) participants++;
        }
        return participants;
    }

    public int countSurvivingTeams() {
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
        laterInGame(
                1L,
                () -> {
                    lastTeamEndCheckScheduled = false;
                    if (countSurvivingTeams() <= 1) {
                        logGame(
                                Level.INFO,
                                MessageConfig.codeText(
                                        "sky-island.schedule-end-if-one-team-remains-1"),
                                MessageConfig.codeText(
                                        "sky-island.schedule-end-if-one-team-remains-2",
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
                        if (!recovery().beforeStart(event.getEntity())) {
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
            UUID happyGhastKiller = mounts.consumeHappyGhastKiller(player);
            if (happyGhastKiller != null) {
                assailantUuid = happyGhastKiller;
            }
        }

        addDeathPlayer(player);

        if (assailantUuid != null) {
            ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(player);
            ChampionshipTeam assailantTeam = plugin.getTeamManager().getTeamByPlayer(assailantUuid);

            if (playerTeam == null || assailantTeam == null) return;

            String message = message(SkyIslandMessages.KILL_PLAYER);

            if (entityDamageEvent != null) {
                EntityDamageEvent.DamageCause damageCause = entityDamageEvent.getCause();
                if (damageCause == EntityDamageEvent.DamageCause.VOID) {
                    message = message(SkyIslandMessages.KILL_PLAYER_BY_VOID);
                }
            }

            if (playerTeam.equals(assailantTeam)) {
                message = message(SkyIslandMessages.KILL_TEAM_PLAYER);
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

            addPlayerPoints(assailantUuid, settings().scoring().kill());
        } else {

            String message = message(SkyIslandMessages.PLAYER_DEATH);

            if (entityDamageEvent != null) {
                EntityDamageEvent.DamageCause damageCause = entityDamageEvent.getCause();
                if (damageCause == EntityDamageEvent.DamageCause.VOID) {
                    message = message(SkyIslandMessages.PLAYER_DEATH_BY_VOID);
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
                message(SkyIslandMessages.PLAYER_LEAVE)
                        .replace("%player%", CoreMessages.formatPlayerName(player)));
        addDeathPlayer(player);
    }

    @Override
    public void handlePlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            if (!recovery().beforeStart(player)) {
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

    public int getPlayerBorderDistance(Player player) {
        if (border == null) return 0;
        Location location = player.getLocation();
        Location center = mapGeometry().getBoundaryCenter();
        double distance =
                Math.hypot(center.getX() - location.getX(), center.getZ() - location.getZ());
        return (int) Math.abs(border.bounds().radius() - distance);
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
            List<Player> onlinePlayers =
                    team.getOnlinePlayers().stream()
                            .filter(p -> gamePlayers.contains(p.getUniqueId()))
                            .toList();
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

    private int spawnTeamHappyGhasts() {
        int spawned = 0;
        for (Map.Entry<ChampionshipTeam, Location> entry : teamSpawnLocations.entrySet()) {
            ChampionshipTeam team = entry.getKey();
            if (teamDeathPlayers.getOrDefault(team, 0) >= getParticipatingTeamSize(team)) {
                continue;
            }

            Location baseLocation = entry.getValue();
            World world = baseLocation.getWorld();
            if (world == null) {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-island.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-island.spawn-team-happy-ghasts-2", team.getName()));
                continue;
            }

            Material harness = team.coloredMaterial("HARNESS");
            if (harness == null) {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-island.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-island.spawn-team-happy-ghasts-4",
                                team.getName(),
                                team.getColorName()));
                continue;
            }

            if (!mounts.spawn(team, baseLocation, harness)) {
                logGame(
                        Level.WARNING,
                        MessageConfig.codeText("sky-island.spawn-team-happy-ghasts-1"),
                        MessageConfig.codeText(
                                "sky-island.spawn-team-happy-ghasts-3", team.getName()));
                continue;
            }

            logGame(
                    Level.INFO,
                    MessageConfig.codeText("sky-island.spawn-team-happy-ghasts-1"),
                    MessageConfig.codeText(
                            "sky-island.spawn-team-happy-ghasts-5",
                            team.getName(),
                            team.getColorName()));
            spawned++;
        }
        if (spawned > 0) eachGameTick(1L, mounts::tick);
        return spawned;
    }

    public int getKillPoints() {
        return settings().scoring().kill();
    }

    public boolean canRideTeamHappyGhast(Player player, HappyGhast happyGhast) {
        UUID playerId = player.getUniqueId();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || !gamePlayers.contains(playerId)
                || deathPlayer.contains(playerId)) {
            return false;
        }

        ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(playerId);
        return playerTeam != null && mounts.belongsTo(playerTeam, happyGhast);
    }

    private void killTeamHappyGhast(ChampionshipTeam team) {
        if (mounts.eliminate(team)) {
            logGame(
                    Level.INFO,
                    MessageConfig.codeText("sky-island.spawn-team-happy-ghasts-1"),
                    MessageConfig.codeText("sky-island.kill-team-happy-ghast-1", team.getName()));
        }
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
                            "Unable to clear sky island cage for " + player.getUniqueId(),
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
    public SkyIslandConfig getGameConfig() {
        return (SkyIslandConfig) gameConfig;
    }

    @Override
    public SkyIslandHandler getGameHandler() {
        return (SkyIslandHandler) gameHandler;
    }

    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }
}
