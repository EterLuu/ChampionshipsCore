package ink.ziip.championshipscore.games.skyisland.runtime;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockTypes;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SkyIslandMessages;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.skyisland.geometry.SkyIslandMapGeometry;
import ink.ziip.championshipscore.games.skyisland.mechanics.SkyIslandBoundaryRules;
import ink.ziip.championshipscore.games.skyisland.model.SkyIslandSettings;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.block.Chest;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.logging.Level;

public class SkyIslandArea extends BaseMultiTeamGameInstance {
    private final Set<UUID> eliminatedPlayers = new LinkedHashSet<>();
    private boolean startersConfirmed;
    private final Map<ChampionshipTeam, Location> teamSpawnLocations = new HashMap<>();
    private final SkyBlockleMounts mounts = new SkyBlockleMounts(this);

    SkyBlockleMounts mounts() {
        return mounts;
    }

    boolean eliminated(UUID uuid) {
        return eliminatedPlayers.contains(uuid);
    }

    private boolean lastTeamEndCheckScheduled;
    private SkyIslandBoundaryRules.Frame border;
    private SkyIslandMapGeometry mapGeometry;
    private SkyIslandArenaSnapshot eventSnapshot;

    @Override
    public void resetArea() {
        eliminatedPlayers.clear();
        startersConfirmed = false;
        teamSpawnLocations.clear();
        mounts.clear();

        border = null;
        lastTeamEndCheckScheduled = false;

        if (usesConsumableWorld()) {
            mapGeometry = null;
            return;
        }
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

    public SkyIslandArea(RuntimePlugin plugin, SkyIslandConfig config, boolean firstTime) {
        super(plugin, config.getGame(), new SkyIslandHandler(plugin), config);
        getGameHandler().setArea(this);
        config.setAreaName(config.getConfigName());
        if (firstTime) {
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
                            if (!loaded || plugin.getServer().getWorld(getWorldName()) == null)
                                return;
                            mapGeometry = getGameConfig().resolveMapGeometry();
                        });
    }

    @Override
    public void onWorldMounted() {
        mapGeometry = null;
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
        if (usesConsumableWorld()) return;
        boolean needsRoundReset = isEventRun();
        if (isFormalEventRun()) {
            needsRoundReset = plugin.getScheduleManager().hasNextRound(getGameTypeEnum());
        }
        if (needsRoundReset && eventSnapshot == null)
            eventSnapshot = SkyIslandArenaSnapshot.capture(mapGeometry());
    }

    @Override
    protected void startFormalPreparation() {

        setParticipantMode(GameMode.ADVENTURE);

        assignTeamSpawnPoints();
        teleportAllPlayersToAssignedTeamSpawns();

        resetParticipants();

        announceGamePreparation(message(SkyIslandMessages.START_PREPARATION));

        startGameProgress();
    }

    protected void startGameProgress() {
        setParticipantMode(GameMode.SURVIVAL);
        startFinalCountdown(
                5,
                message(SkyIslandMessages.GAME_START_SOON_TITLE),
                message(SkyIslandMessages.GAME_START_TITLE),
                message(SkyIslandMessages.GAME_START_SUBTITLE),
                this::beginGameProgress);
    }

    /**
     * T0 is the only attendance cutoff. Mark all absences before scoring any of them so absent
     * players cannot earn points from each other. No team elimination bonus is due before play.
     */
    private void beginGameProgress() {
        if (startersConfirmed || getGameStageEnum() != GameStageEnum.PROGRESS) return;
        startersConfirmed = true;
        for (UUID uuid : gamePlayers) {
            if (isGameplayParticipant(uuid)) continue;
            eliminatedPlayers.add(uuid);
            logGame(
                    Level.INFO,
                    MessageConfig.codeText("sky-island.start-game-progress-1"),
                    MessageConfig.codeText(
                            "sky-island.start-game-progress-2",
                            playerManager.getPlayerName(uuid),
                            uuid));
        }
        if (!eliminatedPlayers.isEmpty()) {
            awardSurvivors(
                    eliminatedPlayers.size() * settings().scoring().playerEliminationSurvival());
            for (ChampionshipTeam team : gameTeams) {
                if (!Collections.disjoint(team.getMembers(), eliminatedPlayers))
                    checkTeamElimination(team, false);
            }
        }
        if (settings().rules().glassCage())
            teamSpawnLocations.values().forEach(this::clearGlassCage);
        scheduleEndIfOneTeamRemains();
        if (!lastTeamEndCheckScheduled) startLiveRound();
    }

