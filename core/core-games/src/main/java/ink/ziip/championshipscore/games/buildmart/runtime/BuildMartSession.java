package ink.ziip.championshipscore.games.buildmart.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.BuildMartMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.game.venue.HubAndTeamPlotsVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.geometry.BuildMartMapGeometry;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartArenaMap;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartMaterialDisplays;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartScorer;
import ink.ziip.championshipscore.games.buildmart.mechanics.GoldenBlueprintScheduler;
import ink.ziip.championshipscore.games.buildmart.mechanics.GoldenSubmitConfirmation;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialZone;
import ink.ziip.championshipscore.games.buildmart.presentation.BuildMartSidebar;
import ink.ziip.championshipscore.games.buildmart.reference.ReferenceBuilder;
import ink.ziip.championshipscore.games.buildmart.state.BuildSlot;
import ink.ziip.championshipscore.games.buildmart.state.TeamBuildState;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Build Mart game instance: every team builds in its own base inside a prepared static world.
 * Players gather materials from the central resource market, receive random blueprints on their
 * plots, and replicate them for time-scaled points.
 */
public class BuildMartSession extends MultiTeamMatchSession<BuildMartConfig> {
    void scheduleRefresh(long delay, Runnable task) {
        laterInGame(delay, task);
    }

    private final BuildMartSubmission submissions =
            new BuildMartSubmission(this, plugin.getPlayerManager(), plugin);

    private GoldenBlueprintScheduler goldenBlueprintScheduler;

    /**
     * The golden order currently live in the hub display (and assigned to every team's golden
     * slot).
     */
    @Getter BuildMartBlueprint currentGolden;

    /**
     * Seconds after a normal build completes before a fresh blueprint is auto-assigned to its plot.
     */
    static final int AUTO_REFRESH_SECONDS = 5;

    private static final int FIREWORK_REFILL_INTERVAL_SECONDS = 10;

    final GoldenSubmitConfirmation goldenConfirmation = new GoldenSubmitConfirmation();
    long goldenGeneration;

    /** Live per-team build state, keyed by team. Populated at progress start, cleared on reset. */
    final Map<ChampionshipTeam, TeamBuildState> teamStates = new HashMap<>();

    /** One pre-shuffled normal-order sequence shared by every team for the current round. */
    List<BuildMartBlueprint> normalBlueprintSequence = List.of();

    /** Per-team cursors into the shared normal-order sequence. */
    final Map<ChampionshipTeam, Integer> normalSequenceCursors = new HashMap<>();

    /** Seat index (0-based grid position) assigned to each participating team for the round. */
    private final Map<ChampionshipTeam, Integer> seatByTeam = new HashMap<>();

    /** Parsed base geometry cached by seat, so the move handler doesn't re-derive it per step. */
    private final Map<Integer, BuildMartBase> baseCache = new HashMap<>();

    private final Map<UUID, Location> playerSpawns = new HashMap<>();

    final BuildMartMaterialDisplays materialDisplays = new BuildMartMaterialDisplays();
    private BuildMartArenaMap equipmentMap;

    private BuildMartResources resources;

    @Override
    protected void onWorldsReady() {
        if (!canStartConfiguredMap(teams().size()))
            throw new IllegalArgumentException("Invalid Build Mart arena");
    }

