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
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SkyIslandMessages;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.skyisland.geometry.SkyIslandMapGeometry;
import ink.ziip.championshipscore.games.skyisland.mechanics.SkyIslandBoundaryRules;
import ink.ziip.championshipscore.games.skyisland.model.SkyIslandSettings;
import ink.ziip.championshipscore.games.skyisland.presentation.SkyIslandSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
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
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

public class SkyIslandSession extends MultiTeamMatchSession<SkyIslandConfig> {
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
    public void resetArena() {
        eliminatedPlayers.clear();
        startersConfirmed = false;
        teamSpawnLocations.clear();
        mounts.clear();

        border = null;
        borderWarnings.clear();
        lastTeamEndCheckScheduled = false;

        if (slot.usesConsumableWorld()) {
            mapGeometry = null;
            return;
        }
        if (slot.isRoundTransitionPending()) {
            if (eventSnapshot == null)
                throw new IllegalStateException("Missing sky island event arena snapshot");
            try {
                eventSnapshot.restore();
            } finally {
                closeEventSnapshot();
            }

        } else {
            closeEventSnapshot();
            slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
        }
    }

    private void closeEventSnapshot() {
        if (eventSnapshot != null) eventSnapshot.close();
        eventSnapshot = null;
    }

    @Override
    protected void onClose() {
        closeEventSnapshot();
        mounts.clear();
    }

    @Override
    public Location spectatorSpawn() {
        return mapGeometry().getSpectatorSpawn();
    }

    public SkyIslandSession(SessionContext<SkyIslandConfig> request) {
        super(request);
    }