    void startLiveRound() {
        resetParticipants();
        equipStarters();

        int duration = settings().durationSeconds();
        roundClock()
                .start(
                        duration,
                        seconds -> {
                            border = settings().rules().boundary().at(seconds);
                            timerBar.show(bossBarTitle(), seconds, duration);

                            if (seconds == 0) return;

                            announceUpcomingTimedEvent();

                            Integer spawnHappyGhastTime =
                                    settings().rules().spawnHappyGhastAtRemainingSeconds();
                            if (spawnHappyGhastTime != null && seconds == spawnHappyGhastTime) {
                                if (spawnTeamHappyGhasts() > 0) {
                                    audience()
                                            .message(
                                                    message(SkyIslandMessages.HAPPY_GHAST_SPAWNED));
                                    audience()
                                            .actionBar(
                                                    message(
                                                            SkyIslandMessages
                                                                    .HAPPY_GHAST_SPAWNED_ACTION_BAR));
                                    audience().participantSound(Sound.BLOCK_BELL_USE, 1, 1.2F);
                                }
                            }

                            updateBorder();
                            if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
                            if (seconds
                                    == settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                audience().message(message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                                audience().actionBar(message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                                audience().participantSound(Sound.ENTITY_WITHER_SPAWN, 0.45F, 1.2F);
                            }

                            if (seconds
                                    <= settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                damageAllPlayers();
                            }
                        },
                        this::endGame);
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
        audience().actionBar(message(template).replace("%time%", String.valueOf(seconds)));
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
            audience().message(announcement);
            audience().actionBar(announcement);
            audience()
                    .participantSound(
                            border.begins() ? Sound.BLOCK_ANVIL_USE : Sound.BLOCK_BELL_USE,
                            1,
                            1.2F);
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
                String borderHint =
                        location.getY() > bounds.top()
                                ? MessageConfig.codeText("ux-p3.skyisland-border-high")
                                : location.getY() < bounds.bottom()
                                        ? MessageConfig.codeText("ux-p3.skyisland-border-low")
                                        : MessageConfig.codeText(
                                                "ux-p3.skyisland-border-horizontal");
                participant.sendActionBar(borderHint);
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

        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        finishGameSettlement(
                () -> {
                    audience().message(getTeamPointsRank());
                    announceGameEnd(
                            message(SkyIslandMessages.GAME_END_TITLE),
                            message(SkyIslandMessages.GAME_END_SUBTITLE));
                });
    }

    protected void calculatePoints() {
        awardSurvivors(settings().scoring().survive());
    }

    private boolean hasSurvivor(ChampionshipTeam team) {
        for (UUID id : team.getMembers()) {
            if (gamePlayers.contains(id) && !eliminated(id)) return true;
        }
        return false;
    }

    private void checkTeamElimination(ChampionshipTeam championshipTeam, boolean awardBonus) {
        if (hasSurvivor(championshipTeam)) return;
        logGame(
                Level.INFO,
                MessageConfig.codeText("sky-island.add-team-death-player-1"),
                MessageConfig.codeText(
                        "sky-island.add-team-death-player-2",
                        championshipTeam.getName(),
                        championshipTeam.getMembers().stream()
                                .filter(eliminatedPlayers::contains)
                                .count()));
        audience()
                .message(
                        message(SkyIslandMessages.WHOLE_TEAM_WAS_KILLED)
                                .replace("%team%", championshipTeam.getColoredName()));
        killTeamHappyGhast(championshipTeam);
        if (awardBonus) awardSurvivors(settings().scoring().teamEliminationSurvival());
    }

    protected void addDeathPlayer(Player player) {
        addDeathPlayer(player.getUniqueId());
    }

    private synchronized void addDeathPlayer(UUID uuid) {
        if (!startersConfirmed || !eliminatedPlayers.add(uuid)) return;
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(uuid);
        if (championshipTeam != null) {
            checkTeamElimination(championshipTeam, true);
        }
        awardSurvivors(settings().scoring().playerEliminationSurvival());
        scheduleEndIfOneTeamRemains();
    }

    public int countSurvivingTeams() {
        return (int) gameTeams.stream().filter(this::hasSurvivor).count();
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

    private void awardSurvivors(int points) {
        if (!startersConfirmed || points == 0) return;
        for (UUID uuid : gamePlayers) {
            if (!eliminated(uuid)) {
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

        if (eliminated(player.getUniqueId())) return;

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
                        message.replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                                .replace(
                                        "%killer%",
                                        CoreMessages.formatPlayerName(plugin, assailantUuid));
                audience().message(message);
                return;
            }

            message =
                    message.replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                            .replace(
                                    "%killer%",
                                    CoreMessages.formatPlayerName(plugin, assailantUuid));

            audience().message(message);

            addPlayerPoints(assailantUuid, settings().scoring().kill());
            Player killerPlayer = Bukkit.getPlayer(assailantUuid);
            if (killerPlayer != null && killerPlayer.isOnline()) {
                killerPlayer.playSound(
                        killerPlayer.getLocation(),
                        Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                        0.85F,
                        1.3F);
            }
        } else {

            String message = message(SkyIslandMessages.PLAYER_DEATH);

            if (entityDamageEvent != null) {
                EntityDamageEvent.DamageCause damageCause = entityDamageEvent.getCause();
                if (damageCause == EntityDamageEvent.DamageCause.VOID) {
                    message = message(SkyIslandMessages.PLAYER_DEATH_BY_VOID);
                }
            }

            message = message.replace("%player%", CoreMessages.formatPlayerName(plugin, player));
            audience().message(message);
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

        if (eliminated(player.getUniqueId())) return;

        audience()
                .message(
                        message(SkyIslandMessages.PLAYER_LEAVE)
                                .replace(
                                        "%player%", CoreMessages.formatPlayerName(plugin, player)));
        addDeathPlayer(player);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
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
                && !eliminated(player.getUniqueId())) {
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
        return (int) gamePlayers.stream().filter(id -> !eliminated(id)).count();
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
            if (!hasSurvivor(team)) {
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
                || eliminated(playerId)) {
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

            if (player == null || eliminated(uuid) || !isGameplayParticipant(player)) continue;
            player.setFoodLevel(Math.max(0, player.getFoodLevel() - 1));
        }
    }

    void clearGlassCage(Location spawn) {
        com.sk89q.worldedit.world.World world = BukkitAdapter.adapt(spawn.getWorld());

        try (EditSession editSession = WorldEdit.getInstance().newEditSession(world)) {
            int radius = 5;
            BlockVector3 pos1 =
                    BukkitAdapter.asBlockVector(spawn.clone().add(-radius, -radius, -radius));
            BlockVector3 pos2 =
                    BukkitAdapter.asBlockVector(spawn.clone().add(radius, radius, radius));

            Region region = new CuboidRegion(pos1, pos2);
            Set<BaseBlock> baseBlocks = new HashSet<>();
            baseBlocks.add(
                    new BaseBlock(BukkitAdapter.asBlockState(new ItemStack(Material.GLASS))));
            editSession.replaceBlocks(region, baseBlocks, BlockTypes.AIR);
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            "Unable to clear sky island cage at " + spawn,
                            failure);
        }
    }

    private void equipStarters() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !eliminated(uuid) && isGameplayParticipant(player)) {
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

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        return getGameConfig().roundPreloadLocations();
    }
}