    private boolean canStartConfiguredMap(int teamCount) {
        BuildMartMapGeometry geometry = config.resolveMapGeometry();
        BuildMartBase base = config.getBaseTemplate();
        boolean configured =
                teamCount > 0
                        && config.getBaseCount() > 0
                        && config.getTimer() > 0
                        && geometry.getHub() != null
                        && config.getHubPortalPoint() != null
                        && geometry.getHub().contains(config.getHubPortalPoint().toVector())
                        && !config.getJumpPads().isEmpty()
                        && geometry.getGoldenDisplay() != null
                        && base != null
                        && base.isComplete()
                        && base.getPortalPoint() != null
                        && config.isInBaseTemplate(base.getPortalPoint());
        if (!configured)
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.BuildMart.session.start-tag"),
                    MessageConfig.logText("logs.games.BuildMart.session.invalid-map-or-capacity"));
        return configured;
    }

    @Override
    public void resetArena() {
        materialDisplays.clear();
        clearEquipmentMap();
        roundClock().cancel();
        resources = null;
        if (!slot.usesConsumableWorld()) restoreMapRegion();
        teamStates.clear();
        normalBlueprintSequence = List.of();
        normalSequenceCursors.clear();
        seatByTeam.clear();
        baseCache.clear();
        playerSpawns.clear();
        currentGolden = null;
        goldenConfirmation.clear();
        goldenBlueprintScheduler = null;
    }

    /** Legacy in-place reset for maps without a published revision. */
    private void restoreMapRegion() {
        World world = Bukkit.getWorld(slot.getWorldName());
        File schematic = config.getBaseSchematicFile();
        if (world == null || !schematic.isFile() || config.getBaseCount() < 1)
            throw new IllegalStateException(
                    MessageConfig.logText(
                            "logs.games.BuildMart.session.reset-prerequisites-missing"));
        try {
            ArenaPreparer.restoreCopies(
                    plugin, world, schematic, config.getBaseGrid(), config.getBaseCount() + 1);
            Location goldenDisplay = config.getGoldenDisplayPoint();
            if (currentGolden != null && goldenDisplay != null)
                ReferenceBuilder.clear(currentGolden, goldenDisplay);
            restoreMaterialZones(world);
            org.bukkit.util.BoundingBox hub = config.resolveMapGeometry().getHub();
            if (hub != null) {
                world.getNearbyEntities(
                                hub,
                                entity ->
                                        entity instanceof Item
                                                || entity instanceof ExperienceOrb
                                                || entity instanceof Projectile
                                                || entity instanceof Firework)
                        .forEach(entity -> entity.remove());
            }
        } catch (Exception exception) {
            throw new IllegalStateException(
                    MessageConfig.logText("logs.games.BuildMart.session.reset-failed"), exception);
        }
    }

    /** Live build state for a team, or {@code null} outside a round / for non-participants. */
    @org.jetbrains.annotations.Nullable
    public TeamBuildState teamStateOf(ChampionshipTeam team) {
        return teamStates.get(team);
    }

    /** Seat index assigned to {@code team} for this round, or {@code null} for non-participants. */
    @org.jetbrains.annotations.Nullable
    public Integer seatOf(ChampionshipTeam team) {
        return seatByTeam.get(team);
    }

    /**
     * Cached base geometry for a seat (derived once at round start), or {@code null} if
     * unconfigured.
     */
    @org.jetbrains.annotations.Nullable
    public BuildMartBase cachedBaseForSeat(int seat) {
        return baseCache.get(seat);
    }

    /** Normal preparation: seat assignment, runs after the rule-introduction phase. */
    @Override
    public void prepareBout(int bout) {
        recovery.setMode(GameMode.ADVENTURE);

        // Assign seats before the countdown so every participant starts, waits, and begins from
        // their own team's base rather than from the spectator spawn.
        assignTeamSeats();

        audience.preparation(BuildMartMessages.BUILD_MART_START_PREPARATION);

        startGameProgress();
    }

    protected void startGameProgress() {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world == null) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.BuildMart.session.world-tag"),
                    MessageConfig.logText(
                            "logs.games.BuildMart.session.world-missing", slot.getWorldName()));
            abortAndReset();
            return;
        }

        recovery.resetParticipants();
        clearEquipmentMap();
        var geometry = config.resolveMapGeometry();
        var hub = geometry.getHub();
        Location fallback = config.getHubPortalPoint();
        if (fallback == null) fallback = config.getSpectatorSpawnPoint();
        if (fallback == null) fallback = world.getSpawnLocation();
        var center = hub == null ? fallback.toVector() : hub.getCenter();
        equipmentMap =
                new BuildMartArenaMap(
                        world, center.getBlockX(), center.getBlockZ(), this::mapTeammates);
        for (var spectator : slot.getOnlineSpectators()) showSpectatorOverlay(spectator);
        giveStartingEquipment();
        recovery.setMode(GameMode.SURVIVAL);

        // Build the live per-team state from the seats assigned during formal preparation.
        materialDisplays.clear();
        teamStates.clear();
        for (ChampionshipTeam team : teams()) {
            Integer seat = seatByTeam.get(team);
            BuildMartBase base = seat == null ? null : baseCache.get(seat);
            teamStates.put(team, new TeamBuildState(team, base));
        }

        // Send every team to its own base; incomplete geometry falls back to the hub portal landing
        // point.
        teleportTeamsToBases();

        // Surface the golden blueprint first so normal assignment can exclude it from every team's
        // plots.
        rotateGoldenBlueprint(false);
        submissions.prepareNormalBlueprintSequence();
        // Auto-assign the same pre-shuffled sequence to each team's three plots and paste its
        // reference build.
        submissions.assignInitialNormalBlueprints();

        // Ten seconds so every team can look around its base and the reference builds while frozen.
        startFinalCountdown(
                10,
                BuildMartMessages.BUILD_MART_START_PREPARATION_TITLE,
                BuildMartMessages.BUILD_MART_GAME_START_TITLE,
                BuildMartMessages.BUILD_MART_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    /** Assigns each participating team a stable base seat for the current round. */
    private void assignTeamSeats() {
        seatByTeam.clear();
        baseCache.clear();
        playerSpawns.clear();
        int seat = 0;
        for (ChampionshipTeam team : teams()) {
            seatByTeam.put(team, seat);
            BuildMartBase base = config.getSeatBase(seat);
            if (base != null) baseCache.put(seat, base);
            int assignedSeat = seat;
            playerSpawns.putAll(
                    TeleportPositions.getTeamSpawnLocations(
                            teamBaseSpawn(team),
                            participants().stream().filter(team::isTeamMember).toList(),
                            location ->
                                    base != null
                                            ? config.isInBase(location, assignedSeat)
                                            : config.isInHub(location)));
            seat = (seat + 1) % config.getBaseCount();
        }
    }

    private void beginGameProgress() {
        goldenBlueprintScheduler =
                new GoldenBlueprintScheduler(
                        config.getTimer(),
                        config.getGoldenRefreshSeconds(),
                        this::rotateGoldenBlueprint);
        var world = java.util.Objects.requireNonNull(Bukkit.getWorld(slot.getWorldName()));
        restoreMaterialZones(world);
        var current =
                new BuildMartResources(
                        plugin.getMovementAuthority(),
                        world,
                        config,
                        zone -> restoreMaterialZone(world, zone));
        resources = current;
        roundTasks().repeat(GameStageEnum.PROGRESS, 1L, 4L, this::pushMaps);
        eachGameTick(1L, () -> current.tick(participants(), slot::isManagedSpectator));
        roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            goldenBlueprintScheduler.tick(seconds);
                            int elapsedSeconds = config.getTimer() - seconds;
                            if (seconds > 0
                                    && elapsedSeconds > 0
                                    && elapsedSeconds % FIREWORK_REFILL_INTERVAL_SECONDS == 0) {
                                refillFireworks();
                            }
                            if (seconds >= 10 && seconds <= 15) {
                                if (seconds == 15)
                                    audience.arenaSound(
                                            Sound.BLOCK_NOTE_BLOCK_BELL, .24f, 1.20f, .16f);
                                // Keep the refill pill visible when the final rocket and lock
                                // coincide.
                                audience.actionBar(
                                        seconds == 10
                                                ? MessageConfig.codeText(
                                                        "games.BuildMart.submission-closed")
                                                : MessageConfig.codeText(
                                                                "games.BuildMart.submission-closing")
                                                        .replace(
                                                                "%sec%",
                                                                Integer.toString(seconds - 10)));
                            }
                            timerBar.show(bossBarTitle(), seconds, config.getTimer());
                        },
                        this::finishBout);
    }

    private void restoreMaterialZones(@NotNull World world) {
        for (BuildMartMaterialZone zone : config.getMaterialZones()) {
            restoreMaterialZone(world, zone);
        }
    }

    private void restoreMaterialZone(@NotNull World world, @NotNull BuildMartMaterialZone zone) {
        try {
            plugin.getWorldEditManager()
                    .pasteSchematic(
                            world,
                            config.getMaterialZoneSnapshotFile(zone),
                            zone.minX(),
                            zone.minY(),
                            zone.minZ());
        } catch (Exception exception) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.BuildMart.session.material-zone-tag"),
                    MessageConfig.logText(
                            "logs.games.BuildMart.session.snapshot-restore-failed",
                            zone.snapshotId(),
                            exception.getMessage()));
        }
    }

    /** Records a successful player harvest only for the resource cuboids containing that block. */
    public void onMaterialHarvest(@NotNull org.bukkit.block.Block block) {
        if (stage() == GameStageEnum.PROGRESS && resources != null) resources.harvest(block);
    }

    /** Gives each participant the fixed Build Mart kit at the start of the live round. */
    private void giveStartingEquipment() {
        for (UUID uuid : participants()) {
            giveStartingEquipment(Bukkit.getPlayer(uuid));
        }
    }

    /** Gives one player the fixed kit; used after a live-round death clears their inventory. */
    private void giveStartingEquipment(Player player) {
        if (player == null) return;
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        plugin.getMovementAuthority().grantTemporaryFlightExemption(player, 20);
        inventory.setChestplate(unbreakable(new ItemStack(Material.ELYTRA)));
        if (equipmentMap != null) equipmentMap.equip(player);
        inventory.setItem(0, efficientFortunePickaxe());
        inventory.setItem(1, silkTouchPickaxe());
        inventory.setItem(2, efficientUnbreakable(new ItemStack(Material.DIAMOND_SHOVEL)));
        inventory.setItem(3, efficientUnbreakable(new ItemStack(Material.DIAMOND_AXE)));
        inventory.setItem(4, efficientShears());
        inventory.setHeldItemSlot(0);
        player.updateInventory();
    }

    /** Grants one flight-duration-3 rocket to each active participant on the round clock. */
    private void refillFireworks() {
        if (stage() != GameStageEnum.PROGRESS) return;
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null
                    || !player.isOnline()
                    || player.isDead()
                    || SpectatorStateService.isSpectatorMode(player.getGameMode())
                    || !isGameplayParticipant(player)) continue;
            ItemStack rocket = new ItemStack(Material.FIREWORK_ROCKET, 1);
            FireworkMeta meta = (FireworkMeta) rocket.getItemMeta();
            if (meta != null) {
                meta.setPower(3);
                rocket.setItemMeta(meta);
            }
            var overflow = player.getInventory().addItem(rocket);
            for (ItemStack item : overflow.values())
                player.getWorld().dropItem(player.getLocation(), item);
            CoreMessages.pushToast(
                    player,
                    "fireworks",
                    LegacyText.component(
                            MessageConfig.codeText(
                                    overflow.isEmpty()
                                            ? "games.BuildMart.rocket-added"
                                            : "games.BuildMart.rocket-dropped")));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, .18f, 1.25f);
        }
    }

    void refreshMap(Player viewer) {
        if (equipmentMap == null || !contains(viewer.getUniqueId())) return;
        equipmentMap.forget(viewer.getUniqueId());
        if (isGameplayParticipant(viewer)) equipmentMap.push(viewer);
    }

    private void pushMaps() {
        if (equipmentMap == null) return;
        for (var spectator : slot.getOnlineSpectators()) equipmentMap.push(spectator);
        for (var id : participants()) {
            var p = Bukkit.getPlayer(id);
            if (p != null && (isGameplayParticipant(p) || slot.isManagedSpectator(p)))
                equipmentMap.push(p);
        }
    }

    private List<Player> mapTeammates(Player viewer) {
        if (viewer == null || plugin == null || plugin.getTeamManager() == null) return List.of();
        boolean spectator = slot.isManagedSpectator(viewer);
        ChampionshipTeam team =
                spectator
                        ? plugin.getGameManager().getSpectatorManager().focus(viewer, slot).team()
                        : plugin.getTeamManager().getTeamByPlayer(viewer);
        if (team == null && !spectator) return List.of();
        List<Player> allies = new ArrayList<>();
        for (UUID memberId : team == null ? participants() : team.getMembers()) {
            if (memberId.equals(viewer.getUniqueId()) || !contains(memberId)) continue;
            Player ally = Bukkit.getPlayer(memberId);
            if (ally != null && ally.isOnline() && isGameplayParticipant(ally)) allies.add(ally);
        }
        return allies;
    }

    private void clearEquipmentMap() {
        if (equipmentMap != null) {
            for (var spectator : slot.getOnlineSpectators()) clearSpectatorOverlay(spectator);
            for (var id : participants()) {
                var viewer = Bukkit.getPlayer(id);
                if (viewer != null && slot.isManagedSpectator(viewer))
                    clearSpectatorOverlay(viewer);
            }
            equipmentMap.close();
            equipmentMap = null;
        }
    }

    private static ItemStack efficientFortunePickaxe() {
        ItemStack item = new ItemStack(Material.DIAMOND_PICKAXE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.FORTUNE), 3, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack silkTouchPickaxe() {
        ItemStack item = new ItemStack(Material.DIAMOND_PICKAXE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SILK_TOUCH), 1, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack efficientUnbreakable(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SILK_TOUCH), 1, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack unbreakable(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack efficientShears() {
        ItemStack item = unbreakable(new ItemStack(Material.SHEARS));
        item.addUnsafeEnchantment(Enchants.get(EnchantmentKeys.EFFICIENCY), 3);
        return item;
    }

    /** Timer-bar title showing the round time left and the live golden-window countdown. */
    private String bossBarTitle() {
        String golden =
                currentGolden == null
                        ? BuildMartMessages.BUILD_MART_BOSSBAR_GOLDEN_NONE
                        : BuildMartMessages.BUILD_MART_BOSSBAR_GOLDEN_ACTIVE
                                .replace("%blueprint%", currentGolden.getDisplayName())
                                .replace(
                                        "%seconds%",
                                        CoreMessages.bossBarTime(goldenSecondsRemaining()));
        return BuildMartMessages.BUILD_MART_BOSSBAR_TITLE
                .replace("%timer%", CoreMessages.bossBarTime(remainingSeconds()))
                .replace("%golden%", golden);
    }

    /**
     * Seconds left in the current golden window, derived from elapsed time and the rotation period.
     */
    public int goldenSecondsRemaining() {
        int period = Math.max(1, config.getGoldenRefreshSeconds());
        int elapsed = Math.max(0, config.getTimer() - remainingSeconds());
        return Math.max(0, Math.min(remainingSeconds(), period - (elapsed % period)));
    }

    /**
     * Resolves the submit slot ({@code N0/N1/N2/G}) whose physical submit button sits at {@code
     * clicked}, for {@code team}'s base, or {@code null} if the clicked block isn't one of this
     * team's submit buttons.
     */
    @org.jetbrains.annotations.Nullable
    public String submitSlotIdAt(ChampionshipTeam team, Location clicked) {
        if (clicked == null || clicked.getWorld() == null) return null;
        Integer seat = seatOf(team);
        if (seat == null) return null;
        BuildMartBase base = baseCache.get(seat);
        if (base == null) return null;
        List<Location> submits = base.getNormalSubmitAnchors();
        for (int i = 0; i < submits.size(); i++) {
            if (sameBlock(submits.get(i), clicked)) return "N" + i;
        }
        if (sameBlock(base.getGoldenSubmitAnchor(), clicked)) return "G";
        return null;
    }

    /**
     * True when the block at {@code worldX/Y/Z} is any team's submit button (protected from
     * breaking).
     */
    public boolean isSubmitButtonBlock(World world, int worldX, int worldY, int worldZ) {
        for (TeamBuildState state : teamStates.values()) {
            Integer seat = seatOf(state.getTeam());
            BuildMartBase base = seat == null ? null : baseCache.get(seat);
            if (base == null) continue;
            for (Location loc : base.getNormalSubmitAnchors()) {
                if (sameBlock(loc, world, worldX, worldY, worldZ)) return true;
            }
            if (sameBlock(base.getGoldenSubmitAnchor(), world, worldX, worldY, worldZ)) return true;
        }
        return false;
    }

    /** Normal plots submit immediately; golden confirmation is tied to the current order. */
    public void handleSubmitClick(Player player, String slotId) {
        if (stage() != GameStageEnum.PROGRESS
                || player == null
                || slotId == null
                || !isGameplayParticipant(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        TeamBuildState state = teamStates.get(team);
        if (state == null) return;
        if (remainingSeconds() <= 10) {
            goldenConfirmation.remove(player.getUniqueId());
            plugin.getPlayerManager()
                    .getPlayer(player.getUniqueId())
                    .sendMessage(BuildMartMessages.BUILD_MART_SUBMIT_LOCKED);
            return;
        }
        if (slotId.equals("G")) {
            BuildSlot slot = state.getGoldenSlot();
            if (slot.getBlueprint() == null || slot.getBuildAnchor() == null) return;
            if (!goldenConfirmation.confirm(
                    player.getUniqueId(),
                    team,
                    slot,
                    goldenGeneration,
                    ServerTickClock.SERVER.millis())) {
                plugin.getPlayerManager()
                        .getPlayer(player.getUniqueId())
                        .sendMessage(BuildMartMessages.BUILD_MART_GOLDEN_SUBMIT_CONFIRM);
                return;
            }
        }
        submitSlot(player, slotId);
    }

    /** Whether {@code a} and {@code b} are the same block (same world + block coords). */
    private static boolean sameBlock(Location a, Location b) {
        if (a == null || a.getWorld() == null || b == null || b.getWorld() == null) return false;
        if (!a.getWorld().equals(b.getWorld())) return false;
        return a.getBlockX() == b.getBlockX()
                && a.getBlockY() == b.getBlockY()
                && a.getBlockZ() == b.getBlockZ();
    }

    /** Whether {@code a} is the block at {@code worldX/Y/Z} in {@code world}. */
    private static boolean sameBlock(Location a, World world, int worldX, int worldY, int worldZ) {
        if (a == null || a.getWorld() == null || world == null) return false;
        if (!a.getWorld().equals(world)) return false;
        return a.getBlockX() == worldX && a.getBlockY() == worldY && a.getBlockZ() == worldZ;
    }

    void refreshMaterialDisplay(ChampionshipTeam team, BuildSlot slot) {
        Integer seat = seatByTeam.get(team);
        BuildMartBase base = seat == null ? null : baseCache.get(seat);
        Location button =
                base == null || slot.getIndex() >= base.getNormalSubmitAnchors().size()
                        ? null
                        : base.getNormalSubmitAnchors().get(slot.getIndex());
        materialDisplays.update(slot, button);
    }

    /**
     * Submits one of the caller's team's build plots for validation (from a physical submit
     * button). The plot is settled and scored only when it fully matches the blueprint; otherwise
     * the player is told how many blocks still differ. {@code slotId} is {@code N0/N1/N2} for a
     * normal plot or {@code G} for golden.
     */
    public void submitSlot(Player player, String slotId) {
        submissions.submitSlot(player, slotId);
    }

    /**
     * Expires the current golden order (clearing any unfinished golden zones as a penalty) and
     * surfaces a fresh one in the hub display, assigning it to every team's golden slot. A no-op
     * pick when the golden pool is empty.
     */
    private void rotateGoldenBlueprint() {
        submissions.rotateGoldenBlueprint();
    }

    private void rotateGoldenBlueprint(boolean announce) {
        submissions.rotateGoldenBlueprint(announce);
    }

    /**
     * Whole points a completed build is worth: {@code stars × per-star rate} for the current
     * minute.
     */
    public int pointsForCompletion(int stars) {
        return submissions.pointsForCompletion(stars);
    }

    int pointsPerStar(int minutes) {
        var scoring = config.games().buildMart().scoring();
        if (minutes < scoring.midStageMinute()) return scoring.pointsPerStarEarly();
        if (minutes < scoring.lateStageMinute()) return scoring.pointsPerStarMid();
        return scoring.pointsPerStarLate();
    }

    /** Minutes elapsed since the round began, derived from the countdown timer. */
    public int elapsedMinutes() {
        int elapsedSeconds = Math.max(0, config.getTimer() - remainingSeconds());
        return elapsedSeconds / 60;
    }

    /**
     * True when the block at {@code worldX/Y/Z} belongs to any active reference build, so the
     * handler can cancel breaks that would damage a reference.
     */
    public boolean isProtectedReferenceBlock(World world, int worldX, int worldY, int worldZ) {
        // Normal-plot reference builds.
        for (TeamBuildState state : teamStates.values()) {
            for (BuildSlot slot : state.getNormalSlots()) {
                if (matchesReferenceArea(
                        slot.getReferenceAnchor(), world, worldX, worldY, worldZ)) {
                    return true;
                }
            }
        }
        // The shared golden display build (golden has no per-base reference, only the hub display).
        return matchesReferenceArea(config.getGoldenDisplayPoint(), world, worldX, worldY, worldZ);
    }

    /**
     * True when the block lies inside one of the specified team's four fixed 7x7x7 build volumes.
     */
    public boolean isBuildZoneBlock(
            ChampionshipTeam team, World world, int worldX, int worldY, int worldZ) {
        TeamBuildState state = teamStates.get(team);
        if (state == null) return false;
        for (BuildSlot slot : state.getNormalSlots()) {
            if (matchesBuildArea(slot.getBuildAnchor(), world, worldX, worldY, worldZ)) return true;
        }
        return matchesBuildArea(
                state.getGoldenSlot().getBuildAnchor(), world, worldX, worldY, worldZ);
    }

    /** True when the block lies inside any configured material refill cuboid. */
    public boolean isMaterialZoneBlock(World world, int worldX, int worldY, int worldZ) {
        if (world == null || !world.getName().equals(slot.getWorldName())) return false;
        for (BuildMartMaterialZone zone : config.getMaterialZones()) {
            if (worldX >= zone.minX()
                    && worldX <= zone.maxX()
                    && worldY >= zone.minY()
                    && worldY <= zone.maxY()
                    && worldZ >= zone.minZ()
                    && worldZ <= zone.maxZ()) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesReferenceArea(Location anchor, World world, int x, int y, int z) {
        return anchor != null
                && (ReferenceBuilder.isBuildAreaBlock(anchor, world, x, y, z)
                        || y == anchor.getBlockY()
                                && ReferenceBuilder.isBuildAreaBlock(anchor, world, x, y + 1, z));
    }

    /** Natural movement may stay within one plot/material cuboid, never cross into another zone. */
    public boolean allowsBlockTransfer(org.bukkit.block.Block from, org.bukkit.block.Block to) {
        if (!from.getWorld().equals(to.getWorld())) return false;
        for (TeamBuildState state : teamStates.values()) {
            for (BuildSlot slot : state.getNormalSlots()) {
                if (sameBuildVolume(slot.getBuildAnchor(), from, to)) return true;
            }
            if (sameBuildVolume(state.getGoldenSlot().getBuildAnchor(), from, to)) return true;
        }
        if (!from.getWorld().getName().equals(slot.getWorldName())) return false;
        return triggers.first(
                        from,
                        config.getMaterialZones(),
                        (zone, at) ->
                                BuildMartResources.contains(zone, at)
                                        && BuildMartResources.contains(zone, to))
                != null;
    }

    private static boolean sameBuildVolume(
            Location anchor, org.bukkit.block.Block from, org.bukkit.block.Block to) {
        return matchesBuildArea(anchor, from.getWorld(), from.getX(), from.getY(), from.getZ())
                && matchesBuildArea(anchor, to.getWorld(), to.getX(), to.getY(), to.getZ());
    }

    private static boolean matchesBuildArea(
            Location anchor, World world, int worldX, int worldY, int worldZ) {
        return anchor != null
                && ReferenceBuilder.isBuildAreaBlock(anchor, world, worldX, worldY, worldZ);
    }

    /**
     * Final settlement: awards proportional points for every unfinished build (normal + golden),
     * then hands out the three end-of-game awards (entrepreneur / chef / quality assurance) to the
     * top three teams on each metric, +25/+15/+5 per member.
     */
    private void settleEndGame() {
        for (TeamBuildState state : teamStates.values()) {
            ChampionshipTeam team = state.getTeam();
            for (BuildSlot slot : state.getNormalSlots()) {
                scoreIncomplete(team, slot);
            }
            scoreIncomplete(team, state.getGoldenSlot());
        }

        awardAndAnnounce(
                BuildMartScorer.rankByEntrepreneur(teamStates.values()),
                BuildMartMessages.BUILD_MART_AWARD_ENTREPRENEUR);
        awardAndAnnounce(
                BuildMartScorer.rankByChef(teamStates.values()),
                BuildMartMessages.BUILD_MART_AWARD_CHEF);
        awardAndAnnounce(
                BuildMartScorer.rankByQuality(teamStates.values()),
                BuildMartMessages.BUILD_MART_AWARD_QUALITY);
    }

    /** Awards a fraction of a build's points for an unfinished slot, scaled by completion. */
    private void scoreIncomplete(ChampionshipTeam team, BuildSlot slot) {
        BuildMartBlueprint blueprint = slot.getBlueprint();
        if (blueprint == null || slot.getBuildAnchor() == null) return;
        double ratio =
                blueprint.completionRatio(ReferenceBuilder.buildOrigin(slot.getBuildAnchor()));
        if (ratio <= 0) return;
        int scoringStars =
                slot.isGolden()
                        ? config.games().buildMart().scoring().goldenScoreStars()
                        : blueprint.getStars();
        int points = (int) Math.round(pointsForCompletion(scoringStars) * ratio);
        if (points > 0) this.slot.addPlayerPointsToAllTeamMembers(team, points);
    }

    /** Gives the configured bonuses to the leading teams of a ranking and announces #1. */
    private void awardAndAnnounce(List<TeamBuildState> ranking, String awardMessage) {
        var bonuses = config.games().buildMart().scoring().rankingBonuses();
        for (int i = 0; i < ranking.size() && i < bonuses.size(); i++) {
            slot.addPlayerPointsToAllTeamMembers(ranking.get(i).getTeam(), bonuses.get(i));
        }
        if (!ranking.isEmpty()) {
            audience.message(
                    awardMessage.replace("%team%", ranking.get(0).getTeam().getColoredName()));
        }
    }

    /** Teleports participants to their reserved positions on their team's base platform. */
    private void teleportTeamsToBases() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            Location target = playerBaseSpawn(uuid);
            if (player != null && target != null) player.teleport(target);
        }
    }

    @Override
    protected void onClose() {
        clearEquipmentMap();
        resources = null;
        playerSpawns.clear();
    }

    Location playerBaseSpawn(UUID player) {
        Location location = playerSpawns.get(player);
        return location == null ? null : location.clone();
    }

    private Location teamBaseSpawn(ChampionshipTeam team) {
        Integer seat = team == null ? null : seatByTeam.get(team);
        BuildMartBase base = seat == null ? null : baseCache.get(seat);
        Location target =
                base != null && base.getPortalPoint() != null
                        ? base.getPortalPoint()
                        : config.getHubPortalPoint();
        return target != null ? target : spectatorSpawn();
    }

    @Override
    public Location spectatorSpawn() {
        Location set = config.getSpectatorSpawnPoint();
        if (set != null) return set;
        Location hub = config.getHubPortalPoint();
        if (hub != null) return hub;
        World world = Bukkit.getWorld(slot.getWorldName());
        return world != null ? world.getSpawnLocation() : CCConfig.lobbyLocation();
    }

    @Override
    protected void beforeSettlement() {

        materialDisplays.clear();
        clearEquipmentMap();

        roundClock().cancel();
        resources = null;
        goldenBlueprintScheduler = null;
        goldenConfirmation.clear();

        bindings.clearCooldowns();
        disableFlightForAllGamePlayers();

        recovery.clearInventories();

        settleEndGame();
    }

    @Override
    protected void publishResult() {
        audience.end(
                BuildMartMessages.BUILD_MART_GAME_END_TITLE,
                BuildMartMessages.BUILD_MART_GAME_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    /** Clears any build-zone flight permission so players don't keep flying back in the lobby. */
    private void disableFlightForAllGamePlayers() {
        for (java.util.UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null
                    && player.getGameMode() != GameMode.CREATIVE
                    && !slot.isManagedSpectator(player)) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;
        // No drops in Build Mart. During formal preparation/countdown, keep the player at their own
        // base;
        // a death during the live round returns them to the shared resource hub.
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        event.getDrops().clear();
        slot.scheduleParticipantRespawn(player, () -> restorePlayer(player, true));
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        if (equipmentMap != null) equipmentMap.forget(event.getPlayer().getUniqueId());
        goldenConfirmation.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (equipmentMap != null) equipmentMap.forget(player.getUniqueId());
        restorePlayer(player, false);
    }

    private void restorePlayer(Player player, boolean death) {
        if (slot.notAreaPlayer(player)) return;
        GameStageEnum stage = stage();
        if (stage == GameStageEnum.PREPARATION) {
            Location target =
                    slot.isIntroductionPhase()
                            ? slot.getPreparationTeleportLocation(spectatorSpawn())
                            : playerBaseSpawn(player.getUniqueId());
            if (target != null) player.teleport(target);
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        if (stage == GameStageEnum.COUNTDOWN || stage == GameStageEnum.PROGRESS) {
            Location target =
                    death && stage == GameStageEnum.PROGRESS
                            ? config.getHubPortalPoint()
                            : playerBaseSpawn(player.getUniqueId());
            if (target == null) return;
            player.teleport(target);
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(!config.isInHub(target));
            player.setFlying(false);
            // A reconnecting participant may have lost the live kit while offline. Reuse the same
            // authoritative kit path as round start/death so the arena map is restored too.
            var inventory = player.getInventory();
            if (!inventory.contains(Material.DIAMOND_PICKAXE)
                    || inventory.getItemInOffHand().getType() != Material.FILLED_MAP
                    || inventory.getChestplate() == null) giveStartingEquipment(player);
            else if (equipmentMap != null) equipmentMap.equip(player);
            return;
        }
        recovery.teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    @Override
    public boolean hasTeamBaseMenu() {
        return true;
    }

    @Override
    public Map<ChampionshipTeam, Location> spectatorTeamBases() {
        Map<ChampionshipTeam, Location> result = new LinkedHashMap<>();
        List<ChampionshipTeam> teams = teams();
        for (int index = 0; index < teams.size(); index++) {
            ChampionshipTeam team = teams.get(index);
            Integer assignedSeat = seatOf(team);
            int seat = assignedSeat == null ? index : assignedSeat;
            BuildMartBase base = cachedBaseForSeat(seat);
            if (base == null) base = config.getSeatBase(seat);
            if (base == null || base.getPortalPoint() == null) continue;
            result.put(team, base.getPortalPoint());
        }
        return result;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        BuildMartSidebar.contribute(this, sidebar);
    }

    private final BuildMartEvents bindings = new BuildMartEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public static HubAndTeamPlotsVenue layout(BuildMartConfig config, int count) {
        var hub =
                new SingleArenaVenue(
                        java.util.Collections.singletonList(config.getHubPortalPoint()),
                        config.getSpectatorSpawnPoint(),
                        at ->
                                at.getWorld() != null
                                        && at.getWorld().getName().equals(config.runtimeWorldName())
                                        && (config.isInHub(at)
                                                || config.isInJumpPadFlightPath(at)));
        if (count == 0) return new HubAndTeamPlotsVenue(hub, List.of());
        var template =
                new SingleArenaVenue(
                        List.of(config.getBaseTemplate().getPortalPoint()),
                        null,
                        config::isInBaseTemplate);
        return new HubAndTeamPlotsVenue(hub, config.getBaseGrid(), template, count);
    }

    @Override
    protected HubAndTeamPlotsVenue createVenue() {
        return layout(config, teams().size());
    }

    public BuildMartSession(SessionContext<BuildMartConfig> request) {
        super(request);
    }

    @Override
    public boolean focusContains(int index, Location at) {
        Integer seat = seatOf(teams().get(index));
        return seat != null && config.isInBase(at, seat);
    }

    @Override
    public Map<String, Object> spectatorBaseMetrics(ChampionshipTeam team) {
        var state = teamStateOf(team);
        return Map.of(
                "completed",
                state == null ? 0 : state.getCompletedCount(),
                "stars",
                state == null ? 0 : state.getTotalStars());
    }

    @Override
    public Set<Integer> spectatorToolSlots() {
        return Set.of(4);
    }

    @Override
    public void showSpectatorOverlay(Player viewer) {
        if (equipmentMap != null && slot.isManagedSpectator(viewer))
            equipmentMap.equipSpectator(viewer);
    }

    @Override
    public void clearSpectatorOverlay(Player viewer) {
        if (equipmentMap != null) equipmentMap.clearSpectator(viewer);
        focus().forget(viewer.getUniqueId());
    }

    @Override
    public boolean handleSpectatorTool(Player viewer, SpectatorControlAction action) {
        if (action.slot() != 4 || equipmentMap == null || !slot.isManagedSpectator(viewer))
            return false;
        plugin.getGameManager().getSpectatorManager().cycleLocation(viewer, slot, action);
        return true;
    }

    @Override
    public Location spectatorHub() {
        var hub = config.getHubPortalPoint();
        return hub == null ? spectatorSpawn() : hub;
    }
}