    @Override
    protected void onOpen() {
        var bindings = new SkyIslandEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.LOW, bindings::handleRoutedPlayerMoveLow);
    }

    private SkyIslandSettings matchSettings;

    private SkyIslandSettings settings() {
        if (matchSettings == null) matchSettings = SkyIslandSettings.from(config);
        return matchSettings;
    }

    String message(String template) {
        return template.replace("%game%", slot.getGameTypeEnum().toString());
    }

    private SkyIslandMapGeometry mapGeometry() {
        if (mapGeometry == null) {
            mapGeometry = config.resolveMapGeometry();
        }
        return mapGeometry;
    }

    @Override
    public void prepareArena() {
        if (slot.usesConsumableWorld()) return;
        boolean needsRoundReset = slot.isEventRun();
        if (slot.isFormalEventRun()) {
            needsRoundReset = plugin.getScheduleManager().hasNextRound(slot.getGameTypeEnum());
        }
        if (needsRoundReset && eventSnapshot == null)
            eventSnapshot = SkyIslandArenaSnapshot.capture(mapGeometry());
    }

    @Override
    public void prepareBout(int index) {

        recovery.setMode(GameMode.ADVENTURE);

        assignTeamSpawnPoints();
        teleportAllPlayersToAssignedTeamSpawns();

        recovery.resetParticipants();

        audience.preparation(message(SkyIslandMessages.START_PREPARATION));

        startGameProgress();
    }

    protected void startGameProgress() {
        recovery.setMode(GameMode.SURVIVAL);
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
        if (startersConfirmed || stage() != GameStageEnum.PROGRESS) return;
        startersConfirmed = true;
        for (UUID uuid : participants()) {
            if (isGameplayParticipant(uuid)) continue;
            eliminatedPlayers.add(uuid);
            slot.log(
                    Level.INFO,
                    MessageConfig.logText("logs.games.common.sky-island.player-tag"),
                    MessageConfig.logText(
                            "logs.games.common.sky-island.offline-elimination",
                            plugin.getPlayerManager().getPlayerName(uuid),
                            uuid));
        }
        if (!eliminatedPlayers.isEmpty()) {
            awardSurvivors(
                    eliminatedPlayers.size() * settings().scoring().playerEliminationSurvival());
            for (ChampionshipTeam team : teams()) {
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
        recovery.resetParticipants();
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
                                    audience.message(
                                            message(SkyIslandMessages.HAPPY_GHAST_SPAWNED));
                                    audience.actionBar(
                                            message(
                                                    SkyIslandMessages
                                                            .HAPPY_GHAST_SPAWNED_ACTION_BAR));
                                    audience.participantSound(Sound.BLOCK_BELL_USE, 1, 1.2F);
                                }
                            }

                            updateBorder();
                            if (stage() != GameStageEnum.PROGRESS) return;
                            if (seconds
                                    == settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                audience.message(message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                                audience.actionBar(message(SkyIslandMessages.DEDUCT_FOOD_LEVEL));
                                audience.participantSound(Sound.ENTITY_WITHER_SPAWN, 0.45F, 1.2F);
                            }

                            if (seconds
                                    <= settings().rules().disableHealthRegainAtRemainingSeconds()) {
                                damageAllPlayers();
                            }
                        },
                        this::finishBout);
    }

    private String bossBarTitle() {
        boolean drain =
                remainingSeconds() <= settings().rules().disableHealthRegainAtRemainingSeconds();
        String template =
                border.remaining() > 0
                        ? (drain
                                ? SkyIslandMessages.BOSS_BAR_SHRINK_DRAIN
                                : SkyIslandMessages.BOSS_BAR_SHRINK)
                        : (drain ? SkyIslandMessages.BOSS_BAR_DRAIN : SkyIslandMessages.BOSS_BAR);
        return message(template)
                .replace("%time%", CoreMessages.bossBarTime(remainingSeconds()))
                .replace("%shrink-time%", CoreMessages.bossBarTime(border.remaining()));
    }

    private void announceUpcomingTimedEvent() {
        var rules = settings().rules();
        Integer ghast = rules.spawnHappyGhastAtRemainingSeconds();
        if (ghast != null
                && warn(remainingSeconds() - ghast, SkyIslandMessages.HAPPY_GHAST_COUNT_DOWN))
            return;
        if (!warn(border.untilNext(), SkyIslandMessages.BOARD_SHRINK_COUNT_DOWN))
            warn(
                    remainingSeconds() - rules.disableHealthRegainAtRemainingSeconds(),
                    SkyIslandMessages.HEALTH_DRAIN_COUNT_DOWN);
    }

    private boolean warn(int seconds, String template) {
        if (seconds <= 0 || seconds > 10) return false;
        audience.actionBar(message(template).replace("%time%", String.valueOf(seconds)));
        return true;
    }

    private final Map<UUID, Long> borderWarnings = new HashMap<>();

    void warnNearBorder(Player player, Location location) {
        if (stage() != GameStageEnum.PROGRESS
                || border == null
                || location == null
                || (border.remaining() <= 0 && (border.untilNext() <= 0 || border.untilNext() > 10))
                || !isGameplayParticipant(player)) return;
        UUID id = player.getUniqueId();
        long now = System.nanoTime() / 1_000_000L;
        if (now < borderWarnings.getOrDefault(id, Long.MIN_VALUE)) return;
        var bounds = border.bounds();
        var center = mapGeometry().getBoundaryCenter();
        double distance =
                Math.hypot(center.getX() - location.getX(), center.getZ() - location.getZ());
        if (Math.min(
                        Math.abs(bounds.radius() - distance),
                        Math.min(
                                Math.abs(bounds.top() - location.getY()),
                                Math.abs(location.getY() - bounds.bottom())))
                > 5) return;
        borderWarnings.put(id, now + 4000);
        CoreMessages.pushToast(
                player,
                "border",
                LegacyText.component(
                        MessageConfig.codeText("games.common.sky-island.border-near")));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, .18f, 1.16f);
    }

    private void updateBorder() {
        if (!border.enabled()) return;
        if (border.begins() || border.stops()) {
            String announcement =
                    message(
                            border.begins()
                                    ? SkyIslandMessages.BOARD_SHRINK
                                    : SkyIslandMessages.STOP_BOARD_SHRINK);
            audience.message(announcement);
            audience.actionBar(announcement);
            audience.participantSound(
                    border.begins() ? Sound.BLOCK_ANVIL_USE : Sound.BLOCK_BELL_USE, 1, 1.2F);
        }
        var bounds = border.bounds();
        Location center = mapGeometry().getBoundaryCenter();
        for (UUID uuid : List.copyOf(participants())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !isGameplayParticipant(player)) continue;
            Location location = player.getLocation();
            double distance =
                    Math.hypot(center.getX() - location.getX(), center.getZ() - location.getZ());
            SkyIslandBorder.show(player, center, location, distance, bounds);
            ChampionshipPlayer participant = plugin.getPlayerManager().getPlayer(player);
            if (bounds.outside(distance, location.getY())) {
                player.damage(1);
                if (stage() != GameStageEnum.PROGRESS) return;
                if (!isGameplayParticipant(player)) continue;
                participant.setRedScreen();
                String borderHint =
                        location.getY() > bounds.top()
                                ? MessageConfig.codeText("games.common.sky-island.border-high")
                                : location.getY() < bounds.bottom()
                                        ? MessageConfig.codeText(
                                                "games.common.sky-island.border-low")
                                        : MessageConfig.codeText(
                                                "games.common.sky-island.border-horizontal");
                participant.sendActionBar(borderHint);
            } else participant.removeRedScreen();
        }
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;
        roundClock().cancel();

        mounts.clear();
        teamSpawnLocations.clear();

        calculatePoints();
    }

    @Override
    protected void publishResult() {
        audience.message(slot.getTeamPointsRank());
        audience.end(
                message(SkyIslandMessages.GAME_END_TITLE),
                message(SkyIslandMessages.GAME_END_SUBTITLE));
    }

    protected void calculatePoints() {
        awardSurvivors(settings().scoring().survive());
    }

    private boolean hasSurvivor(ChampionshipTeam team) {
        for (UUID id : team.getMembers()) {
            if (contains(id) && !eliminated(id)) return true;
        }
        return false;
    }

    private void checkTeamElimination(ChampionshipTeam championshipTeam, boolean awardBonus) {
        if (hasSurvivor(championshipTeam)) return;
        slot.log(
                Level.INFO,
                MessageConfig.logText("logs.games.common.sky-island.elimination-tag"),
                MessageConfig.logText(
                        "logs.games.common.sky-island.team-eliminations",
                        championshipTeam.getName(),
                        championshipTeam.getMembers().stream()
                                .filter(eliminatedPlayers::contains)
                                .count()));
        audience.message(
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
        return (int) teams().stream().filter(this::hasSurvivor).count();
    }

    /**
     * Defers the terminal check until the current death/quit event has finished awarding kill
     * points and broadcasting its death message. Multiple eliminations in the same tick share one
     * recheck.
     */
    private void scheduleEndIfOneTeamRemains() {
        if (stage() != GameStageEnum.PROGRESS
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
                        slot.log(
                                Level.INFO,
                                MessageConfig.logText("logs.games.common.sky-island.end-tag"),
                                MessageConfig.logText(
                                        "logs.games.common.sky-island.early-settlement",
                                        countSurvivingTeams()));
                        finishBout();
                    }
                });
    }

    private void awardSurvivors(int points) {
        if (!startersConfirmed || points == 0) return;
        for (UUID uuid : participants()) {
            if (!eliminated(uuid)) {
                addPlayerPoints(uuid, points);
            }
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PREPARATION || stage() == GameStageEnum.COUNTDOWN) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setDroppedExp(0);
            slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
            return;
        }

        slot.scheduleParticipantRespawn(player, () -> landEliminated(player));

        if (stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (eliminated(player.getUniqueId())) return;

        addDeathPlayer(player);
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

        // Armor, cancellation and later damage modifiers can all prevent an
        // apparently lethal explosion. Credit it only on a confirmed death.
        boolean creeperKill = false;
        if (entityDamageEvent instanceof org.bukkit.event.entity.EntityDamageByEntityEvent hit
                && hit.getDamager() instanceof org.bukkit.entity.Creeper creeper) {
            Player owner = Bukkit.getPlayer(creeper.getName());
            if (owner != null && isGameplayParticipant(owner)) {
                assailantUuid = owner.getUniqueId();
                creeperKill = true;
            }
        }
        if (assailantUuid != null && isGameplayParticipant(assailantUuid)) {
            ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(player);
            ChampionshipTeam assailantTeam = plugin.getTeamManager().getTeamByPlayer(assailantUuid);

            if (playerTeam == null || assailantTeam == null) return;

            String message =
                    message(
                            creeperKill
                                    ? SkyIslandMessages.KILL_PLAYER_BY_CREEPER
                                    : SkyIslandMessages.KILL_PLAYER);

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
                audience.message(message);
                return;
            }

            message =
                    message.replace("%player%", CoreMessages.formatPlayerName(plugin, player))
                            .replace(
                                    "%killer%",
                                    CoreMessages.formatPlayerName(plugin, assailantUuid));

            audience.message(message);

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
            audience.message(message);
        }
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (eliminated(player.getUniqueId())) return;

        audience.message(
                message(SkyIslandMessages.PLAYER_LEAVE)
                        .replace("%player%", CoreMessages.formatPlayerName(plugin, player)));
        addDeathPlayer(player);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PREPARATION) {
            if (!recovery.beforeStart(player)) {
                teleportPlayerToAssignedTeamSpawn(player);
                player.setGameMode(GameMode.ADVENTURE);
            }
            return;
        }

        if ((stage() == GameStageEnum.COUNTDOWN || stage() == GameStageEnum.PROGRESS)
                && !eliminated(player.getUniqueId())) {
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
            Location spawn = team == null ? null : teamSpawnLocations.get(team);
            if (spawn != null) {
                player.teleport(spawn);
                player.setGameMode(GameMode.SURVIVAL);
                return;
            }
        }
        if (stage() == GameStageEnum.END) {
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        landEliminated(player);
    }

    void landEliminated(Player player) {
        if (stage() != GameStageEnum.PROGRESS
                || !slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player))
            return;
        // A boundary elimination or combat logout need not trigger vanilla drops.
        // Remove the old kit before the spectator manager takes its snapshot.
        player.getInventory().clear();
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, slot, spectatorSpawn());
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
        if (player == null || !contains(player.getUniqueId())) {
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
        return (int) participants().stream().filter(id -> !eliminated(id)).count();
    }

    private void assignTeamSpawnPoints() {
        var points = new java.util.LinkedHashMap<org.bukkit.util.Vector, Location>();
        for (var point : mapGeometry().getTeamSpawns()) {
            var at = LocationConfig.readLocation(point);
            if (at != null) points.putIfAbsent(at.toVector(), at);
        }
        var spawns = new ArrayList<>(points.values());
        var order = new ArrayList<>(teams());
        Collections.shuffle(order);
        if (spawns.size() < order.size())
            plugin.getLogger()
                    .warning(
                            "Sharing islands game="
                                    + slot.getGameTypeEnum().name()
                                    + " map="
                                    + config.getConfigName()
                                    + " teams="
                                    + order.size()
                                    + " team-spawn-points="
                                    + spawns.size());
        if (spawns.isEmpty())
            spawns.add(
                    java.util.Objects.requireNonNull(
                            spectatorSpawn(), "Missing island and spectator spawns"));
        int next = 0;
        for (ChampionshipTeam championshipTeam : order) {
            Location location = spawns.get(next++ % spawns.size());
            // Record the raw spawn point (without player offsets) so the team's
            // happy ghast can be spawned exactly here later in the game.
            teamSpawnLocations.put(championshipTeam, location.clone());
        }
    }

    private void teleportAllPlayersToAssignedTeamSpawns() {
        for (ChampionshipTeam team : teams()) {
            Location location = teamSpawnLocations.get(team);
            if (location == null) continue;
            List<Player> onlinePlayers =
                    team.getOnlinePlayers().stream()
                            .filter(p -> contains(p.getUniqueId()))
                            .toList();
            for (int i = 0; i < onlinePlayers.size(); i++) {
                Player player = onlinePlayers.get(i);
                player.teleport(teamSpawn(location, i));
            }
        }
    }

    static Location teamSpawn(Location center, int index) {
        int dx = index % 2 == 0 ? -1 : 1;
        int dz = index < 2 ? -1 : 1;
        Location diagonal = center.clone().add(dx, 0, dz);
        // Some islands have a cross-shaped canopy. An unsupported corner drops
        // the player into a fenced recess before the countdown has finished.
        if (supportedSpawn(diagonal)) return diagonal;
        Location side = dx == dz ? center.clone().add(dx, 0, 0) : center.clone().add(0, 0, dz);
        return supportedSpawn(side) ? side : center.clone();
    }

    private static boolean supportedSpawn(Location point) {
        var feet = point.getBlock();
        return !feet.getRelative(0, -1, 0).isPassable()
                && feet.isPassable()
                && feet.getRelative(0, 1, 0).isPassable();
    }

    public void teleportPlayerToAssignedTeamSpawn(@NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        Location assigned = team == null ? null : teamSpawnLocations.get(team);
        Location fallback = assigned == null ? spectatorSpawn() : assigned;
        player.teleport(slot.getPreparationTeleportLocation(fallback));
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
                slot.log(
                        Level.WARNING,
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.entity-tag"),
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.missing-world",
                                team.getName()));
                continue;
            }

            Material harness = team.coloredMaterial("HARNESS");
            if (harness == null) {
                slot.log(
                        Level.WARNING,
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.entity-tag"),
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.missing-harness",
                                team.getName(),
                                team.getColorName()));
                continue;
            }

            if (!mounts.spawn(team, baseLocation, harness)) {
                slot.log(
                        Level.WARNING,
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.entity-tag"),
                        MessageConfig.logText(
                                "logs.games.common.sky-island.happy-ghast.spawn-cancelled",
                                team.getName()));
                continue;
            }

            slot.log(
                    Level.INFO,
                    MessageConfig.logText("logs.games.common.sky-island.happy-ghast.entity-tag"),
                    MessageConfig.logText(
                            "logs.games.common.sky-island.happy-ghast.spawned",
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
        if (stage() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
                || eliminated(playerId)) {
            return false;
        }

        ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(playerId);
        return playerTeam != null && mounts.belongsTo(playerTeam, happyGhast);
    }

    private void killTeamHappyGhast(ChampionshipTeam team) {
        if (mounts.eliminate(team)) {
            slot.log(
                    Level.INFO,
                    MessageConfig.logText("logs.games.common.sky-island.happy-ghast.entity-tag"),
                    MessageConfig.logText(
                            "logs.games.common.sky-island.happy-ghast.team-eliminated",
                            team.getName()));
        }
    }

    private void damageAllPlayers() {
        var order = new ArrayList<>(participants());
        Collections.shuffle(order);

        for (UUID uuid : order) {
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
        for (UUID uuid : participants()) {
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
    public Collection<Location> preloadLocations() {
        return config.roundPreloadLocations();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        SkyIslandSidebar.contribute(this, sidebar);
    }
}
