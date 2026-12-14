package ink.ziip.championshipscore.api.game.tntrun.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.SpectateMenuDescriptor;
import ink.ziip.championshipscore.api.game.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.api.game.tntrun.geometry.TNTRunRainPattern;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.TNTRunMessages;
import ink.ziip.championshipscore.configuration.location.LocationConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.util.Enchants;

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
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public class TNTRunTeamArea extends BaseMultiTeamGameInstance {
    private static final int EVENT_WARNING_SECONDS = 10;
    private static final int ELYTRA_REMOVAL_SECONDS = 90;
    private static final int ELYTRA_WARNING_SECONDS = 30;
    private static final int TNT_RAIN_DURATION_SECONDS = 10;
    private static final int[] TNT_RAIN_START_TIMES = {120, 60, 20};
    @Getter private final Map<UUID, Location> playerSpawnLocations = new ConcurrentHashMap<>();
    @Getter private final List<UUID> deathPlayer = new CopyOnWriteArrayList<>();
    private TNTRunFloorTracker floorTracker;
    private TNTRunRain rain;
    private int terrainGeneration;

    public TNTRunTeamArea(
            ChampionshipsCore plugin,
            TNTRunConfig tntRunConfig,
            boolean firstTime,
            String areaName) {
        super(plugin, GameTypeEnum.TNTRun, new TNTRunHandler(plugin), tntRunConfig);

        getGameHandler().setTntRunTeamArea(this);
        tntRunConfig.setAreaName(areaName);

        if (firstTime) {
            getGameHandler().register();
            transitionTo(GameStageEnum.WAITING);
        }
    }

    /** Registers this map against its already loaded shared world. */
    public void initializeInSharedWorld() {
        getGameHandler().register();
        transitionTo(GameStageEnum.WAITING);
    }

    private List<String> selectedSpawnPoints() {
        List<String> configured = getGameConfig().getPlayerSpawnPoints();
        if (configured == null || configured.isEmpty()) return List.of();
        return getSelectedArenaIndices(configured.size()).stream().map(configured::get).toList();
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> locations = new ArrayList<>();
        List<String> configured = selectedSpawnPoints();
        if (configured != null) {
            for (String raw : configured) {
                Location location = LocationConfig.readLocation(raw);
                if (location != null) locations.add(location);
            }
        }
        World world = Bukkit.getWorld(getWorldName());
        List<BoundingBox> boxes = getGameConfig().getCopyBoxes();
        if (world != null && !boxes.isEmpty()) {
            // The base preloader owns and releases these tickets, including its edge margin.
            for (int index : getSelectedArenaIndices(boxes.size())) {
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
    public void resetArea() {
        cancelTerrainTasks();
        playerSpawnLocations.clear();
        deathPlayer.clear();

        // Restore only this map's copies. Unloading the physical world would interrupt other maps
        // that
        // deliberately occupy independent regions in the same TNTRun world.
        World world = Bukkit.getWorld(getWorldName());
        File schematic =
                new File(
                        new File(
                                new File(plugin.getDataFolder(), "tntrun/schematics"),
                                getGameConfig().getConfigName()),
                        "arena.schem");
        if (world == null || !schematic.isFile() || getGameConfig().getCopies() < 1) {
            throw new IllegalStateException(
                    MessageConfig.codeText("tnt-run-team-area.reset-area-2"));
        }
        try {
            ArenaPreparer.restoreCopies(
                    plugin,
                    world,
                    schematic,
                    getGameConfig().getCopyGrid(),
                    getGameConfig().getCopies());
        } catch (Exception exception) {
            throw new IllegalStateException(
                    MessageConfig.codeText(
                            "tnt-run-team-area.reset-area-3", exception.getMessage()),
                    exception);
        }
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        return false;
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        List<Location> validSpawns = new ArrayList<>();
        List<String> configuredSpawns = selectedSpawnPoints();
        if (configuredSpawns != null) {
            for (String configuredSpawn : configuredSpawns) {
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

        Location configuredSpectatorSpawn = getGameConfig().getSpectatorSpawnPoint();
        if (configuredSpectatorSpawn != null && configuredSpectatorSpawn.getWorld() != null)
            return configuredSpectatorSpawn;

        World arenaWorld = Bukkit.getWorld(getWorldName());
        if (arenaWorld != null) return arenaWorld.getSpawnLocation();

        if (CCConfig.LOBBY_LOCATION != null && CCConfig.LOBBY_LOCATION.getWorld() != null)
            return CCConfig.LOBBY_LOCATION;

        throw new IllegalStateException(
                "TNTRun has no valid spectator spawn for map " + getGameConfig().getConfigName());
    }

    @Override
    public Location getAdminTeleportLocation() {
        List<String> configured = getGameConfig().getPlayerSpawnPoints();
        if (configured != null && !configured.isEmpty()) {
            Location copyZero = LocationConfig.readLocation(configured.getFirst());
            if (copyZero != null && copyZero.getWorld() != null) return copyZero;
        }
        return getSpectatorSpawnLocation();
    }

    @Override
    protected void startFormalPreparation() {

        setParticipantMode(GameMode.ADVENTURE);

        List<Location> locations = new ArrayList<>();
        for (String stringLocation : selectedSpawnPoints()) {
            locations.add(LocationConfig.readLocation(stringLocation));
        }

        for (ChampionshipTeam championshipTeam : gameTeams) {
            Collections.shuffle(locations);

            Iterator<Location> locationI = locations.iterator();

            for (UUID uuid : championshipTeam.getMembers()) {
                if (!locationI.hasNext()) locationI = locations.iterator();

                playerSpawnLocations.put(uuid, locationI.next());
            }
        }

        for (UUID uuid : playerSpawnLocations.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.teleport(playerSpawnLocations.get(uuid));
            }
        }

        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        giveElytraToAllPlayers();

        announceGamePreparation(TNTRunMessages.TNT_RUN_START_PREPARATION);

        startGameProgress();
    }

    public void startGameProgress() {
        startFinalCountdown(
                TNTRunMessages.TNT_RUN_START_PREPARATION_TITLE,
                TNTRunMessages.TNT_RUN_GAME_START_TITLE,
                TNTRunMessages.TNT_RUN_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        int offlinePlayers = 0;
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                deathPlayer.add(uuid);
                offlinePlayers++;
                logGame(
                        Level.INFO,
                        MessageConfig.codeText("tnt-run-team-area.start-game-progress-1"),
                        MessageConfig.codeText(
                                "tnt-run-team-area.start-game-progress-2",
                                playerManager != null
                                        ? playerManager.getPlayerName(uuid)
                                        : uuid.toString(),
                                uuid));
            }
        }
        if (offlinePlayers > 0) addPointsToAllSurvivePlayers(offlinePlayers * 4);
        int duration = getGameConfig().getTimer();
        if (!roundClock()
                .start(
                        duration,
                        seconds -> {
                            timerBar.show(tntRunBossBarTitle(), seconds, duration);

                            int tntRainWarning = tntRainWarningSeconds();
                            String tntBar = null;
                            if (tntRainWarning > 0) {
                                tntBar =
                                        TNTRunMessages.TNT_RUN_TNT_RAIN_COUNT_DOWN.replace(
                                                "%time%", String.valueOf(tntRainWarning));
                                if (tntRainWarning <= 3) {
                                    playCue(() -> Sound.BLOCK_NOTE_BLOCK_HAT, 0.45F, 1.2F);
                                }
                            }

                            if (isTntRainStart(seconds)) {
                                tntBar = TNTRunMessages.TNT_RUN_TNT_RAIN;
                                playCue(() -> Sound.ENTITY_TNT_PRIMED, 0.9F, 1.0F);

                                startTntRain();
                            }

                            String elytraBar =
                                    duration >= ELYTRA_REMOVAL_SECONDS
                                            ? updateElytraRemoval(duration - seconds)
                                            : null;
                            if (tntBar != null && elytraBar != null) {
                                audience().actionBar(tntBar + " &#bababa| " + elytraBar);
                            } else if (tntBar != null) {
                                audience().actionBar(tntBar);
                            } else if (elytraBar != null) {
                                audience().actionBar(elytraBar);
                            }
                        },
                        this::endGame)) return;

        startFloorTracking();
    }

    private void startFloorTracking() {
        long generation = captureGameGeneration();
        int terrain = terrainGeneration;
        if (floorTracker != null) floorTracker.close();
        final List<UUID> participants = List.copyOf(gamePlayers);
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
                        () -> isCurrentProgress(generation, terrain));
        floorTracker.start();
    }

    private boolean isCurrentProgress(long generation, int terrain) {
        return generation == captureGameGeneration()
                && terrain == terrainGeneration
                && !isDisposed()
                && getGameStageEnum() == GameStageEnum.PROGRESS;
    }

    private String updateElytraRemoval(int elapsedSeconds) {
        int remaining = ELYTRA_REMOVAL_SECONDS - elapsedSeconds;
        if (remaining == ELYTRA_WARNING_SECONDS) {
            String warning =
                    TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_WARNING.replace(
                            "%time%", String.valueOf(remaining));
            audience().message(warning);
            playCue(() -> Sound.BLOCK_NOTE_BLOCK_PLING, 0.65F, 1.1F);
            return null;
        } else if (remaining > 0 && remaining <= EVENT_WARNING_SECONDS) {
            if (remaining <= 5) {
                playCue(() -> Sound.BLOCK_NOTE_BLOCK_HAT, 0.5F, remaining <= 3 ? 1.35F : 1.05F);
            }
            return TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_COUNT_DOWN.replace(
                    "%time%", String.valueOf(remaining));
        } else if (remaining == 0) {
            for (UUID uuid : gamePlayers) {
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
            audience().message(TNTRunMessages.TNT_RUN_ELYTRA_REMOVED);
            playCue(() -> Sound.ENTITY_ITEM_BREAK, 0.9F, 0.9F);
            return TNTRunMessages.TNT_RUN_ELYTRA_REMOVED;
        }
        return null;
    }

    private void playCue(
            java.util.function.Supplier<Sound> soundSupplier, float volume, float pitch) {
        try {
            Sound sound = soundSupplier.get();
            if (sound != null) audience().participantSound(sound, volume, pitch);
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
        String worldName = getWorldName();
        List<TNTRunRainPattern.Point> origins =
                selectedSpawnPoints().stream()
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
        List<BoundingBox> boxes = getGameConfig().getCopyBoxes();
        List<TNTRunRainPattern.Bounds> bounds =
                getSelectedArenaIndices(boxes.size()).stream()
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
        long generation = captureGameGeneration();
        int terrain = terrainGeneration;
        rain =
                new TNTRunRain(
                        plugin,
                        scheduler,
                        roundTasks(),
                        () -> isCurrentProgress(generation, terrain),
                        location ->
                                getBlockUnderLocation(location, 0.8) != null
                                        || notInArea(location));
        rain.start(worldName, origins, bounds, TNT_RAIN_DURATION_SECONDS);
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
    public void dispose() {
        cancelTerrainTasks();
        super.dispose();
    }

    private String tntRunBossBarTitle() {
        int activeSeconds = activeTntRainSeconds();
        if (activeSeconds > 0) {
            return TNTRunMessages.TNT_RUN_BOSS_BAR_TNT_RAIN
                    .replace("%time%", CoreMessages.bossBarTime(getTimer()))
                    .replace("%rain-time%", CoreMessages.bossBarTime(activeSeconds));
        }
        return TNTRunMessages.TNT_RUN_BOSS_BAR.replace(
                "%time%", CoreMessages.bossBarTime(getTimer()));
    }

    private int tntRainWarningSeconds() {
        for (int start : TNT_RAIN_START_TIMES) {
            int until = getTimer() - start;
            if (until >= 1 && until <= EVENT_WARNING_SECONDS) return until;
        }
        return 0;
    }

    private int activeTntRainSeconds() {
        for (int start : TNT_RAIN_START_TIMES) {
            if (getTimer() <= start && getTimer() > start - TNT_RAIN_DURATION_SECONDS)
                return getTimer() - (start - TNT_RAIN_DURATION_SECONDS);
        }
        return 0;
    }

    private boolean isTntRainStart(int remainingSeconds) {
        for (int start : TNT_RAIN_START_TIMES) {
            if (remainingSeconds == start) return true;
        }
        return false;
    }

    private void giveElytraToAllPlayers() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !deathPlayer.contains(uuid) && isGameplayParticipant(player)) {
                ItemStack elytra = new ItemStack(Material.ELYTRA);
                elytra.addEnchantment(Enchants.get(EnchantmentKeys.UNBREAKING), 1);
                var meta = elytra.getItemMeta();
                if (meta != null) {
                    meta.displayName(
                            LegacyText.component(MessageConfig.codeText("ux-p3.tntrun-elytra-name"))
                                    .decoration(
                                            net.kyori.adventure.text.format.TextDecoration.ITALIC,
                                            false));
                    meta.lore(
                            List.of(
                                    LegacyText.component(
                                                    MessageConfig.codeText(
                                                            "ux-p3.tntrun-elytra-lore"))
                                            .decoration(
                                                    net.kyori.adventure.text.format.TextDecoration
                                                            .ITALIC,
                                                    false)));
                    elytra.setItemMeta(meta);
                }

                ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
                if (championshipTeam != null) {
                    player.getInventory().setChestplate(championshipTeam.getChestPlate());
                    player.getInventory().setBoots(championshipTeam.getBoots());
                }

                player.getInventory().addItem(elytra.clone());
            }
        }
    }

    public Block getBlockUnderLocation(Location location, double bias) {
        TNTRunBlockProbe.Hit hit = TNTRunBlockProbe.find(location, bias);
        return hit == null ? null : hit.block();
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        cancelTerrainTasks();

        if (isSettlementAllowed()) calculatePoints();

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        finishGameSettlement(
                () -> {
                    audience().message(getTeamPointsRank());
                    announceGameEnd(
                            TNTRunMessages.TNT_RUN_GAME_END_TITLE,
                            TNTRunMessages.TNT_RUN_GAME_END_SUBTITLE);
                });
    }

    protected void calculatePoints() {
        int survivedPlayerNum = 0;

        for (UUID uuid : gamePlayers) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, 100);
                survivedPlayerNum++;
            }
        }

        if (survivedPlayerNum == 0) {
            if (!deathPlayer.isEmpty())
                addPlayerPoints(deathPlayer.get(deathPlayer.size() - 1), 100);
            if (deathPlayer.size() >= 2)
                addPlayerPoints(deathPlayer.get(deathPlayer.size() - 2), 70);
            if (deathPlayer.size() >= 3)
                addPlayerPoints(deathPlayer.get(deathPlayer.size() - 3), 30);
        } else if (survivedPlayerNum <= 3) {
            if (!deathPlayer.isEmpty())
                addPlayerPoints(deathPlayer.get(deathPlayer.size() - 1), 70);
            if (deathPlayer.size() >= 2)
                addPlayerPoints(deathPlayer.get(deathPlayer.size() - 2), 30);
        }
    }

    public void addDeathPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        if (addDeathPlayer(uuid)) {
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
                            MessageConfig.codeText("elimination.void-title")),
                    LegacyText.translateColorCodes(MessageConfig.codeText("elimination.out-sub")),
                    0,
                    35,
                    10);
            audience()
                    .message(
                            TNTRunMessages.TNT_RUN_FALL_INTO_VOID.replace(
                                    "%player%", CoreMessages.formatPlayerName(player)));
        }
    }

    public synchronized boolean addDeathPlayer(UUID uuid) {
        if (deathPlayer.contains(uuid)) return false;

        deathPlayer.add(uuid);
        addPointsToAllSurvivePlayers();
        return true;
    }

    private void addPointsToAllSurvivePlayers() {
        for (UUID uuid : gamePlayers) {
            if (!deathPlayer.contains(uuid)) {
                addPlayerPoints(uuid, 4);
            }
        }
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
        if (notAreaPlayer(player)) return;

        GameStageEnum stage = getGameStageEnum();
        boolean preGameDeath =
                stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN;
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        event.getDrops().clear();

        if (!preGameDeath && stage == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
        }

        scheduleParticipantRespawn(
                player,
                () -> {
                    player.setFallDistance(0f);
                    if (preGameDeath) {
                        teleportPlayerToSpawnPoint(player);
                        player.setGameMode(GameMode.ADVENTURE);
                    } else if (stage == GameStageEnum.PROGRESS) {
                        plugin.getGameManager()
                                .getSpectatorManager()
                                .enterParticipantSpectator(
                                        player, this, getSpectatorSpawnLocation());
                    }
                });
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
            return;
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            addDeathPlayer(player);
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
            return;
        }
        if (getGameStageEnum() == GameStageEnum.PREPARATION
                || getGameStageEnum() == GameStageEnum.COUNTDOWN) {
            teleportPlayerToSpawnPoint(player);
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        recovery().teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    public int getSurvivedPlayerNums() {
        return gamePlayers.size() - deathPlayer.size();
    }

    public void teleportPlayerToSpawnPoint(Player player) {
        // During the rule-introduction phase everyone roams from the introduction spawn point.
        if (isIntroductionPhase()) {
            player.teleport(getPreparationTeleportLocation(getSpectatorSpawnLocation()));
            return;
        }
        Location location = playerSpawnLocations.get(player.getUniqueId());

        if (location != null) {
            player.teleport(location);
            return;
        }

        for (Location spawnLocations : playerSpawnLocations.values()) {
            player.teleport(spawnLocations);
            return;
        }
    }

    /**
     * In-bounds means inside some copy's own box. With the prepare/template model each stamped copy
     * is a self-contained sub-arena, so the play area is the set of per-copy boxes (not one box
     * spanning the void gaps between them).
     */
    @Override
    public boolean notInArea(Location location) {
        List<BoundingBox> boxes = getGameConfig().getCopyBoxes();
        if (boxes.isEmpty()
                || location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())) {
            return true;
        }
        Vector point = location.toVector();
        for (int index : getSelectedArenaIndices(boxes.size())) {
            if (boxes.get(index).contains(point)) return false;
        }
        return true;
    }

    /**
     * Participant fall checks may extend below the schematic without changing its terrain bounds.
     */
    public boolean notInPlayerArea(Location location) {
        return location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())
                || getGameConfig().getCopyBoxes().isEmpty()
                || !getGameConfig()
                        .isInsidePlayerBounds(
                                location.toVector(),
                                getSelectedArenaIndices(getGameConfig().getCopyBoxes().size()));
    }

    @Override
    public TNTRunConfig getGameConfig() {
        return (TNTRunConfig) gameConfig;
    }

    @Override
    public TNTRunHandler getGameHandler() {
        return (TNTRunHandler) gameHandler;
    }

    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }

    @Override
    public int subArenaCount() {
        return getGameConfig().getPlayerSpawnPoints().size();
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        var spawns = getGameConfig().getPlayerSpawnPoints();
        if (spawns == null) return Map.of();
        Map<Integer, Location> result = new LinkedHashMap<>();
        for (int index = 0; index < spawns.size(); index++) {
            var location = SpectateMenuDescriptor.safeLocation(spawns.get(index));
            if (location != null) result.put(index, location);
        }
        return result;
    }
}
