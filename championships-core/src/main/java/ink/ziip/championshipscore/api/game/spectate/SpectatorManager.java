package ink.ziip.championshipscore.api.game.spectate;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.gui.PlayerListMenuConfig;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.GuiConfig;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorSnapshot;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import io.papermc.paper.event.entity.EntityInsideBlockEvent;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * Single lifecycle owner for spectator presentation. The game manager remains the routing facade
 * for compatibility, while this module owns the mode, inventory, effects, controls, reconnect and
 * cleanup contract shared by every game area.
 */
public final class SpectatorManager extends BaseManager implements Listener {
    public static final String OWNER = "spectator:controls";
    private static final float MIN_SPEED = 0.05F;
    private static final float MAX_SPEED = 1.0F;

    private final GameManager gameManager;
    private final SpectatorRouting routes;

    public SpectatorRouting routes() {
        return routes;
    }

    private final Map<UUID, SpectatorSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, InventorySnapshot> snapshots = new ConcurrentHashMap<>();
    private final Map<UUID, ItemStack> participantControlItems = new ConcurrentHashMap<>();

    /** Original helmet for internally eliminated participants (AIR means there was no helmet). */
    private final Map<UUID, ItemStack> participantHelmets = new ConcurrentHashMap<>();

    /** Original physics flag for internally eliminated participants. */
    private final Map<UUID, Boolean> participantNoPhysics = new ConcurrentHashMap<>();

    private volatile boolean loaded;
    private final Map<UUID, UUID> teleportRequests = new ConcurrentHashMap<>();
    private BukkitTask presentationTask;
    private final SpectatorInventoryRefresh inventoryRefresh;

    public SpectatorManager(@NotNull ChampionshipsCore plugin, @NotNull GameManager gameManager) {
        super(plugin);
        this.gameManager = gameManager;
        routes = new SpectatorRouting(plugin, gameManager, this);
        inventoryRefresh =
                new SpectatorInventoryRefresh(
                        action -> Bukkit.getScheduler().runTask(plugin, action),
                        (player, token) -> {
                            var session = sessions.get(player.getUniqueId());
                            return session != null
                                    && token.equals(session.token())
                                    && currentConnectionSession(player, session);
                        });
    }

    @Override
    public void load() {
        if (presentationTask != null) return;
        loaded = true;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        presentationTask =
                Bukkit.getScheduler().runTaskTimer(plugin, this::updatePresentation, 10L, 10L);
        for (Player player : Bukkit.getOnlinePlayers())
            if (routes.area(player.getUniqueId()) != null) prepareExternal(player);
    }

