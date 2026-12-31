package ink.ziip.championshipscore.games.tntrun.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.TNTRunMessages;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.games.tntrun.geometry.TNTRunRainPattern;
import ink.ziip.championshipscore.games.tntrun.presentation.TNTRunSidebar;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public class TNTRunSession extends MultiTeamMatchSession<TNTRunConfig> {
    private static final int EVENT_WARNING_SECONDS = 10;
    private static final int ELYTRA_REMOVAL_SECONDS = 60;
    private static final int ELYTRA_WARNING_SECONDS = 30;

    /** Seconds left on the clock when each rain starts, in the order they happen. */
    private static final int[] TNT_RAIN_START_TIMES = {135, 90, 50, 20};

    /** Before the start, a player this far below their spawn has left the top floor. */
    private static final int TOP_FLOOR_DROP = 4;

    @Getter private final Map<UUID, Location> playerSpawnLocations = new ConcurrentHashMap<>();
    private Map<UUID, Integer> playerArenas = Map.of();
    @Getter private final List<UUID> deathPlayer = new CopyOnWriteArrayList<>();
    private TNTRunFloorTracker floorTracker;
    private TNTRunRain rain;
    private final Set<UUID> nonStarters = new HashSet<>();
    private int terrainGeneration;
    private int roundSeconds;
    private boolean endCheckScheduled;

    private List<ConfiguredLocation> selectedSpawnPoints() {
        List<ConfiguredLocation> configured = config.getPlayerSpawnPoints();
        if (configured == null || configured.isEmpty()) return List.of();
        return activeSubArenas.stream().flatMap(i -> config.spawnAnchors(i).stream()).toList();
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> locations = new ArrayList<>();
        List<ConfiguredLocation> configured = selectedSpawnPoints();
        if (configured != null) {
            for (var raw : configured) {
                Location location = LocationConfig.readLocation(raw);
                if (location != null) locations.add(location);
            }
        }
        World world = Bukkit.getWorld(slot.getWorldName());
        List<BoundingBox> boxes = config.getCopyBoxes();
        if (world != null && !boxes.isEmpty()) {
            // The base preloader owns and releases these tickets, including its edge margin.
            for (int index : activeSubArenas) {
                BoundingBox box = boxes.get(index);
                int minX = (int) Math.floor(box.getMinX()) >> 4;
                int maxX = (int) Math.floor(Math.nextDown(box.getMaxX())) >> 4;
                int minZ = (int) Math.floor(box.getMinZ()) >> 4;
                int maxZ = (int) Math.floor(Math.nextDown(box.getMaxZ())) >> 4;
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        locations.add(new Location(world, x * 16 + 8, box.getMinY(), z * 16 + 8));
                    }
                }
            }
        }
        return locations;
    }

    @Override
    public void resetArena() {
        cancelTerrainTasks();
        playerSpawnLocations.clear();
        playerArenas = Map.of();
        deathPlayer.clear();
        nonStarters.clear();
        endCheckScheduled = false;

        if (slot.usesConsumableWorld()) return;
        // Only unmigrated arenas need an in-place reset.
        World world = Bukkit.getWorld(slot.getWorldName());
        File schematic = new File(config.mapSchematicsDir(), "arena.schem");
        if (world == null || !schematic.isFile() || config.getCopies() < 1) {
            throw new IllegalStateException(
                    MessageConfig.logText("logs.games.TNTRun.session.reset-prerequisites-missing"));
        }
        try {
            ArenaPreparer.restoreCopies(
                    plugin, world, schematic, config.getCopyGrid(), config.getCopies());
        } catch (Exception exception) {
            throw new IllegalStateException(
                    MessageConfig.logText(
                            "logs.games.TNTRun.session.reset-failed", exception.getMessage()),
                    exception);
        }
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        return false;
    }

    @Override
    public Location spectatorSpawn() {
        Location configuredSpectatorSpawn = config.getSpectatorSpawnPoint();
        if (configuredSpectatorSpawn != null && configuredSpectatorSpawn.getWorld() != null)
            return configuredSpectatorSpawn;

        List<Location> validSpawns = new ArrayList<>();
        List<ConfiguredLocation> configuredSpawns = selectedSpawnPoints();
        if (configuredSpawns != null) {
            for (var configuredSpawn : configuredSpawns) {
                try {
                    Location location = LocationConfig.readLocation(configuredSpawn);
                    if (location != null && location.getWorld() != null) validSpawns.add(location);
                } catch (RuntimeException ignored) {
                    // A malformed entry must not prevent the remaining entries or safe fallbacks
                    // from working.
                }
            }
        }
        if (!validSpawns.isEmpty())
            return validSpawns.get(ThreadLocalRandom.current().nextInt(validSpawns.size()));

        World arenaWorld = Bukkit.getWorld(slot.getWorldName());
        if (arenaWorld != null) return arenaWorld.getSpawnLocation();

        if (CCConfig.lobbyLocation() != null && CCConfig.lobbyLocation().getWorld() != null)
            return CCConfig.lobbyLocation();

        throw new IllegalStateException(
                "TNTRun has no valid spectator spawn for map " + config.getConfigName());
    }

    @Override
    public void prepareBout(int bout) {

        recovery.setMode(GameMode.ADVENTURE);

        assignSpawns();
        for (UUID uuid : playerSpawnLocations.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && isGameplayParticipant(player)) {
                player.teleport(playerSpawnLocations.get(uuid).clone());
            }
        }

        recovery.setMode(GameMode.ADVENTURE);

        recovery.resetParticipants();

        giveElytraToAllPlayers();

        audience.preparation(TNTRunMessages.TNT_RUN_START_PREPARATION);

        startGameProgress();
    }

    public void startGameProgress() {
        startFinalCountdown(
                5,
                TNTRunMessages.TNT_RUN_START_PREPARATION_TITLE,
                TNTRunMessages.TNT_RUN_GAME_START_TITLE,
                TNTRunMessages.TNT_RUN_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        int offlinePlayers = 0;
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                deathPlayer.add(uuid);
                nonStarters.add(uuid);
                offlinePlayers++;
                slot.log(
                        Level.INFO,
                        MessageConfig.logText("logs.games.TNTRun.session.player-tag"),
                        MessageConfig.logText(
                                "logs.games.TNTRun.session.offline-elimination",
                                plugin.getPlayerManager() != null
                                        ? plugin.getPlayerManager().getPlayerName(uuid)
                                        : uuid.toString(),
                                uuid));
            }
        }
        if (offlinePlayers > 0)
            addPointsToAllSurvivePlayers(
                    offlinePlayers * config.games().tntRun().scoring().survivalStep());
        returnStrays();
        int duration = config.getTimer();
        roundSeconds = duration;
        if (!roundClock()
                .start(
                        duration,
                        seconds -> {
                            timerBar.show(tntRunBossBarTitle(), seconds, duration);

                            int tntRainWarning = tntRainWarningSeconds();
                            String tntBar = null;
                            if (tntRainWarning == 3) {
                                audience.toast(
                                        "rain",
                                        LegacyText.component(
                                                MessageConfig.codeText("games.TNTRun.rain-soon")));
                                playCue(() -> Sound.BLOCK_NOTE_BLOCK_BELL, .22f, 1.16f, true);
                            }

                            if (isTntRainStart(seconds)) {
                                tntBar = TNTRunMessages.TNT_RUN_TNT_RAIN;
                                startTntRain();
                            }

                            String elytraBar =
                                    duration >= ELYTRA_REMOVAL_SECONDS
                                            ? updateElytraRemoval(duration - seconds)
                                            : null;
                            if (tntBar != null && elytraBar != null) {
                                audience.actionBar(tntBar + " <muted>| " + elytraBar);
                            } else if (tntBar != null) {
                                audience.actionBar(tntBar);
                            } else if (elytraBar != null) {
                                audience.actionBar(elytraBar);
                            }
                        },
                        this::finishBout)) return;

        startFloorTracking();
    }

    /** Everyone starts from the top floor, even if the countdown ended while they were falling. */
    private void returnStrays() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null
                    || deathPlayer.contains(uuid)
                    || !playerSpawnLocations.containsKey(uuid)
                    || !isGameplayParticipant(player)) continue;
            if (player.isGliding() || leftTopFloor(player) || !hasFloorBelow(player.getLocation()))
                returnToSpawn(player);
        }
    }

    boolean leftTopFloor(Player player) {
        Location spawn = playerSpawnLocations.get(player.getUniqueId());
        return spawn != null && player.getLocation().getY() < spawn.getY() - TOP_FLOOR_DROP;
    }

    /** A jump stays above its floor, while stepping off the edge leaves nothing underneath. */
    private boolean hasFloorBelow(Location location) {
        Location probe = location.clone();
        // Each probe already covers the feet and the block below them.
        for (int depth = 0; depth <= TOP_FLOOR_DROP; depth += 2) {
            if (getBlockUnderLocation(probe, .3) != null) return true;
            probe.subtract(0, 2, 0);
        }
        return false;
    }

    void returnToSpawn(Player player) {
        if (player.isGliding()) player.setGliding(false);
        teleportPlayerToSpawnPoint(player);
        player.setFallDistance(0f);
    }

    private void startFloorTracking() {
        long generation = slot.captureGameGeneration();
        int terrain = terrainGeneration;
        if (floorTracker != null) floorTracker.close();
        final List<UUID> participants = List.copyOf(participants());
        floorTracker =
                new TNTRunFloorTracker(
                        plugin,
                        () ->
                                participants.stream()
                                        .map(Bukkit::getPlayer)
                                        .filter(Objects::nonNull)
                                        .toList(),
                        player ->
                                !deathPlayer.contains(player.getUniqueId())
                                        && isGameplayParticipant(player),
                        this::inside,
                        () -> isCurrentProgress(generation, terrain));
        floorTracker.start(config.getFloorGraceTicks());
    }

    private boolean isCurrentProgress(long generation, int terrain) {
        return generation == slot.captureGameGeneration()
                && terrain == terrainGeneration
                && current()
                && stage() == GameStageEnum.PROGRESS;
    }

    private String updateElytraRemoval(int elapsedSeconds) {
        int remaining = ELYTRA_REMOVAL_SECONDS - elapsedSeconds;
        if (remaining == ELYTRA_WARNING_SECONDS) {
            String warning =
                    TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_WARNING.replace(
                            "%time%", String.valueOf(remaining));
            audience.message(warning);
            playCue(() -> Sound.BLOCK_NOTE_BLOCK_PLING, 0.35F, 1.1F);
            return null;
        } else if (remaining > 0 && remaining <= EVENT_WARNING_SECONDS) {
            if (remaining <= SoundCueProfile.COUNTDOWN_BEEPS) audience.timerNote();
            return TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_COUNT_DOWN.replace(
                    "%time%", String.valueOf(remaining));
        } else if (remaining == 0) {
            for (UUID uuid : participants()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player == null || deathPlayer.contains(uuid) || !isGameplayParticipant(player))
                    continue;
                removeElytra(player.getInventory());
                Inventory crafting = player.getOpenInventory().getTopInventory();
                if (crafting instanceof CraftingInventory) removeElytra(crafting);
                if (player.getItemOnCursor().getType() == Material.ELYTRA) {
                    player.setItemOnCursor(null);
                }
                if (player.isGliding()) player.setGliding(false);
            }
            playCue(() -> Sound.ENTITY_ITEM_BREAK, 0.4F, 0.9F);
            return TNTRunMessages.TNT_RUN_ELYTRA_REMOVED;
        }
        return null;
    }

    private void playCue(
            java.util.function.Supplier<Sound> soundSupplier, float volume, float pitch) {
        playCue(soundSupplier, volume, pitch, false);
    }

    private void playCue(
            java.util.function.Supplier<Sound> soundSupplier,
            float volume,
            float pitch,
            boolean arena) {
        try {
            Sound sound = soundSupplier.get();
            if (sound == null) return;
            if (arena) audience.arenaSound(sound, volume, pitch, .16f);
            else audience.participantSound(sound, volume, pitch);
        } catch (LinkageError | RuntimeException ignored) {
            // Headless unit test harnesses without Bukkit's sound registry skip audio cues.
        }
    }

    private static void removeElytra(Inventory inventory) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && item.getType() == Material.ELYTRA) inventory.setItem(slot, null);
        }
    }

    private void startTntRain() {
        String worldName = slot.getWorldName();
        List<TNTRunRainPattern.Point> origins =
                rainOrigins().stream()
                        .map(LocationConfig::readLocation)
                        .filter(
                                location ->
                                        location != null
                                                && location.getWorld() != null
                                                && worldName.equals(location.getWorld().getName()))
                        .map(
                                location ->
                                        new TNTRunRainPattern.Point(
                                                location.getX(), location.getY(), location.getZ()))
                        .toList();
        List<BoundingBox> boxes = config.getCopyBoxes();
        List<TNTRunRainPattern.Bounds> bounds =
                activeSubArenas.stream()
                        .map(boxes::get)
                        .map(
                                box ->
                                        new TNTRunRainPattern.Bounds(
                                                box.getMinX(),
                                                box.getMinY(),
                                                box.getMinZ(),
                                                box.getMaxX(),
                                                box.getMaxY(),
                                                box.getMaxZ()))
                        .toList();
        if (origins.isEmpty() || bounds.isEmpty()) return;
        if (rain != null) rain.close();
        long generation = slot.captureGameGeneration();
        int terrain = terrainGeneration;
        rain =
                new TNTRunRain(
                        plugin,
                        plugin.getServer().getScheduler(),
                        roundTasks(),
                        () -> isCurrentProgress(generation, terrain),
                        location ->
                                getBlockUnderLocation(location, 0.8) != null
                                        || slot.notInArea(location));
        rain.start(
                worldName,
                origins,
                bounds,
                config.games().tntRun().rules().tntRainDurationSeconds());
    }

    private void cancelTerrainTasks() {
        terrainGeneration++;
        roundClock().cancel();
        if (floorTracker != null) floorTracker.close();
        floorTracker = null;
        if (rain != null) rain.close();
        rain = null;
    }

    @Override
    protected void onClose() {
        cancelTerrainTasks();
    }

    private String tntRunBossBarTitle() {
        int activeSeconds = activeTntRainSeconds();
        if (activeSeconds > 0) {
            return TNTRunMessages.TNT_RUN_BOSS_BAR_TNT_RAIN
                    .replace("%time%", CoreMessages.bossBarTime(remainingSeconds()))
                    .replace("%rain-time%", CoreMessages.bossBarTime(activeSeconds));
        }
        return TNTRunMessages.TNT_RUN_BOSS_BAR.replace(
                "%time%", CoreMessages.bossBarTime(remainingSeconds()));
    }

    private int tntRainWarningSeconds() {
        for (int start : TNT_RAIN_START_TIMES) {
            int until = remainingSeconds() - start;
            if (until >= 1 && until <= EVENT_WARNING_SECONDS) return until;
        }
        return 0;
    }

    private int activeTntRainSeconds() {
        for (int start : TNT_RAIN_START_TIMES) {
            if (remainingSeconds() <= start
                    && remainingSeconds()
                            > start - config.games().tntRun().rules().tntRainDurationSeconds())
                return remainingSeconds()
                        - (start - config.games().tntRun().rules().tntRainDurationSeconds());
        }
        return 0;
    }

    /** Seconds until the next rain, or -1 outside play and once the last rain has started. */
    public int secondsUntilRain() {
        if (stage() != GameStageEnum.PROGRESS) return -1;
        for (int start : TNT_RAIN_START_TIMES) {
            if (remainingSeconds() >= start) return remainingSeconds() - start;
        }
        return -1;
    }

    private boolean isTntRainStart(int remainingSeconds) {
        for (int start : TNT_RAIN_START_TIMES) {
            if (remainingSeconds == start) return true;
        }
        return false;
    }

    private void giveElytraToAllPlayers() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !deathPlayer.contains(uuid) && isGameplayParticipant(player)) {
                restoreKit(player);
            }
        }
    }

    private void restoreKit(Player player) {
        if (slot.isIntroductionPhase()) return;
        ItemStack elytra = new ItemStack(Material.ELYTRA);
        elytra.addEnchantment(Enchants.get(EnchantmentKeys.UNBREAKING), 1);
        var meta = elytra.getItemMeta();
        if (meta != null) {
            meta.displayName(
                    LegacyText.component(MessageConfig.codeText("games.TNTRun.elytra-name"))
                            .decoration(
                                    net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            meta.lore(
                    List.of(
                            LegacyText.component(
                                            MessageConfig.codeText("games.TNTRun.elytra-lore")
                                                    .replace(
                                                            "%time%",
                                                            String.valueOf(ELYTRA_REMOVAL_SECONDS)))
                                    .decoration(
                                            net.kyori.adventure.text.format.TextDecoration.ITALIC,
                                            false)));
            elytra.setItemMeta(meta);
        }

        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam != null) {
            player.getInventory().setChestplate(championshipTeam.getChestPlate());
            player.getInventory().setBoots(championshipTeam.getBoots());
        }

        if (!player.getInventory().contains(Material.ELYTRA)) player.getInventory().addItem(elytra);
    }

    public Block getBlockUnderLocation(Location location, double bias) {
        TNTRunBlockProbe.Hit hit = TNTRunBlockProbe.find(location, bias);
        return hit == null ? null : hit.block();
    }

    @Override
    protected void beforeSettlement() {

        cancelTerrainTasks();

        calculatePoints();
    }

    @Override
    protected void publishResult() {
        audience.message(slot.getTeamPointsRank());
        audience.end(
                TNTRunMessages.TNT_RUN_GAME_END_TITLE, TNTRunMessages.TNT_RUN_GAME_END_SUBTITLE);
    }

    protected void calculatePoints() {
        var bonuses = config.games().tntRun().scoring().placementBonuses();
        if (bonuses.isEmpty()) return;
        List<UUID> survivors = survivors();
        int share = survivorShare(bonuses, survivors.size());
        for (UUID uuid : survivors) {
            addPlayerPoints(uuid, share);
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) logOutcome("logs.games.TNTRun.session.survived", player);
        }

        int rank = survivors.size();
        for (int i = deathPlayer.size() - 1; i >= 0 && rank < bonuses.size(); i--)
            if (!nonStarters.contains(deathPlayer.get(i)))
                addPlayerPoints(deathPlayer.get(i), bonuses.get(rank++));
    }

    /** Survivors tie for the leading places and split those bonuses, rounded to whole points. */
    static int survivorShare(List<Integer> bonuses, int survivors) {
        if (survivors < 1) return 0;
        int pool = bonuses.stream().limit(survivors).mapToInt(Integer::intValue).sum();
        return Math.round((float) pool / survivors);
    }

    private List<UUID> survivors() {
        return participants().stream().filter(uuid -> !deathPlayer.contains(uuid)).toList();
    }

    /** One line per player for balance reviews: when, in which tower and at what height. */
    private void logOutcome(String key, Player player) {
        Location at = player.getLocation();
        slot.log(
                Level.INFO,
                MessageConfig.logText("logs.games.TNTRun.session.player-tag"),
                MessageConfig.logText(
                        key,
                        player.getName(),
                        player.getUniqueId(),
                        roundSeconds - remainingSeconds(),
                        towerNumber(at),
                        at.getBlockY(),
                        activeTntRainSeconds() > 0,
                        getSurvivedPlayerNums()));
    }

    /** Physical tower number as used by {@code --arena}, or 0 outside every selected tower. */
    private int towerNumber(Location at) {
        List<BoundingBox> boxes = config.getCopyBoxes();
        for (int index : activeSubArenas) {
            if (index >= boxes.size()) continue;
            BoundingBox box = boxes.get(index);
            if (at.getX() >= box.getMinX()
                    && at.getX() < box.getMaxX()
                    && at.getZ() >= box.getMinZ()
                    && at.getZ() < box.getMaxZ()) return index + 1;
        }
        return 0;
    }

    public void addDeathPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        if (addDeathPlayer(uuid)) {
            logOutcome("logs.games.TNTRun.session.eliminated", player);
            player.playHurtAnimation(0F);
            Location loc = player.getLocation();
            if (loc != null && loc.getWorld() != null) {
                loc.getWorld()
                        .spawnParticle(
                                Particle.CLOUD, loc.clone().add(0, 1, 0), 22, 0.4, 0.5, 0.4, 0.04);
                loc.getWorld().playSound(loc, Sound.ENTITY_PLAYER_DEATH, 0.85F, 1.0F);
            }
            player.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.common.elimination.void-title")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.common.elimination.out-sub")),
                    0,
                    35,
                    10);
            audience.message(
                    TNTRunMessages.TNT_RUN_FALL_INTO_VOID.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player)));
        }
    }

    public synchronized boolean addDeathPlayer(UUID uuid) {
        if (deathPlayer.contains(uuid)) return false;

        deathPlayer.add(uuid);
        addPointsToAllSurvivePlayers();
        checkCompletion();
        return true;
    }

    /**
     * Once at most one player is left the clock decides nothing. Checking a tick later lets
     * everyone who falls together be ranked before settlement.
     */
    @Override
    protected void checkCompletion() {
        if (endCheckScheduled || stage() != GameStageEnum.PROGRESS || getSurvivedPlayerNums() > 1)
            return;
        endCheckScheduled = true;
        laterInGame(1L, this::finishBout);
    }

    private void addPointsToAllSurvivePlayers() {
        for (UUID uuid : participants()) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, config.games().tntRun().scoring().survivalStep());
            }
        }
    }

    private void addPointsToAllSurvivePlayers(int points) {
        for (UUID uuid : participants()) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, points);
            }
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;

        GameStageEnum stage = stage();
        boolean preGameDeath =
                stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN;
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        event.getDrops().clear();

        if (!preGameDeath && stage == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
        }

        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    player.setFallDistance(0f);
                    if (preGameDeath) {
                        restoreKit(player);
                        teleportPlayerToSpawnPoint(player);
                        player.setGameMode(GameMode.ADVENTURE);
                    } else if (stage == GameStageEnum.PROGRESS) {
                        respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
                    }
                });
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
            respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            return;
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
            respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            return;
        }
        if (stage() == GameStageEnum.PREPARATION || stage() == GameStageEnum.COUNTDOWN) {
            teleportPlayerToSpawnPoint(player);
            restoreKit(player);
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        recovery.teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    public int getSurvivedPlayerNums() {
        return survivors().size();
    }

    public void teleportPlayerToSpawnPoint(Player player) {
        // During the rule-introduction phase everyone roams from the introduction spawn point.
        if (slot.isIntroductionPhase()) {
            player.teleport(slot.getPreparationTeleportLocation(spectatorSpawn()));
            return;
        }
        Location location = playerSpawnLocations.get(player.getUniqueId());

        if (location != null) player.teleport(location.clone());
    }

    /**
     * Participant fall checks may extend below the schematic without changing its terrain bounds.
     */
    public boolean notInPlayerArea(Location location) {
        return location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(slot.getWorldName())
                || config.getCopyBoxes().isEmpty()
                || !config.isInsidePlayerBounds(location.toVector(), activeSubArenas);
    }

    @Override
    public int focusArena(UUID player) {
        return playerArenas.getOrDefault(player, -1);
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        var spawns = config.getPlayerSpawnPoints();
        if (spawns == null) return Map.of();
        Map<Integer, Location> result = new LinkedHashMap<>();
        for (int index : activeSubArenas) {
            var location = LocationConfig.safeLocation(spawns.get(index));
            if (location != null) result.put(index, location);
        }
        return result;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        TNTRunSidebar.contribute(this, sidebar);
    }

    private final TNTRunEvents bindings = new TNTRunEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    void assignSpawns() {
        playerSpawnLocations.clear();
        playerArenas = new HashMap<>();
        Map<Integer, List<UUID>> groups = new LinkedHashMap<>();
        for (int arena : activeSubArenas) groups.put(arena, new ArrayList<>());
        int offset = 0, total = 0;
        for (var team : teams()) {
            // A fresh order each round keeps the same opponents from sharing a tower all match.
            var members = new ArrayList<>(team.getMembers());
            Collections.shuffle(members, ThreadLocalRandom.current());
            for (var id : members) {
                if (!contains(id)) continue;
                int arena = activeSubArenas.get(offset++ % groups.size());
                groups.get(arena).add(id);
                playerArenas.put(id, arena);
                total++;
            }
            if (total % groups.size() == 0) offset++;
        }
        var boxes = config.getCopyBoxes();
        groups.forEach(
                (arena, ids) -> {
                    var anchors =
                            config.spawnAnchors(arena).stream()
                                    .map(LocationConfig::readLocation)
                                    .toList();
                    playerSpawnLocations.putAll(
                            SpawnScatterUtil.allocate(
                                    anchors,
                                    ids,
                                    slot.captureGameGeneration() + arena,
                                    SpawnScatterUtil.Mode.DISTINCT_FLOOR,
                                    at ->
                                            boxes.get(arena).contains(at.toVector())
                                                    && (config.getEliminationY() == null
                                                            || at.getY()
                                                                    >= config.getEliminationY())));
                });
    }

    public TNTRunSession(SessionContext<TNTRunConfig> request) {
        super(request);
    }

    private List<ConfiguredLocation> rainOrigins() {
        var points = config.getPlayerSpawnPoints();
        if (points == null || points.isEmpty()) return List.of();
        var groups = activeSubArenas.stream().map(config::spawnAnchors).toList();
        var result = new ArrayList<ConfiguredLocation>();
        for (int i = 0; i < groups.stream().mapToInt(List::size).max().orElse(0); i++)
            for (var group : groups) if (i < group.size()) result.add(group.get(i));
        return result;
    }
}
