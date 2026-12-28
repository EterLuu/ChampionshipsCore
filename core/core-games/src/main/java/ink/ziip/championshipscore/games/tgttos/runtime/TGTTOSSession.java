package ink.ziip.championshipscore.games.tgttos.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.TGTTOSScoring;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.TGTTOSMessages;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tgttos.geometry.StartCells;
import ink.ziip.championshipscore.games.tgttos.presentation.TGTTOSSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.block.BlockState;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class TGTTOSSession extends MultiTeamMatchSession<TGTTOSConfig> {
    private static final int ELYTRA_START_DOWNWARD_SAFE_BLOCKS = 3;
    private static final double GROUND_COLLISION_PROBE_DEPTH = 0.05D;
    @Getter private final List<BlockState> blockStates = new ArrayList<>();
    @Getter private final List<UUID> arrivedPlayers = new ArrayList<>();

    /** Players who have left the launch surface and are eligible for a landing reset. */
    private final Set<UUID> elytraAirbornePlayers = ConcurrentHashMap.newKeySet();

    private final Map<ChampionshipTeam, Integer> teamArrivedPlayers = new ConcurrentHashMap<>();
    private final Set<UUID> finishChickens = new HashSet<>();
    private Map<UUID, StartCells.Cell> starts = Map.of();
    private int arrivedTeamNumbers = 0;

    public TGTTOSSession(SessionContext<TGTTOSConfig> request) {
        super(request);
    }

    @Override
    protected void onOpen() {
        var bindings = new TGTTOSEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.LOW, bindings::handleRoutedPlayerMoveLow);
    }

    @Override
    public void resetArena() {
        slot.cleanDroppedItems();

        starts = Map.of();
        arrivedPlayers.clear();
        elytraAirbornePlayers.clear();
        teamArrivedPlayers.clear();

        arrivedTeamNumbers = 0;

        if (!slot.usesConsumableWorld())
            for (BlockState blockState : blockStates) {
                blockState.setType(Material.AIR);
                blockState.update(true, false);
            }

        blockStates.clear();

        World world = spectatorSpawn().getWorld();
        Vector pos1 = config.getAreaPos1();
        Vector pos2 = config.getAreaPos2();
        BoundingBox boundingBox =
                new BoundingBox(
                        pos1.getX(),
                        pos1.getY(),
                        pos1.getZ(),
                        pos2.getX(),
                        pos2.getY(),
                        pos2.getZ());
        if (world != null) {
            for (Entity entity : world.getNearbyEntities(boundingBox)) {
                if (entity instanceof Boat) {
                    entity.remove();
                }
                if (entity instanceof Stray) {
                    entity.remove();
                }
                if (entity instanceof Chicken && finishChickens.contains(entity.getUniqueId())) {
                    entity.remove();
                }
            }
        }
        finishChickens.clear();
    }

    /**
     * Normal preparation: gather at the spectator spawn, runs after the rule-introduction phase.
     */
    @Override
    public void prepareBout(int index) {
        try {
            starts =
                    scanStarts(spectatorSpawn().getWorld())
                            .assign(
                                    participants(),
                                    ThreadLocalRandom.current(),
                                    slot.hasCapacityOverride());
        } catch (IllegalArgumentException | IllegalStateException invalidStarts) {
            slot.failCurrentRun(invalidStarts);
            return;
        }
        recovery.setMode(GameMode.ADVENTURE);
        audience.preparation(TGTTOSMessages.TGTTOS_START_PREPARATION);
        startGameProgress();
    }

    protected void startGameProgress() {
        teleportAllPlayerToSpawnPoints();

        recovery.resetParticipants();

        if (config.getAreaType().equals("BOAT")) {
            recovery.setMode(GameMode.SURVIVAL);
            giveBoatToAllPlayers();
        }
        if (config.getAreaType().equals("ROAD")) {
            recovery.setMode(GameMode.SURVIVAL);
            giveRoadToolsToAllPlayers();
        }
        if (config.getAreaType().equals("ELYTRA")) {
            recovery.setMode(GameMode.ADVENTURE);
            giveElytraToAllPlayers();
        }
        if (config.getAreaType().equals("NONE")) {
            recovery.setMode(GameMode.ADVENTURE);
            giveTeamArmorToAllPlayers();
        }

        String modeHint =
                switch (config.getAreaType()) {
                    case "ELYTRA" -> MessageConfig.codeText("games.TGTTOS.mode-elytra");
                    case "ROAD" -> MessageConfig.codeText("games.TGTTOS.mode-road");
                    case "BOAT" -> MessageConfig.codeText("games.TGTTOS.mode-boat");
                    default -> MessageConfig.codeText("games.TGTTOS.mode-none");
                };
        audience.actionBar(modeHint);

        startFinalCountdown(
                5,
                TGTTOSMessages.TGTTOS_GAME_START_SOON_TITLE,
                TGTTOSMessages.TGTTOS_GAME_START_TITLE,
                TGTTOSMessages.TGTTOS_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        spawnChicken();
        spawnMonsters();
        roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            timerBar.show(
                                    TGTTOSMessages.TGTTOS_ACTION_BAR_COUNT_DOWN.replace(
                                            "%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    config.getTimer());
                        },
                        this::finishBout);
    }

    @Override
    public Location spectatorSpawn() {
        return config.getSpectatorSpawnPoint();
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;

        roundClock().cancel();

        recovery.clearInventories();
    }

    @Override
    protected void publishResult() {
        audience.end(TGTTOSMessages.TGTTOS_GAME_END_TITLE, TGTTOSMessages.TGTTOS_GAME_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    public void playerArrivedAtEndPoint(Player player) {
        if (!isGameplayParticipant(player)) return;
        UUID uuid = player.getUniqueId();
        if (!arrivedPlayers.contains(uuid)) {
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
            if (championshipTeam == null) return;

            var scoring = config.games().tgttos().scoring();
            int placement = arrivedPlayers.size();
            int points = Math.max(0, scoring.individualBase() - placement);
            if (placement < scoring.topBonusPlaces())
                points +=
                        Math.max(
                                0,
                                scoring.topBonusBase() - scoring.topBonusDecrement() * placement);
            addPlayerPoints(uuid, points);

            arrivedPlayers.add(uuid);

            addTeamArrivedPlayer(championshipTeam);

            Location loc = player.getLocation();
            if (loc != null && loc.getWorld() != null) {
                loc.getWorld()
                        .spawnParticle(
                                Particle.FIREWORK,
                                loc.clone().add(0, 1, 0),
                                28,
                                0.4,
                                0.6,
                                0.4,
                                0.12);
            }
            player.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.TGTTOS.finish-title")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.TGTTOS.finish-sub", placement + 1)),
                    0,
                    35,
                    10);

            String arrival =
                    TGTTOSMessages.TGTTOS_ARRIVED_AT_POINT.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player));
            // Only the podium is news to everyone; the sidebar counts the rest.
            if (placement < 3) audience.message(arrival);
            else championshipTeam.sendMessageToAll(arrival);
        }
    }

    static int remaining(int members, int arrivals) {
        return Math.max(0, members - arrivals);
    }

    static int teamBonus(TGTTOSScoring rules, int members, int arrivals, int place) {
        if (members < 1 || arrivals != members || place >= rules.teamBonusPlaces()) return 0;
        return Math.max(0, rules.teamBonusBase() - rules.teamBonusDecrement() * place);
    }

    public void addTeamArrivedPlayer(ChampionshipTeam championshipTeam) {
        teamArrivedPlayers.put(
                championshipTeam, teamArrivedPlayers.getOrDefault(championshipTeam, 0) + 1);
        int finishedPlayerCount = teamArrivedPlayers.get(championshipTeam);
        if (finishedPlayerCount == championshipTeam.getMembers().size()) {
            var teamScore = config.games().tgttos().scoring();
            if (arrivedTeamNumbers < teamScore.teamBonusPlaces()) {
                slot.addPlayerPointsToAllTeamMembers(
                        championshipTeam,
                        teamBonus(
                                teamScore,
                                championshipTeam.getMembers().size(),
                                finishedPlayerCount,
                                arrivedTeamNumbers));
                audience.message(
                        TGTTOSMessages.TGTTOS_TEAM_ARRIVED_AT_POINT.replace(
                                "%team%", championshipTeam.getColoredName()));
            }
            arrivedTeamNumbers++;
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) {
            return;
        }

        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (stage() == GameStageEnum.PROGRESS
                            && !arrivedPlayers.contains(player.getUniqueId())
                            && config.getAreaType().equals("ELYTRA"))
                        resetElytraPlayerToStart(
                                player, TGTTOSMessages.TGTTOS_RETURN_REASON_ACCIDENT);
                    else handlePlayerJoin(player);
                });
    }

    /** Terra Swoop Force failures restart the flight from the configured launch area. */
    public void resetElytraPlayerToStart(@NotNull Player player, @NotNull String reason) {
        if (!isGameplayParticipant(player)
                || stage() != GameStageEnum.PROGRESS
                || !config.getAreaType().equals("ELYTRA")
                || arrivedPlayers.contains(player.getUniqueId())) {
            return;
        }
        elytraAirbornePlayers.remove(player.getUniqueId());
        player.setGliding(false);
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        player.setFallDistance(0F);
        player.setGameMode(GameMode.ADVENTURE);
        giveElytraToPlayer(player);
        player.teleport(startFor(player.getUniqueId()));
        Location after = player.getLocation();
        if (after != null && after.getWorld() != null) {
            after.getWorld()
                    .spawnParticle(
                            Particle.CLOUD, after.clone().add(0, 0.5, 0), 12, 0.3, 0.3, 0.3, 0.03);
            player.playSound(after, Sound.BLOCK_NOTE_BLOCK_BASS, 0.75F, 0.75F);
        }
        CoreMessages.sendActionBar(
                player, TGTTOSMessages.TGTTOS_RETURN_TO_START.replace("%reason%", reason));
    }

    /**
     * Records the flight phase and reports a real landing after the player has actually entered
     * Elytra gliding. Ordinary steps, small drops, and walking off the launch platform must not
     * count as a flight landing.
     */
    public boolean updateElytraLandingState(@NotNull Player player) {
        if (stage() != GameStageEnum.PROGRESS
                || !config.getAreaType().equals("ELYTRA")
                || slot.isManagedSpectator(player)
                || arrivedPlayers.contains(player.getUniqueId())) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (player.isGliding()) {
            elytraAirbornePlayers.add(uuid);
            return false;
        }
        Location groundProbe =
                player.getLocation().clone().subtract(0D, GROUND_COLLISION_PROBE_DEPTH, 0D);
        if (!player.collidesAt(groundProbe)) {
            return false;
        }
        return elytraAirbornePlayers.remove(uuid) && !isElytraLandingSafe(player.getLocation());
    }

    /**
     * Start height is always safe; the finish platform gets a fifteen-block buffer on every axis.
     */
    private boolean isElytraLandingSafe(@NotNull Location location) {
        if (location.getWorld() == null
                || spectatorSpawn().getWorld() == null
                || !location.getWorld().equals(spectatorSpawn().getWorld())) return false;
        Vector start1 = config.getPlayerSpawnAreaPos1();
        Vector start2 = config.getPlayerSpawnAreaPos2();
        int playerFeetY = location.getBlockY();
        if (start1 != null
                && start2 != null
                && start1.getBlockY() == start2.getBlockY()
                && playerFeetY == start1.getBlockY() + 1) {
            return true;
        }
        if (start1 != null
                && start2 != null
                && start1.getBlockY() == start2.getBlockY()
                && location.getBlockX() >= Math.min(start1.getBlockX(), start2.getBlockX())
                && location.getBlockX() <= Math.max(start1.getBlockX(), start2.getBlockX())
                && location.getBlockZ() >= Math.min(start1.getBlockZ(), start2.getBlockZ())
                && location.getBlockZ() <= Math.max(start1.getBlockZ(), start2.getBlockZ())
                && playerFeetY >= start1.getBlockY() + 1 - ELYTRA_START_DOWNWARD_SAFE_BLOCKS) {
            return true;
        }

        return isElytraFinishSafeLocation(location);
    }

    /**
     * Tests the whole finish platform volume expanded by fifteen blocks on every axis. The upper
     * bounds include the platform's far block edge, so every block in a rectangular selection is
     * protected.
     */
    public boolean isElytraFinishSafeLocation(@NotNull Location location) {
        Vector finish1 = config.getChickenSpawnAreaPos1();
        Vector finish2 = config.getChickenSpawnAreaPos2();
        if (finish1 == null
                || finish2 == null
                || location.getWorld() == null
                || spectatorSpawn().getWorld() == null
                || !location.getWorld().equals(spectatorSpawn().getWorld())) return false;
        double minX = Math.min(finish1.getX(), finish2.getX()) - 15D;
        double maxX = Math.max(finish1.getX(), finish2.getX()) + 16D;
        double minY = Math.min(finish1.getY(), finish2.getY()) - 15D;
        double maxY = Math.max(finish1.getY(), finish2.getY()) + 16D;
        double minZ = Math.min(finish1.getZ(), finish2.getZ()) - 15D;
        double maxZ = Math.max(finish1.getZ(), finish2.getZ()) + 16D;
        return location.getX() >= minX
                && location.getX() <= maxX
                && location.getY() >= minY
                && location.getY() <= maxY
                && location.getZ() >= minZ
                && location.getZ() <= maxZ;
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        // Disconnecting is not an elimination in Terra Swoop Force; a reconnect starts from launch
        // again.
        elytraAirbornePlayers.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;
        GameStageEnum stage = stage();
        player.setFallDistance(0);
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        if (stage == GameStageEnum.PREPARATION) {
            player.teleport(
                    starts.containsKey(player.getUniqueId())
                            ? startFor(player.getUniqueId())
                            : slot.getPreparationTeleportLocation(spectatorSpawn()));
            slot.scheduleParticipantRecovery(
                    player, () -> player.setGameMode(GameMode.ADVENTURE), 1L);
            return;
        }
        if (stage != GameStageEnum.COUNTDOWN && stage != GameStageEnum.PROGRESS) return;
        if (arrivedPlayers.contains(player.getUniqueId())) {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(player, slot, spectatorSpawn());
            return;
        }
        if (!player.teleport(startFor(player.getUniqueId()))
                || !slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player)
                || arrivedPlayers.contains(player.getUniqueId())) return;
        switch (config.getAreaType()) {
            case "BOAT" -> {
                player.setGameMode(GameMode.SURVIVAL);
                giveBoatToPlayer(player);
            }
            case "ROAD" -> {
                player.setGameMode(GameMode.SURVIVAL);
                giveRoadToolToPlayer(player);
            }
            case "ELYTRA" -> {
                player.setGameMode(GameMode.ADVENTURE);
                giveElytraToPlayer(player);
            }
            default -> {
                player.setGameMode(GameMode.ADVENTURE);
                giveTeamArmorToPlayer(player);
            }
        }
    }

    private void giveRoadToolsToAllPlayers() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            giveRoadToolToPlayer(player);
        }
    }

    public void giveRoadToolToPlayer(Player player) {
        if (player != null) {
            PlayerInventory inventory = player.getInventory();
            inventory.clear();

            ItemStack pickaxe = new ItemStack(Material.DIAMOND_PICKAXE);
            ItemMeta itemMeta = pickaxe.getItemMeta();
            if (itemMeta != null) itemMeta.setUnbreakable(true);
            pickaxe.setItemMeta(itemMeta);
            inventory.setItem(0, pickaxe);
            inventory.setHeldItemSlot(0);

            ItemStack blocks;
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
            if (championshipTeam != null) {
                blocks = championshipTeam.getConcrete();
            } else {
                blocks = new ItemStack(Material.COBBLESTONE);
            }
            blocks.setAmount(64);
            itemMeta = blocks.getItemMeta();
            if (itemMeta != null) itemMeta.setUnbreakable(true);
            blocks.setItemMeta(itemMeta);
            inventory.setItemInOffHand(blocks);
            giveTeamArmorToPlayer(player);
            player.updateInventory();
        }
    }

    public int getArrivedPlayerNums() {
        return arrivedPlayers.size();
    }

    public int getPlayerTeamNotArrived(Player player) {
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);

        if (championshipTeam == null) return 0;

        return remaining(
                championshipTeam.getMembers().size(),
                teamArrivedPlayers.getOrDefault(championshipTeam, 0));
    }

    private void giveBoatToAllPlayers() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                giveBoatToPlayer(player);
            }
        }
    }

    public void giveBoatToPlayer(Player player) {
        ItemStack itemStack = new ItemStack(Material.OAK_BOAT);
        PlayerInventory playerInventory = player.getInventory();
        playerInventory.clear();
        playerInventory.addItem(itemStack);
        giveTeamArmorToPlayer(player);
        player.updateInventory();
    }

    private void giveElytraToAllPlayers() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) giveElytraToPlayer(player);
        }
    }

    public void giveElytraToPlayer(Player player) {
        if (player == null) return;
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setChestplate(null);

        ItemStack elytra = new ItemStack(Material.ELYTRA);
        ItemMeta meta = elytra.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            elytra.setItemMeta(meta);
        }
        plugin.getMovementAuthority().grantTemporaryFlightExemption(player, 20);
        inventory.setChestplate(elytra);
        giveTeamArmorToPlayer(player);
        player.updateInventory();
    }

    private void giveTeamArmorToAllPlayers() {
        for (UUID uuid : participants()) {
            giveTeamArmorToPlayer(Bukkit.getPlayer(uuid));
        }
    }

    private void giveTeamArmorToPlayer(Player player) {
        if (player == null) return;
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam == null) return;
        PlayerInventory inventory = player.getInventory();
        inventory.setHelmet(championshipTeam.getHelmet());
        inventory.setBoots(championshipTeam.getBoots());
    }

    private StartCells scanStarts(World world) {
        return StartCells.scan(
                world, config.getPlayerSpawnAreaPos1(), config.getPlayerSpawnAreaPos2());
    }

    private Location startFor(UUID id) {
        World world = spectatorSpawn().getWorld();
        var assigned = starts.get(id);
        if (assigned != null && assigned.valid(world)) return assigned.location(world, config);
        var cells = scanStarts(world).safe();
        if (cells.isEmpty()
                || (!slot.hasCapacityOverride() && cells.size() < participants().size())) {
            // A damaged start must never silently reuse a blocked cell.
            return SpawnScatterUtil.compact(
                            spectatorSpawn(), List.of(id), 0, at -> !slot.notInArea(at))
                    .get(id);
        }
        var cell =
                cells.stream()
                        .filter(c -> !starts.containsValue(c))
                        .findFirst()
                        .orElseGet(
                                () -> cells.get(ThreadLocalRandom.current().nextInt(cells.size())));
        if (!starts.isEmpty()) starts.put(id, cell);
        return cell.location(world, config);
    }

    private void teleportAllPlayerToSpawnPoints() {
        var world = spectatorSpawn().getWorld();
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && isGameplayParticipant(player))
                player.teleport(starts.get(uuid).location(world, config));
        }
    }

    private void spawnMonsters() {
        World world = spectatorSpawn().getWorld();
        if (world == null) return;
        List<ConfiguredLocation> monsterSpawnPoints = config.getMonsterSpawnPoints();
        if (monsterSpawnPoints == null) return;
        for (var stringLocation : monsterSpawnPoints) {
            LivingEntity entity =
                    (LivingEntity)
                            world.spawnEntity(
                                    LocationConfig.readLocation(stringLocation), EntityType.STRAY);
            entity.setRemoveWhenFarAway(false);
        }
    }

    boolean claimFinish(Chicken chicken) {
        return chicken.isValid()
                && !chicken.isDead()
                && finishChickens.remove(chicken.getUniqueId());
    }

    private void spawnChicken() {
        finishChickens.clear();
        World world = spectatorSpawn().getWorld();
        if (world == null) return;

        for (UUID uuid : participants()) {
            Location spawn =
                    randomChickenLocation(
                            config.getChickenSpawnAreaPos1(),
                            config.getChickenSpawnAreaPos2(),
                            0F,
                            0F);
            if (spawn == null) continue;
            LivingEntity entity = (LivingEntity) world.spawnEntity(spawn, EntityType.CHICKEN);
            finishChickens.add(entity.getUniqueId());
            entity.setRemoveWhenFarAway(false);
        }
    }

    private Location randomChickenLocation(Vector pos1, Vector pos2, Float yaw, Float pitch) {
        if (pos1 == null || pos2 == null) return null;
        if (pos1.getBlockY() != pos2.getBlockY()) return null;
        Location spectatorSpawn = spectatorSpawn();
        World world = spectatorSpawn == null ? null : spectatorSpawn.getWorld();
        if (world == null) return null;

        double minX = Math.min(pos1.getBlockX(), pos2.getBlockX());
        double maxX = Math.max(pos1.getBlockX(), pos2.getBlockX()) + 1D;
        double minZ = Math.min(pos1.getBlockZ(), pos2.getBlockZ());
        double maxZ = Math.max(pos1.getBlockZ(), pos2.getBlockZ()) + 1D;
        int minBlockX = (int) minX;
        int maxBlockX = (int) maxX - 1;
        int minBlockZ = (int) minZ;
        int maxBlockZ = (int) maxZ - 1;
        int spawnY = pos1.getBlockY() + 1;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 64; attempt++) {
            int x = random.nextInt(minBlockX, maxBlockX + 1);
            int z = random.nextInt(minBlockZ, maxBlockZ + 1);
            if (world.getBlockAt(x, spawnY, z).getType().isAir()) {
                return new Location(
                        world,
                        x + 0.5D,
                        spawnY,
                        z + 0.5D,
                        yaw == null ? 0F : yaw,
                        pitch == null ? 0F : pitch);
            }
        }

        // Small or heavily obstructed selections get a deterministic fallback scan so no blocked
        // cell
        // is ever returned merely because random sampling missed the remaining open cells.
        long totalCells = (long) (maxBlockX - minBlockX + 1) * (maxBlockZ - minBlockZ + 1);
        long scanLimit = Math.min(totalCells, 4096L);
        for (long index = 0; index < scanLimit; index++) {
            int width = maxBlockX - minBlockX + 1;
            int x = minBlockX + (int) (index % width);
            int z = minBlockZ + (int) (index / width);
            if (world.getBlockAt(x, spawnY, z).getType().isAir()) {
                return new Location(
                        world,
                        x + 0.5D,
                        spawnY,
                        z + 0.5D,
                        yaw == null ? 0F : yaw,
                        pitch == null ? 0F : pitch);
            }
        }
        return null;
    }

    @Override
    public Collection<Location> preloadLocations() {
        return config.roundPreloadLocations();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        TGTTOSSidebar.contribute(this, sidebar);
    }
}