    @Override
    public void unload() {
        loaded = false;
        HandlerList.unregisterAll(this);
        if (presentationTask != null) presentationTask.cancel();
        presentationTask = null;
        inventoryRefresh.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            SpectatorSession session = sessions.get(player.getUniqueId());
            if (session != null) {
                sessions.remove(player.getUniqueId(), session);
                gameManager
                        .presence()
                        .participantSpectating(player.getUniqueId(), session.area(), false);
                clearPresentation(player, session.external());
            }
            if (PlayerListMenu.owns(player.getOpenInventory().getTopInventory(), this))
                player.closeInventory();
        }
        routes.reset();
        sessions.forEach(
                (id, session) ->
                        gameManager.presence().participantSpectating(id, session.area(), false));
        sessions.clear();
        teleportRequests.clear();
        snapshots.clear();
        participantControlItems.clear();
        participantHelmets.clear();
        participantNoPhysics.clear();
    }

    /**
     * Explicit game ownership, safe to query from the packet thread. Vanilla mode by itself is
     * never a request to watch a match.
     */
    public boolean isGameSpectator(@NotNull UUID uuid) {
        if (!loaded) return false;
        var p = gameManager.presence().presenceOf(uuid);
        return p.spectating() && !p.area().isDisposed();
    }

    /** Vanilla spectators still cannot participate in game mechanics. */
    public boolean isExcludedFromGameplay(@NotNull UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return isGameSpectator(uuid)
                || player != null && player.getGameMode() == GameMode.SPECTATOR;
    }

    @org.jetbrains.annotations.Nullable
    public BaseGameInstance areaOf(@NotNull UUID uuid) {
        return gameManager.presence().presenceOf(uuid).spectatorArea();
    }

    private boolean currentSession(UUID uuid, SpectatorSession expected) {
        SpectatorSession current = sessions.get(uuid);
        var actor = gameManager.presence().presenceOf(uuid);
        return loaded
                && expected != null
                && current != null
                && current.token().equals(expected.token())
                && !expected.area().isDisposed()
                && actor.spectating()
                && actor.external() == expected.external()
                && actor.area() == expected.area();
    }

    void beginRoundHold(UUID id) {
        teleportRequests.remove(id);
        sessions.computeIfPresent(id, (ignored, current) -> current.renew());
    }

    /** Called by the routing facade before an external spectator is teleported into an area. */
    public void prepareExternal(@NotNull Player player) {
        if (!loaded) return;
        UUID uuid = player.getUniqueId();
        BaseGameInstance area = routes.area(uuid);
        if (area == null || area.isDisposed()) return;
        snapshots.putIfAbsent(uuid, InventorySnapshot.capture(player));
        sessions.compute(
                uuid,
                (ignored, current) ->
                        new SpectatorSession(
                                uuid,
                                area,
                                true,
                                current == null || current.nightVision(),
                                UUID.randomUUID()));
        player.closeInventory();
        applyPresentation(player);
        plugin.getVisibilityManager().clearManualOverrides(uuid);
        CoreMessages.sendActionBar(
                player, MessageConfig.codeText("ux-p1.spectator-onboard-external"));
    }

    /** Called when a game internally turns a participant into an eliminated spectator. */
    private void prepareParticipant(@NotNull Player player, @NotNull BaseGameInstance area) {
        UUID uuid = player.getUniqueId();
        snapshots.putIfAbsent(uuid, InventorySnapshot.capture(player));
        ItemStack controlSlot =
                player.getInventory().getItem(hotbarSlot("participant-controls", 8));
        if (controlSlot != null) participantControlItems.putIfAbsent(uuid, controlSlot.clone());
        ItemStack helmet = player.getInventory().getHelmet();
        participantHelmets.putIfAbsent(
                uuid, helmet == null ? new ItemStack(Material.AIR) : helmet.clone());
        participantNoPhysics.putIfAbsent(
                uuid, player.getGameMode() != GameMode.SPECTATOR && player.hasNoPhysics());
        sessions.computeIfAbsent(uuid, ignored -> new SpectatorSession(uuid, area, false));
        gameManager.presence().participantSpectating(uuid, area, true);
        player.closeInventory();
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    /**
     * Enters an eliminated participant into the shared spectator lifecycle.
     *
     * <p>Game areas decide when elimination occurs, but this manager owns the session, real server
     * mode, passive protection, controls, inventory snapshot and visibility reconciliation.
     */
    public void enterParticipantSpectator(@NotNull Player player, @NotNull BaseGameInstance area) {
        enterParticipantSpectator(player, area, null);
    }

    /** Enters a participant into spectator mode and applies the area's spectator destination. */
    public void enterParticipantSpectator(
            @NotNull Player player,
            @NotNull BaseGameInstance area,
            org.bukkit.Location destination) {
        UUID uuid = player.getUniqueId();
        if (!loaded || !area.isCurrentParticipantConnection(area.captureGameGeneration(), player))
            return;
        SpectatorSession current = sessions.get(uuid);
        if (current != null && (current.external() || current.area() != area)) return;
        boolean newlyEntered = current == null;
        prepareParticipant(player, area);
        if (player.getGameMode() != GameMode.SPECTATOR) player.setGameMode(GameMode.SPECTATOR);
        applyPresentation(player);
        if (newlyEntered) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p1.spectator-onboard-participant"));
        }
        if (destination != null) teleportManaged(player, area, destination, ignored -> {});
    }

    /** Defers a death/event transition while retaining the original run and connection. */
    public void scheduleParticipantSpectator(
            Player player,
            BaseGameInstance area,
            org.bukkit.Location destination,
            boolean respawn) {
        long generation = area.captureGameGeneration();
        org.bukkit.Location location = destination == null ? null : destination.clone();
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (!loaded || !area.isCurrentParticipantConnection(generation, player))
                                return;
                            if (respawn && player.isDead()) player.spigot().respawn();
                            if (area.isCurrentParticipantConnection(generation, player))
                                enterParticipantSpectator(player, area, location);
                        });
    }

    /** Move the old round's internal presentation at the same boundary as the roster claim. */
    public void transferParticipant(UUID id, BaseGameInstance from, BaseGameInstance to) {
        var session = sessions.get(id);
        if (session == null
                || session.external()
                || session.area() != from
                || (gameManager.getBasePlayerArea(id) != to
                        && gameManager.getNextRoundHoldArea(id) != to)) return;
        var player = Bukkit.getPlayer(id);
        if (player == null || !player.isOnline()) {
            // The quit handler already restored this connection. A later join takes its new role.
            gameManager.presence().participantSpectating(id, to, false);
            forget(id);
            return;
        }
        teleportRequests.remove(id);
        inventoryRefresh.forget(id);
        sessions.replace(
                id,
                session,
                new SpectatorSession(id, to, false, session.nightVision(), UUID.randomUUID()));
    }

    public void onAreaReleased(@NotNull BaseGameInstance area) {
        for (SpectatorSession session : List.copyOf(sessions.values())) {
            if (session.external() || session.area() != area) continue;
            UUID id = session.uuid();
            if (gameManager.getBasePlayerArea(id) == area) continue;
            if (!area.isDisposed()
                    && area.retainsParticipantSpectatorsForNextRound()
                    && gameManager.getNextRoundHoldArea(id) == area) continue;
            onParticipantReleased(id, area);
        }
    }

    /** Releases only this area's participant session, including an offline round reservation. */
    public void onParticipantReleased(@NotNull UUID uuid, @NotNull BaseGameInstance area) {
        SpectatorSession session = sessions.get(uuid);
        if (session == null || session.area() != area || session.external()) return;
        if (!sessions.remove(uuid, session)) return;
        gameManager.presence().participantSpectating(uuid, area, false);
        teleportRequests.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) clearPresentation(player, false);
        // Quit already restored the persisted flags and inventory. Retaining them past ownership
        // can overwrite the next arena's equipment when this UUID reconnects.
        forget(uuid);
    }

    public void beforeParticipantJoin(@NotNull Player player, @NotNull BaseGameInstance area) {
        resumeParticipant(player, area);
        // The game's reconnect path explicitly chooses a role and can re-enter even if the actual
        // mode never changes.
    }

    /** Keeps a reserved participant protected across reset and reconnect without a lobby detour. */
    public void prepareParticipantTransition(
            @NotNull Player player, @NotNull BaseGameInstance area) {
        if (!loaded || gameManager.getNextRoundHoldArea(player.getUniqueId()) != area) return;
        SpectatorSession current = sessions.get(player.getUniqueId());
        if (current != null && (current.external() || current.area() != area)) return;
        prepareParticipant(player, area);
        player.setGameMode(GameMode.SPECTATOR);
        applyPresentation(player);
    }

    public void openControls(@NotNull Player player) {
        if (!isGameSpectator(player.getUniqueId())) return;
        openPlayerTeleportMenu(player);
    }

    public void openMainMenu(@NotNull Player player) {
        gameManager.openSpectateMenu(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(@NotNull PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        SpectatorSession current = sessions.get(uuid);
        if (current == null || event.getNewGameMode() == GameMode.SPECTATOR) return;
        if (!current.external()) {
            resumeParticipant(player, current.area());
        } else {
            // Arena overlays do not own the observer's mode. Explicit release invalidates this
            // task.
            Bukkit.getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (player.isOnline()
                                        && Bukkit.getPlayer(uuid) == player
                                        && currentSession(uuid, current))
                                    enforcePassiveState(player, current);
                            });
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onStartSpectating(PlayerStartSpectatingEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        SpectatorSession expected = sessions.get(player.getUniqueId());
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            UUID uuid = player.getUniqueId();
                            if (player.isOnline()
                                    && Bukkit.getPlayer(uuid) == player
                                    && currentSession(uuid, expected)) applyPresentation(player);
                            plugin.getVisibilityManager().reconcilePlayer(uuid);
                        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(@NotNull EntityDamageEvent event) {
        if (isProtectedSpectator(event.getEntity())
                || event instanceof EntityDamageByEntityEvent damage
                        && isSpectatorSource(damage.getDamager())) event.setCancelled(true);
    }

    /** Cancelling the modern hit event keeps projectiles from affecting protected spectators. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectileHit(@NotNull ProjectileHitEvent event) {
        if (isProtectedSpectator(event.getHitEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectileLaunch(@NotNull ProjectileLaunchEvent event) {
        ProjectileSource shooter = event.getEntity().getShooter();
        if (shooter instanceof Player player && isGameSpectator(player.getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityTarget(@NotNull EntityTargetEvent event) {
        if (!isProtectedSpectator(event.getTarget())) return;
        event.setCancelled(true);
        event.setTarget(null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockBreak(@NotNull BlockBreakEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockPlace(@NotNull BlockPlaceEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityChangeBlock(@NotNull EntityChangeBlockEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityInteract(@NotNull EntityInteractEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInsideBlock(@NotNull EntityInsideBlockEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    /** Prevents spectator movement from producing sculk/warden vibration game events. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onGameEvent(@NotNull GenericGameEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(@NotNull PlayerInteractEvent event) {
        if (!isGameSpectator(event.getPlayer().getUniqueId())) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR
                && action != Action.LEFT_CLICK_BLOCK
                && action != Action.RIGHT_CLICK_AIR
                && action != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        SpectatorSession session = sessions.get(player.getUniqueId());
        if (!currentSession(player.getUniqueId(), session)) return;
        int slot = player.getInventory().getHeldItemSlot();
        boolean rightClick = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        if (!session.external()) {
            if (slot == hotbarSlot("participant-controls", 8)) {
                Bukkit.getScheduler()
                        .runTask(plugin, () -> openPlayerTeleportMenu(player, session));
            }
            return;
        }
        if (slot == hotbarSlot("night-vision", 0)) toggleNightVision(player, session);
        else if (slot == hotbarSlot("player-teleport", 1)) {
            Bukkit.getScheduler().runTask(plugin, () -> openPlayerTeleportMenu(player, session));
        } else if (slot == hotbarSlot("leave", 5)) {
            if (gameManager.leaveSpectating(player))
                feedback(player, MapEditorMessages.SPECTATOR_LEFT, "left", 0.8F);
        } else if (slot == hotbarSlot("flight-speed", 7)) {
            adjustFlySpeed(player, rightClick ? -.05F : .05F);
        } else if (slot == hotbarSlot("venue-selector", 8)) {
            Bukkit.getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (Bukkit.getPlayer(player.getUniqueId()) == player
                                        && currentSession(player.getUniqueId(), session))
                                    openMainMenu(player);
                            });
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(@NotNull PlayerInteractEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractAtEntity(@NotNull PlayerInteractAtEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArmorStandManipulate(@NotNull PlayerArmorStandManipulateEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucketEmpty(@NotNull PlayerBucketEmptyEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucketFill(@NotNull PlayerBucketFillEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucketEntity(@NotNull PlayerBucketEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(@NotNull PlayerDropItemEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwapHands(@NotNull PlayerSwapHandItemsEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(@NotNull EntityPickupItemEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttemptPickup(@NotNull PlayerAttemptPickupItemEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickupArrow(@NotNull PlayerPickupArrowEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMount(@NotNull EntityMountEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVehicleEnter(@NotNull VehicleEnterEvent event) {
        if (isProtectedSpectator(event.getEntered())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVehicleCollision(@NotNull VehicleEntityCollisionEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLeash(@NotNull PlayerLeashEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUnleash(@NotNull PlayerUnleashEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onShear(@NotNull PlayerShearEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRaidTrigger(@NotNull RaidTriggerEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!isGameSpectator(player.getUniqueId())) return;
        SpectatorSession expected = sessions.get(player.getUniqueId());
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (!player.isOnline()
                                    || Bukkit.getPlayer(player.getUniqueId()) != player
                                    || !currentSession(player.getUniqueId(), expected)
                                    || !player.isDead()) return;
                            player.spigot().respawn();
                            if (currentSession(player.getUniqueId(), expected))
                                applyPresentation(player);
                        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (!event.getPlayer().isOnline()
                                    || Bukkit.getPlayer(uuid) != event.getPlayer()) return;
                            if (currentSession(uuid, sessions.get(uuid)))
                                applyPresentation(event.getPlayer());
                        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        SpectatorSession session = sessions.get(uuid);
        if (session != null) {
            sessions.remove(uuid, session);
            clearPassiveState(event.getPlayer());
            InventorySnapshot snapshot = snapshots.get(uuid);
            if (snapshot != null) {
                if (session.external()) snapshot.restore(event.getPlayer());
                else {
                    snapshot.restoreFlags(event.getPlayer());
                    ItemStack helmet = participantHelmets.get(uuid);
                    event.getPlayer()
                            .getInventory()
                            .setHelmet(
                                    helmet == null || helmet.getType().isAir()
                                            ? null
                                            : helmet.clone());
                    ItemStack control = participantControlItems.get(uuid);
                    event.getPlayer()
                            .getInventory()
                            .setItem(
                                    hotbarSlot("participant-controls", 8),
                                    control == null ? null : control.clone());
                    event.getPlayer()
                            .setGameMode(
                                    snapshot.state().mode() == GameMode.SPECTATOR
                                            ? GameMode.ADVENTURE
                                            : snapshot.state().mode());
                }
            }
            sessions.put(uuid, session.renew());
        }
        plugin.getVisibilityManager().clearManualOverrides(uuid);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (PlayerListMenu.owns(top)) {
            event.setCancelled(true);
            if (PlayerListMenu.owns(top, this) && event.getClickedInventory() == top)
                PlayerListMenu.click(player, top, event.getRawSlot());
            return;
        }
        if (isGameSpectator(player.getUniqueId())) {
            event.setCancelled(true);
            SpectatorSession session = sessions.get(player.getUniqueId());
            if (session != null
                    && event.getClickedInventory() == player.getInventory()
                    && event.getSlot() == 8
                    && player.getInventory().getItem(8) != null) {
                if (session.external()) openMainMenu(player);
                else openControls(player);
            }
            // A cancelled click can leave a client-side cursor/hotbar ghost for number-key,
            // double-click and shift-click actions.  Resend the authoritative inventory after the
            // event so protected compass, feather and Bingo-card slots cannot be copied or swapped.
            requestInventoryRefresh(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        if (PlayerListMenu.owns(event.getView().getTopInventory())) event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player
                && isGameSpectator(player.getUniqueId())) {
            event.setCancelled(true);
            requestInventoryRefresh(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryCreative(@NotNull InventoryCreativeEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && isGameSpectator(player.getUniqueId())) {
            event.setCancelled(true);
            requestInventoryRefresh(player);
        }
    }

    private void requestInventoryRefresh(Player player) {
        var session = sessions.get(player.getUniqueId());
        if (session != null) inventoryRefresh.request(player, session.token());
    }

    public void leavePresentation(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        SpectatorSession session = sessions.remove(uuid);
        if (session != null && !session.external())
            gameManager.presence().participantSpectating(uuid, session.area(), false);
        if (session == null) {
            plugin.getVisibilityManager().clearManualOverrides(uuid);
            return;
        }
        player.closeInventory();
        clearPresentation(player, session.external());
        forget(uuid);
        projectionChanged(player);
    }

    /**
     * Returns an internally eliminated participant to live play without touching their game
     * inventory. External spectators must continue to use {@link #leavePresentation(Player)} so
     * their pre-spectate inventory snapshot is restored instead.
     */
    public void resumeParticipant(@NotNull Player player, @NotNull BaseGameInstance area) {
        UUID uuid = player.getUniqueId();
        SpectatorSession session = sessions.get(uuid);
        if (session == null || session.external() || session.area() != area) return;
        if (!sessions.remove(uuid, session)) return;
        gameManager.presence().participantSpectating(uuid, area, false);
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        player.closeInventory();
        clearPassiveState(player);
        InventorySnapshot snapshot = snapshots.get(uuid);
        if (snapshot != null) snapshot.restoreFlags(player);
        restoreParticipantHelmet(player);
        Boolean previousNoPhysics = participantNoPhysics.remove(uuid);
        if (previousNoPhysics != null) player.setNoPhysics(previousNoPhysics);
        player.getInventory()
                .setItem(
                        hotbarSlot("participant-controls", 8),
                        participantControlItems.remove(uuid));
        snapshots.remove(uuid);
        plugin.getVisibilityManager().clearManualOverrides(uuid);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    /** A transfer can only route the external admission that requested it. */
    public java.util.function.BooleanSupplier captureExternalAdmission(
            UUID id, BaseGameInstance area) {
        SpectatorSession expected = sessions.get(id);
        var admission = routes.admission(id);
        return () ->
                admission != null
                        && !admission.held()
                        && admission == routes.admission(id)
                        && expected != null
                        && expected.external()
                        && expected.area() == area
                        && currentSession(id, expected);
    }

    /** Releases only the matching observer state, never a newer area's session. */
    public void releaseExternal(Player player, BaseGameInstance expected) {
        SpectatorSession session = sessions.get(player.getUniqueId());
        if (session != null && session.external() && session.area() == expected)
            leavePresentation(player);
    }

    /** Drops an offline session after its area has removed the UUID from its spectator roster. */
    public void forget(@NotNull UUID uuid) {
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        var removed = sessions.remove(uuid);
        if (removed != null && !removed.external())
            gameManager.presence().participantSpectating(uuid, removed.area(), false);
        snapshots.remove(uuid);
        participantControlItems.remove(uuid);
        participantHelmets.remove(uuid);
        participantNoPhysics.remove(uuid);
        plugin.getVisibilityManager().clearManualOverrides(uuid);
    }

    /** Prefers a live participant in the same instance over the arena's spectator anchor. */
    public org.bukkit.Location defaultDestination(Player viewer, BaseGameInstance area) {
        List<Player> targets =
                playersInArea(area, viewer.getUniqueId()).stream()
                        .filter(area::isGameplayParticipant)
                        .filter(
                                target ->
                                        gameManager.getBasePlayerArea(target.getUniqueId()) == area)
                        .filter(target -> !target.isDead())
                        .toList();
        return targets.isEmpty()
                ? area.getSpectatorSpawnLocation()
                : targets.get(
                                java.util.concurrent.ThreadLocalRandom.current()
                                        .nextInt(targets.size()))
                        .getLocation();
    }

    /** Preloads chunks before checking the current connection, session and latest request. */
    public void teleportManaged(
            @NotNull Player player,
            BaseGameInstance expectedArea,
            @NotNull org.bukkit.Location destination,
            @NotNull java.util.function.Consumer<Boolean> completion) {
        UUID uuid = player.getUniqueId();
        SpectatorSession expected = sessions.get(uuid);
        if (!loaded
                || expected == null
                || expected.area() != expectedArea
                || routes.held(uuid, expectedArea)) return;
        BooleanSupplier scope = teleportScope(expected);
        UUID request = UUID.randomUUID();
        teleportRequests.put(uuid, request);
        org.bukkit.Location location = destination.clone();
        if (location.getWorld() == null) {
            teleportRequests.remove(uuid, request);
            completion.accept(false);
            return;
        }
        location.getWorld()
                .getChunkAtAsync(location)
                .whenComplete(
                        (chunk, failure) -> {
                            if (!loaded || !plugin.isEnabled()) return;
                            try {
                                Bukkit.getScheduler()
                                        .runTask(
                                                plugin,
                                                () -> {
                                                    if (!teleportRequests.remove(uuid, request)
                                                            || !scope.getAsBoolean()
                                                            || !currentConnectionSession(
                                                                    player, expected)) return;
                                                    boolean success =
                                                            failure == null
                                                                    && player.teleport(location);
                                                    if (success) applyPresentation(player);
                                                    completion.accept(success);
                                                });
                            } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
                                // Plugin shutdown won the race with completion of the chunk
                                // preload.
                            }
                        });
    }

    private BooleanSupplier teleportScope(SpectatorSession session) {
        var area = session.area();
        if (!session.external()) {
            var hold = gameManager.captureRoundHold(session.uuid(), area);
            if (hold != null) return hold;
        }
        long generation = area.captureGameGeneration();
        return () -> area.captureGameGeneration() == generation;
    }

    public void refreshPresentation(@NotNull Player player) {
        if (isGameSpectator(player.getUniqueId())) applyPresentation(player);
    }

    private void applyPresentation(@NotNull Player player) {
        SpectatorSession session = sessions.get(player.getUniqueId());
        if (!currentSession(player.getUniqueId(), session)) return;
        enforcePassiveState(player, session);
        // External spectators have no game-owned inventory. Internal eliminated participants
        // such as Bingo players retain their read-only cards and receive the control compass.
        if (session.external()) player.getInventory().clear();
        ensureSpectatorHelmet(player);
        if (session.external()) {
            applyExternalControlItems(player, session);
        } else {
            setHotbarItem(player.getInventory(), "participant-controls", Map.of(), null);
        }
        if (!session.external() || !routes.held(player.getUniqueId(), session.area()))
            session.area().applyManagedSpectatorPresentation(player);
        projectionChanged(player);
        plugin.getVisibilityManager().reconcilePlayer(player.getUniqueId());
    }

    private void clearPresentation(@NotNull Player player, boolean restoreSnapshot) {
        InventorySnapshot snapshot = snapshots.get(player.getUniqueId());
        clearPassiveState(player);
        if (restoreSnapshot && snapshot != null) {
            snapshot.restore(player);
            return;
        }
        // Final participant release clears game inventory but restores the captured physical flags
        // and effects; live-play recovery uses resumeParticipant instead.
        restoreParticipantHelmet(player);
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
        if (snapshot != null) snapshot.restoreFlags(player);
        Boolean previousNoPhysics = participantNoPhysics.remove(player.getUniqueId());
        if (previousNoPhysics != null) player.setNoPhysics(previousNoPhysics);
    }

    private void clearPassiveState(@NotNull Player player) {
        SpectatorStateService.clear(player);
    }

    private void updatePresentation() {
        for (SpectatorSession session : sessions.values()) {
            Player viewer = Bukkit.getPlayer(session.uuid());
            if (viewer == null || !viewer.isOnline() || !currentSession(session.uuid(), session))
                continue;
            enforcePassiveState(viewer, session);
        }
    }

    private void enforcePassiveState(@NotNull Player player, SpectatorSession session) {
        SpectatorStateService.apply(player, session.nightVision());
    }

    private void projectionChanged(Player player) {
        var packets = plugin.getPlayerPackets();
        if (packets != null) packets.refreshSpectatorScope(player);
    }

    private static void ensureSpectatorHelmet(@NotNull Player player) {
        ItemStack helmet = player.getInventory().getHelmet();
        if (helmet == null || helmet.getType().isAir())
            player.getInventory().setHelmet(new ItemStack(Material.LEATHER_HELMET));
    }

    private void restoreParticipantHelmet(@NotNull Player player) {
        ItemStack original = participantHelmets.remove(player.getUniqueId());
        if (original == null) return;
        player.getInventory().setHelmet(original.getType().isAir() ? null : original.clone());
    }

    private void applyExternalControlItems(
            @NotNull Player player, @NotNull SpectatorSession session) {
        setHotbarItem(
                player.getInventory(),
                "night-vision",
                Map.of(),
                session.nightVision() ? "enabled" : "disabled");
        setHotbarItem(player.getInventory(), "player-teleport", Map.of(), null);
        setHotbarItem(player.getInventory(), "leave", Map.of(), null);
        setHotbarItem(
                player.getInventory(), "flight-speed", Map.of("speed", speedText(player)), null);
        setHotbarItem(player.getInventory(), "venue-selector", Map.of(), null);
    }

    private void toggleNightVision(@NotNull Player player, @NotNull SpectatorSession session) {
        boolean enabled = !session.nightVision();
        SpectatorStateService.setNightVision(player, enabled);
        SpectatorSession updated = session.withNightVision(enabled);
        sessions.put(player.getUniqueId(), updated);
        if (updated.external()) applyExternalControlItems(player, updated);
        feedback(
                player,
                enabled
                        ? MapEditorMessages.SPECTATOR_NIGHT_VISION_ENABLED
                        : MapEditorMessages.SPECTATOR_NIGHT_VISION_DISABLED,
                enabled ? "night-vision-enabled" : "night-vision-disabled",
                enabled ? 1.2F : 0.8F);
    }

    private void openPlayerTeleportMenu(@NotNull Player player) {
        openPlayerTeleportMenu(player, sessions.get(player.getUniqueId()));
    }

    private boolean currentConnectionSession(Player player, SpectatorSession expected) {
        UUID uuid = player.getUniqueId();
        return plugin.isEnabled()
                && player.isOnline()
                && Bukkit.getPlayer(uuid) == player
                && currentSession(uuid, expected);
    }

    private void openPlayerTeleportMenu(Player player, SpectatorSession expected) {
        if (!currentConnectionSession(player, expected)) return;
        ChampionshipTeam viewerTeam =
                expected.external() ? null : plugin.getTeamManager().getTeamByPlayer(player);
        PlayerListMenu.open(
                player,
                this,
                PlayerListMenuConfig.spectatorPlayers(),
                Map.of("%empty%", MessageConfig.codeText("ux-p0.spectator-list-empty")),
                () -> currentConnectionSession(player, expected),
                () ->
                        playersInArea(expected.area(), player.getUniqueId()).stream()
                                .sorted(
                                        java.util.Comparator.<Player>comparingInt(
                                                        target ->
                                                                spectatorTargetPriority(
                                                                        target, viewerTeam))
                                                .thenComparing(
                                                        Player::getName,
                                                        String.CASE_INSENSITIVE_ORDER))
                                .map(
                                        target -> {
                                            boolean spec = isGameSpectator(target.getUniqueId());
                                            ChampionshipTeam targetTeam =
                                                    plugin.getTeamManager().getTeamByPlayer(target);
                                            boolean teammate =
                                                    !spec
                                                            && viewerTeam != null
                                                            && viewerTeam.equals(targetTeam);
                                            String badge =
                                                    spec
                                                            ? MessageConfig.codeText(
                                                                    "ux-p1.spectator-out-badge")
                                                            : teammate
                                                                    ? MessageConfig.codeText(
                                                                            "ux-p1.spectator-teammate-badge")
                                                                    : "";
                                            String coloredName =
                                                    targetTeam != null
                                                            ? targetTeam.getColorCode()
                                                                    + target.getName()
                                                            : target.getName();
                                            return new PlayerListMenu.Target(
                                                    target.getUniqueId(),
                                                    Map.of("%player%", badge + coloredName));
                                        })
                                .toList(),
                targetId -> selectPlayerTarget(player, expected, targetId));
    }

    private int spectatorTargetPriority(Player target, ChampionshipTeam viewerTeam) {
        if (isGameSpectator(target.getUniqueId())) return 2;
        if (viewerTeam != null
                && viewerTeam.equals(plugin.getTeamManager().getTeamByPlayer(target))) return 0;
        return 1;
    }

    private void selectPlayerTarget(Player player, SpectatorSession expected, UUID targetId) {
        if (!currentConnectionSession(player, expected)) return;
        BaseGameInstance area = expected.area();
        Player target =
                playersInArea(area, player.getUniqueId()).stream()
                        .filter(candidate -> candidate.getUniqueId().equals(targetId))
                        .findFirst()
                        .orElse(null);
        if (target == null) {
            feedback(
                    player,
                    MessageConfig.codeText("ux-p0.spectator-target-gone"),
                    "unavailable",
                    0.8F);
            return;
        }
        String name = target.getName();
        teleportManaged(
                player,
                area,
                target.getLocation(),
                success -> {
                    if (success)
                        feedback(
                                player,
                                MapEditorMessages.SPECTATOR_TELEPORTED_TO_PLAYER.replace(
                                        "%player%", name),
                                "teleported",
                                1.2F);
                });
    }

    private void adjustFlySpeed(@NotNull Player player, float delta) {
        float speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, player.getFlySpeed() + delta));
        player.setFlySpeed(speed);
        SpectatorSession session = sessions.get(player.getUniqueId());
        if (session != null && session.external()) applyExternalControlItems(player, session);
        feedback(
                player,
                MapEditorMessages.SPECTATOR_FLIGHT_SPEED.replace("%speed%", speedText(player)),
                "speed",
                delta > 0 ? 1.25F : 0.8F);
    }

    private static String speedText(@NotNull Player player) {
        return Math.round(player.getFlySpeed() * 100F) + "%";
    }

    private static void feedback(
            @NotNull Player player, @NotNull String message, @NotNull String style, float pitch) {
        player.sendActionBar(
                ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates.render(
                        GuiConfig.text("spectator.feedback." + style),
                        Map.of("%message%", LegacyText.component(message))));
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pitch);
    }

    private boolean isProtectedSpectator(Entity entity) {
        return entity instanceof Player player && isGameSpectator(player.getUniqueId());
    }

    private boolean isSpectatorSource(Entity entity) {
        if (isProtectedSpectator(entity)) return true;
        if (!(entity instanceof Projectile projectile)) return false;
        return projectile.getShooter() instanceof Player player
                && isGameSpectator(player.getUniqueId());
    }

    private List<Player> playersInArea(BaseGameInstance area, UUID viewerId) {
        if (routes.held(viewerId, area)) return List.of();
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !player.getUniqueId().equals(viewerId))
                .filter(
                        player ->
                                area == null
                                        || gameManager.getBasePlayerArea(player.getUniqueId())
                                                == area
                                        || areaOf(player.getUniqueId()) == area)
                .<Player>map(player -> player)
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static int hotbarSlot(String key, int fallback) {
        int slot = GuiConfig.item("spectator.hotbar." + key, Map.of()).slot();
        return slot < 0 ? fallback : slot;
    }

    private static void setHotbarItem(
            PlayerInventory inventory, String key, Map<String, ?> placeholders, String state) {
        GuiConfig.ItemSpec configured =
                GuiConfig.item("spectator.hotbar." + key, state, placeholders);
        if (configured.slot() >= 0 && configured.slot() < 9)
            inventory.setItem(
                    configured.slot(),
                    item(
                            configured.material(),
                            configured.title(),
                            configured.lore(),
                            configured.glint()));
    }

    private static ItemStack item(
            Material material, Component name, List<Component> lore, boolean glint) {
        return ink.ziip.championshipscore.api.gui.GuiMenu.item(material, name, lore, glint);
    }

    private record SpectatorSession(
            UUID uuid, BaseGameInstance area, boolean external, boolean nightVision, UUID token) {
        private SpectatorSession(UUID uuid, BaseGameInstance area, boolean external) {
            this(uuid, area, external, true, UUID.randomUUID());
        }

        private SpectatorSession renew() {
            return new SpectatorSession(uuid, area, external, nightVision, UUID.randomUUID());
        }

        private SpectatorSession withNightVision(boolean value) {
            return new SpectatorSession(uuid, area, external, value, token);
        }
    }

    private record InventorySnapshot(
            ItemStack[] contents, ItemStack[] armor, ItemStack[] extra, SpectatorSnapshot state) {
        private static InventorySnapshot capture(Player player) {
            PlayerInventory inventory = player.getInventory();
            return new InventorySnapshot(
                    cloneItems(inventory.getContents()),
                    cloneItems(inventory.getArmorContents()),
                    cloneItems(inventory.getExtraContents()),
                    SpectatorSnapshot.capture(player));
        }

        private void restore(Player player) {
            PlayerInventory inventory = player.getInventory();
            inventory.setContents(cloneItems(contents));
            inventory.setArmorContents(cloneItems(armor));
            inventory.setExtraContents(cloneItems(extra));
            player.setGameMode(state.mode());
            restoreFlags(player);
        }

        private void restoreFlags(Player player) {
            state.restoreFlags(player);
            state.effects().restore(player);
        }

        private static ItemStack[] cloneItems(ItemStack[] source) {
            ItemStack[] copy = new ItemStack[source.length];
            for (int i = 0; i < source.length; i++)
                copy[i] = source[i] == null ? null : source[i].clone();
            return copy;
        }
    }
}
