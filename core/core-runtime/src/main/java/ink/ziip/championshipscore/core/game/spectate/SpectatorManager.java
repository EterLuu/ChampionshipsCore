package ink.ziip.championshipscore.core.game.spectate;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.gui.PlayerListMenuConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.presentation.text.SidelineLabels;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorView;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.projectiles.ProjectileSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
    private final Map<UUID, java.util.Optional<ItemStack>> participantControlItems =
            new ConcurrentHashMap<>();

    /** Original helmet for internally eliminated participants (AIR means there was no helmet). */
    private final Map<UUID, ItemStack> participantHelmets = new ConcurrentHashMap<>();

    /** Original physics flag for internally eliminated participants. */
    private final Map<UUID, Boolean> participantNoPhysics = new ConcurrentHashMap<>();

    // Only the synchronous game-owned return may cross the Dodgebolt stands boundary.
    private SpectatorSession respawnMove;
    private SpectatorSession restoring;
    private volatile boolean loaded;
    private final SpectatorMoves teleportRequests = new SpectatorMoves();
    private final SpectatorInventoryRefresh inventoryRefresh;

    public SpectatorManager(@NotNull RuntimePlugin plugin, @NotNull GameManager gameManager) {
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
        if (loaded) return;
        loaded = true;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (Player player : Bukkit.getOnlinePlayers())
            if (routes.area(player.getUniqueId()) != null) prepareExternal(player);
    }

    @Override
    public void unload() {
        loaded = false;
        HandlerList.unregisterAll(this);
        inventoryRefresh.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            SpectatorSession session = sessions.get(player.getUniqueId());
            if (session != null) {
                sessions.remove(player.getUniqueId(), session);
                gameManager.presence().returnToField(player.getUniqueId(), session.area());
                clearOverlay(player, session);
                clearPresentation(player, session.external());
                projectionChanged(player);
            }
            if (PlayerListMenu.owns(player.getOpenInventory().getTopInventory(), this))
                player.closeInventory();
        }
        routes.reset();
        sessions.forEach((id, session) -> gameManager.presence().returnToField(id, session.area()));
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

    @Nullable
    public ArenaSlot<?> areaOf(@NotNull UUID uuid) {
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
        var session = sessions.computeIfPresent(id, (ignored, current) -> current.renew());
        if (session != null) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                clearOverlay(player, session);
                if (session.external())
                    player.getInventory().setItem(hotbarSlot("focus-cycler", 2), null);
                bindControls(player, session);
            }
        }
    }

    /** Called by the routing facade before an external spectator is teleported into an area. */
    public void prepareExternal(@NotNull Player player) {
        if (!loaded) return;
        UUID uuid = player.getUniqueId();
        ArenaSlot<?> area = routes.area(uuid);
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
        if (!applyPresentation(player)) return;
        plugin.getVisibilityManager().clearManualOverrides(uuid);
        CoreMessages.sendActionBar(player, MessageConfig.codeText("spectator.onboard-external"));
    }

    private SpectatorSession prepareParticipant(
            Player player, ArenaSlot<?> area, SidelineReason reason) {
        UUID uuid = player.getUniqueId();
        var current = sessions.get(uuid);
        if (current != null && (current.external() || current.area() != area)) return null;
        if (current != null)
            return gameManager.presence().sideline(uuid, area, reason) ? current : null;
        var snapshot = InventorySnapshot.capture(player);
        ItemStack controlSlot =
                player.getInventory().getItem(hotbarSlot("participant-controls", 8));
        ItemStack helmet = player.getInventory().getHelmet();
        boolean noPhysics = player.getGameMode() != GameMode.SPECTATOR && player.hasNoPhysics();
        if (!gameManager.presence().sideline(uuid, area, reason)) return null;
        snapshots.put(uuid, snapshot);
        participantControlItems.put(
                uuid, java.util.Optional.ofNullable(controlSlot).map(ItemStack::clone));
        participantHelmets.put(uuid, helmet == null ? new ItemStack(Material.AIR) : helmet.clone());
        participantNoPhysics.put(uuid, noPhysics);
        var session = new SpectatorSession(uuid, area, false);
        sessions.put(uuid, session);
        return session;
    }

    /**
     * Moves a competitor into the shared spectator lifecycle, or only updates the reason of one
     * already there. Games call it through their recovery mechanic.
     *
     * <p>They decide when and why, but this manager owns the session, real server mode, passive
     * protection, controls, inventory snapshot and visibility reconciliation.
     */
    public void sideline(
            @NotNull Player player,
            @NotNull ArenaSlot<?> area,
            @NotNull SidelineReason reason,
            @Nullable Location destination) {
        UUID uuid = player.getUniqueId();
        if (!loaded || !area.isCurrentParticipantConnection(area.captureGameGeneration(), player))
            return;
        boolean newlyEntered = !sessions.containsKey(uuid);
        var session = prepareParticipant(player, area, reason);
        if (session == null) return;
        presentParticipant(player, session, newlyEntered, destination);
    }

    private void presentParticipant(
            Player player,
            SpectatorSession session,
            boolean newlyEntered,
            @Nullable Location destination) {
        var uuid = session.uuid();
        var area = session.area();
        if (newlyEntered || player.getGameMode() != GameMode.SPECTATOR) {
            player.closeInventory();
            if (!currentSession(uuid, session) || !applyPresentation(player)) return;
        }
        if (newlyEntered) {
            // Titles belong to the game: a finish place or elimination must stay readable.
            var points = area.playerPoints(uuid);
            if (points > 0)
                CoreMessages.pushToast(
                        player,
                        "spectator-onboard",
                        ComponentTemplates.render(
                                MessageConfig.codeText("spectator.onboard-participant"),
                                Map.of(
                                        "%points%",
                                        Component.text(LegacyText.formatPoints(points)))));
        }
        if (destination != null) teleportManaged(player, area, destination, ignored -> {});
    }

    /** Revoke gameplay now. Only the native changes need to wait for the event to finish. */
    public void scheduleSideline(
            Player player,
            ArenaSlot<?> area,
            SidelineReason reason,
            @Nullable Location destination,
            boolean respawn) {
        long generation = area.captureGameGeneration();
        if (!loaded || !area.isCurrentParticipantConnection(generation, player)) return;
        UUID id = player.getUniqueId();
        boolean newlyEntered = !sessions.containsKey(id);
        var session = prepareParticipant(player, area, reason);
        if (session == null) return;
        var location = destination == null ? null : destination.clone();
        var expected = gameManager.presence().presenceOf(id);
        area.scheduleParticipantRecovery(
                player,
                () -> {
                    if (!currentSession(id, session)) return;
                    if (respawn) {
                        var previous = respawnMove;
                        // The body returns even if a newer decision took over. onRespawn then
                        // lands the player for that decision.
                        if (gameManager.presence().presenceOf(id) == expected)
                            respawnMove = session;
                        try {
                            if (!PlayerStateService.revive(player, plugin.getPlayerPackets()))
                                return;
                        } finally {
                            respawnMove = previous;
                        }
                    }
                    if (!area.isCurrentParticipantConnection(generation, player)
                            || !currentSession(id, session)
                            || gameManager.presence().presenceOf(id) != expected) return;
                    presentParticipant(player, session, newlyEntered, location);
                },
                1L);
    }

    /** Move the old round's internal presentation at the same boundary as the roster claim. */
    public void transferParticipant(UUID id, ArenaSlot<?> from, ArenaSlot<?> to) {
        var session = sessions.get(id);
        if (session == null
                || session.external()
                || session.area() != from
                || (gameManager.getBasePlayerArea(id) != to
                        && gameManager.getNextRoundHoldArea(id) != to)) return;
        var player = Bukkit.getPlayer(id);
        if (player == null || !player.isOnline()) {
            // The quit handler already restored this connection. A later join takes its new role.
            gameManager.presence().returnToField(id, to);
            forget(id);
            return;
        }
        teleportRequests.remove(id);
        inventoryRefresh.forget(id);
        clearOverlay(player, session);
        sessions.replace(
                id,
                session,
                new SpectatorSession(id, to, false, session.nightVision(), UUID.randomUUID()));
    }

    public void onAreaReleased(@NotNull ArenaSlot<?> area) {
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
    public void onParticipantReleased(@NotNull UUID uuid, @NotNull ArenaSlot<?> area) {
        SpectatorSession session = sessions.get(uuid);
        if (session == null || session.area() != area || session.external()) return;
        if (!sessions.remove(uuid, session)) return;
        gameManager.presence().returnToField(uuid, area);
        teleportRequests.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            clearOverlay(player, session);
            clearPresentation(player, false);
            projectionChanged(player);
        }
        // Quit already restored the persisted flags and inventory. Retaining them past ownership
        // can overwrite the next arena's equipment when this UUID reconnects.
        forget(uuid);
    }

    public void beforeParticipantJoin(@NotNull Player player, @NotNull ArenaSlot<?> area) {
        resumeParticipant(player, area, false);
        // The game's reconnect path explicitly chooses a role and can re-enter even if the actual
        // mode never changes.
    }

    /** Keeps a reserved participant protected across reset and reconnect without a lobby detour. */
    public void prepareParticipantTransition(@NotNull Player player, @NotNull ArenaSlot<?> area) {
        if (!loaded || gameManager.getNextRoundHoldArea(player.getUniqueId()) != area) return;
        var session = prepareParticipant(player, area, SidelineReason.WAITING);
        if (session == null) return;
        player.closeInventory();
        if (currentSession(session.uuid(), session)) applyPresentation(player);
    }

    public void openControls(@NotNull Player player) {
        if (!isGameSpectator(player.getUniqueId())) return;
        openPlayerTeleportMenu(player);
    }

    public void openMainMenu(@NotNull Player player) {
        gameManager.openSpectateMenu(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectViewerMode(@NotNull PlayerGameModeChangeEvent event) {
        var current = sessions.get(event.getPlayer().getUniqueId());
        // Release removes the session before restoring the lobby snapshot.
        if (current == restoring || current == null || event.getNewGameMode() == GameMode.SPECTATOR)
            return;
        // Preparation can end an introduction. Live respawns and new bouts must release
        // their previous identity explicitly before changing the native mode.
        if (current.external()
                || current == respawnMove
                || gameManager.presence().presenceOf(current.uuid()).held()
                || switch (current.area().getGameStageEnum()) {
                    case PREPARATION -> current.area().requiresIntroductionSpectator();
                    case PROGRESS, STOPPING, END -> true;
                    default -> false;
                }) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(@NotNull PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        var current = sessions.get(player.getUniqueId());
        if (current != restoring
                && current != null
                && !current.external()
                && event.getNewGameMode() != GameMode.SPECTATOR)
            resumeParticipant(player, current.area());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onStartSpectating(PlayerStartSpectatingEntityEvent event) {
        if (isGameSpectator(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        SpectatorSession expected = sessions.get(player.getUniqueId());
        // A deferred sideline owns both the presentation and the destination after native revival.
        if (expected != null && expected == respawnMove) return;
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            UUID uuid = player.getUniqueId();
                            if (!player.isOnline() || Bukkit.getPlayer(uuid) != player || !loaded)
                                return;
                            if (currentSession(uuid, expected)) {
                                applyPresentation(player);
                                // Vanilla respawn can put an eliminated spectator in the lobby.
                                // Reuse the guarded spectator route, including formal round holds.
                                expected.area().recovery().restoreSpectatorLanding(player);
                            }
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
    public void onFood(org.bukkit.event.entity.FoodLevelChangeEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    private void bindControls(Player player, SpectatorSession session) {
        var packets = plugin.getPlayerPackets();
        if (packets == null) return;
        var slots = controlSlots(session.external());
        if (activeInArea(session.uuid(), session.area())) {
            slots.addAll(session.area().spectatorToolSlots());
            if (session.area().activeSession() != null
                    && (!session.external() || session.area().activeSession().focus().multi()))
                slots.add(hotbarSlot(session.external() ? "focus-cycler" : "teammate-follow", 2));
        }
        slots.add(session.audienceSlot());
        player.getInventory()
                .setItem(
                        session.audienceSlot(),
                        GuiConfig.spectatorView().button(SpectatorView.read(player)));
        packets.bindControls(player, slots, action -> handleControl(player, session, action));
    }

    private void handleControl(
            Player player, SpectatorSession expected, SpectatorControlAction action) {
        if (!currentConnectionSession(player, expected)) return;
        var session = sessions.get(expected.uuid());
        int slot = action.slot();
        if (player.getInventory().getItem(slot) == null) return;
        if (slot == session.audienceSlot()) {
            player.getInventory()
                    .setItem(slot, GuiConfig.spectatorView().button(SpectatorView.cycle(player)));
            plugin.getPlayerPackets().refreshView(player);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, .24f, 1.15f);
            return;
        }
        if (activeInArea(session.uuid(), session.area())
                && session.area().handleSpectatorTool(player, action)) return;
        if (slot == hotbarSlot(session.external() ? "focus-cycler" : "teammate-follow", 2)
                && activeInArea(session.uuid(), session.area())) {
            if (session.external()) cycleLocation(player, session.area(), action);
            else followTeammate(player, session.area());
            return;
        }
        if (!session.external()) {
            if (slot == hotbarSlot("participant-controls", 8))
                openPlayerTeleportMenu(player, session);
            return;
        }
        if (slot == hotbarSlot("night-vision", 0)) toggleNightVision(player, session);
        else if (slot == hotbarSlot("player-teleport", 1)) openPlayerTeleportMenu(player, session);
        else if (slot == hotbarSlot("leave", 5)) {
            if (gameManager.leaveSpectating(player))
                feedback(player, MapEditorMessages.SPECTATOR_LEFT, "left", 0.8F);
        } else if (slot == hotbarSlot("flight-speed", 7))
            adjustFlySpeed(player, action.rightClick() ? -.05F : .05F);
        else if (slot == hotbarSlot("venue-selector", 8)) openMainMenu(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(@NotNull EntityPickupItemEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMount(@NotNull EntityMountEvent event) {
        if (isProtectedSpectator(event.getEntity())) event.setCancelled(true);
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
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        var expected = sessions.get(uuid);
        if (teleportRequests.replaced(player)) teleportRequests.remove(uuid);
        if (!currentSession(uuid, expected)
                || !PlayerStateService.revive(player, plugin.getPlayerPackets())) return;
        applyPresentation(player);
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (PlayerStateService.connected(player)
                                    && currentSession(uuid, expected)
                                    && !PlayerStateService.needsRespawn(player))
                                applyPresentation(player);
                        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        var connected = Bukkit.getPlayer(uuid);
        if (connected != null
                ? connected != event.getPlayer()
                : teleportRequests.replaced(event.getPlayer())) return;
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        SpectatorSession session = sessions.get(uuid);
        if (session != null) {
            clearOverlay(event.getPlayer(), session);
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
                    ItemStack control = originalControl(uuid);
                    event.getPlayer()
                            .getInventory()
                            .setItem(hotbarSlot("participant-controls", 8), control);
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
            gameManager.presence().returnToField(uuid, session.area());
        if (session == null) {
            plugin.getVisibilityManager().clearManualOverrides(uuid);
            return;
        }
        player.closeInventory();
        clearOverlay(player, session);
        clearPresentation(player, session.external());
        session.area().publishTestState(player);
        forget(uuid);
        projectionChanged(player);
    }

    /**
     * Returns an internally eliminated participant to live play without touching their game
     * inventory. External spectators must continue to use {@link #leavePresentation(Player)} so
     * their pre-spectate inventory snapshot is restored instead.
     */
    public void resumeParticipant(@NotNull Player player, @NotNull ArenaSlot<?> area) {
        resumeParticipant(player, area, true);
    }

    private void resumeParticipant(Player player, ArenaSlot<?> area, boolean publish) {
        UUID uuid = player.getUniqueId();
        SpectatorSession session = sessions.get(uuid);
        if (session == null || session.external() || session.area() != area) return;
        if (!releaseParticipant(player, session, publish)) return;
        projectionChanged(player);
        plugin.getVisibilityManager().clearManualOverrides(uuid);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    /** Move before releasing the managed spectator. A cancelled teleport keeps the role intact. */
    public void respawnParticipant(
            Player player,
            ArenaSlot<?> area,
            long generation,
            BooleanSupplier moveWhileHidden,
            GameMode targetMode,
            Runnable equipAtDestination) {
        UUID uuid = player.getUniqueId();
        if (!area.isCurrentParticipantConnection(generation, player)) return;
        var expected = sessions.get(uuid);
        if (expected != null && (expected.external() || expected.area() != area)) return;
        if (expected == null && isGameSpectator(uuid)) return;
        var stage = area.getGameStageEnum();
        BooleanSupplier valid =
                () ->
                        area.isCurrentParticipantConnection(generation, player)
                                && area.getGameStageEnum() == stage;
        var previousMove = respawnMove;
        respawnMove = expected;
        try {
            player.setFallDistance(0F);
            plugin.getMovementAuthority().setVelocity(player, new org.bukkit.util.Vector(), 5);
            if (!moveWhileHidden.getAsBoolean()) return;
        } finally {
            respawnMove = previousMove;
        }
        if (!valid.getAsBoolean() || sessions.get(uuid) != expected) return;
        Runnable restore =
                () -> {
                    if (!valid.getAsBoolean()
                            || sessions.get(uuid) != expected
                            || expected != null && expected == restoring) return;
                    var rollback =
                            expected != null && snapshots.containsKey(uuid)
                                    ? InventorySnapshot.capture(player)
                                    : null;
                    var previous = restoring;
                    restoring = expected;
                    boolean committed = false;
                    try {
                        if (expected != null) restoreParticipantState(player);
                        if (targetMode != null) player.setGameMode(targetMode);
                        if (!valid.getAsBoolean()
                                || sessions.get(uuid) != expected
                                || targetMode != null && player.getGameMode() != targetMode) return;
                        equipAtDestination.run();
                        if (!valid.getAsBoolean()
                                || sessions.get(uuid) != expected
                                || targetMode != null && player.getGameMode() != targetMode) return;
                        if (expected != null && !releaseParticipant(player, expected, true)) return;
                        committed = true;
                        if (expected != null) {
                            projectionChanged(player);
                            plugin.getVisibilityManager().clearManualOverrides(uuid);
                        }
                    } finally {
                        restoring = previous;
                        if (!committed
                                && expected != null
                                && valid.getAsBoolean()
                                && sessions.get(uuid) == expected) {
                            if (rollback != null) {
                                rollback.restoreInventory(player);
                                rollback.restoreFlags(player);
                            }
                            enforcePassiveState(player, expected);
                            if (player.getGameMode() != GameMode.SPECTATOR)
                                resumeParticipant(player, area);
                            projectionChanged(player);
                        }
                    }
                };
        if (expected == null) restore.run();
        else plugin.getVisibilityManager().deferReconciliation(uuid, restore);
    }

    private ItemStack originalControl(UUID id) {
        return participantControlItems
                .getOrDefault(id, java.util.Optional.empty())
                .map(ItemStack::clone)
                .orElse(null);
    }

    private static ItemStack originalItem(ItemStack original) {
        return original == null || original.getType().isAir() ? null : original.clone();
    }

    private void restoreParticipantState(Player player) {
        UUID uuid = player.getUniqueId();
        clearPassiveState(player);
        var snapshot = snapshots.get(uuid);
        if (snapshot != null) snapshot.restoreFlags(player);
        if (participantHelmets.containsKey(uuid))
            player.getInventory().setHelmet(originalItem(participantHelmets.get(uuid)));
        Boolean previousNoPhysics = participantNoPhysics.get(uuid);
        if (previousNoPhysics != null) player.setNoPhysics(previousNoPhysics);
        player.getInventory().setItem(hotbarSlot("participant-controls", 8), originalControl(uuid));
    }

    private boolean releaseParticipant(Player player, SpectatorSession session, boolean publish) {
        UUID uuid = player.getUniqueId();
        var area = session.area();
        if (!sessions.remove(uuid, session)) return false;
        gameManager.presence().returnToField(uuid, area);
        if (publish) area.publishTestState(player);
        clearOverlay(player, session);
        inventoryRefresh.forget(uuid);
        teleportRequests.remove(uuid);
        player.closeInventory();
        if (restoring != session) restoreParticipantState(player);
        participantHelmets.remove(uuid);
        participantControlItems.remove(uuid);
        participantNoPhysics.remove(uuid);
        snapshots.remove(uuid);
        return true;
    }

    /** A transfer can only route the external admission that requested it. */
    public java.util.function.BooleanSupplier captureExternalAdmission(UUID id, ArenaSlot<?> area) {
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
    public void releaseExternal(Player player, ArenaSlot<?> expected) {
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
            gameManager.presence().returnToField(uuid, removed.area());
        snapshots.remove(uuid);
        participantControlItems.remove(uuid);
        participantHelmets.remove(uuid);
        participantNoPhysics.remove(uuid);
        plugin.getVisibilityManager().clearManualOverrides(uuid);
    }

    private ArenaSlot<?> destinationArea(Location at, ArenaSlot<?> previous) {
        if (at == null || at.getWorld() == null) return null;
        var world = at.getWorld().getName();
        if (previous != null
                && !previous.isDisposed()
                && previous.eventWorlds().contains(world)
                && (!previous.notInArea(at) || previous.isSpectatorLocationAllowed(at)))
            return previous;
        ArenaSlot<?> fallback = null;
        for (var area : gameManager.getSpectatableInstances()) {
            if (area.isRemoteExecution()
                    || area.isDisposed()
                    || !area.eventWorlds().contains(world)) continue;
            if (!area.notInArea(at) || area.isSpectatorLocationAllowed(at)) return area;
            if (fallback == null || previous == area) fallback = area;
        }
        return fallback;
    }

    static Location freeDestination(ArenaSlot<?> area, Location requested) {
        if (area.getGameTypeEnum() != GameTypeEnum.Dodgebolt
                || area.isIntroductionPhase()
                || area.isSpectatorLocationAllowed(requested)) return requested;
        var stands = area.getSpectatorSpawnLocation();
        return stands != null && area.isSpectatorLocationAllowed(stands) ? stands.clone() : null;
    }

    /** Validate before moving. A cancelled teleport must never create a spectator admission. */
    public void guardTeleport(PlayerTeleportEvent event) {
        if (!loaded || event.isCancelled() || event.getTo() == null) return;
        var player = event.getPlayer();
        var actor = gameManager.presence().presenceOf(player.getUniqueId());
        if (actor.held() || actor.competitor() && !actor.spectating()) return;
        if (actor.competitor()
                && respawnMove != null
                && sessions.get(player.getUniqueId()) == respawnMove
                && respawnMove.area() == actor.area()) return;
        var target =
                actor.competitor() ? actor.area() : destinationArea(event.getTo(), actor.area());
        if (target == null) return;
        if (target != actor.area() && !gameManager.canJoinSpectatorArea(player, target)) {
            event.setCancelled(true);
            return;
        }
        if (!target.eventWorlds().contains(event.getTo().getWorld().getName())) return;
        var destination = freeDestination(target, event.getTo());
        if (destination == null) event.setCancelled(true);
        else if (destination != event.getTo()) event.setTo(destination);
    }

    /**
     * Also handles non-command world changes. Never claim an active participant or a round hold.
     */
    public void arrived(Player player, Location destination) {
        if (!loaded || destination == null || destination.getWorld() == null) return;
        UUID id = player.getUniqueId();
        var actor = gameManager.presence().presenceOf(id);
        if (actor.competitor() || actor.held()) return;
        var area = destinationArea(destination, actor.area());
        if (area == null) {
            if (actor.external()
                    && !actor.area().eventWorlds().contains(destination.getWorld().getName())) {
                actor.area().releaseCountdownViewer(player);
                actor.area().detachSpectator(player);
                routes.clear(id, actor.area());
                player.sendMessage(LegacyText.component(MapEditorMessages.SPECTATOR_LEFT));
            }
            return;
        }
        if (actor.area() != area) {
            if (!gameManager.canJoinSpectatorArea(player, area)) {
                area.recovery().teleportToLobby(player);
                return;
            }
            routes.arrived(player, area);
        } else if (player.getGameMode() != GameMode.SPECTATOR) refreshPresentation(player);
        var safe = freeDestination(area, destination);
        if (safe != null && safe != destination) rescueManaged(player, area, safe);
    }

    /** Gameplay routes deliberately skip managed spectators, so enforce free flight here. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void guardFreeFlight(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent
                || event.getTo() == null
                || !event.hasChangedPosition()) return;
        var viewer = event.getPlayer();
        var area = areaOf(viewer.getUniqueId());
        if (area == null
                || area.getGameTypeEnum() != GameTypeEnum.Dodgebolt
                || viewer.getGameMode() != GameMode.SPECTATOR
                || viewer.getSpectatorTarget() != null) return;
        var safe = freeDestination(area, event.getTo());
        if (safe == null) event.setCancelled(true);
        else if (safe != event.getTo()) event.setTo(safe);
    }

    /** Prefers a live participant in the same instance over the arena's spectator anchor. */
    public org.bukkit.Location defaultDestination(Player viewer, ArenaSlot<?> area) {
        if (area.getGameTypeEnum() == GameTypeEnum.Dodgebolt)
            return area.getSpectatorSpawnLocation();
        // During preparation roster admission can precede the move out of the lobby.
        var worlds = area.eventWorlds();
        List<Player> targets =
                playersInArea(area, viewer.getUniqueId()).stream()
                        .filter(target -> worlds.contains(target.getWorld().getName()))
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

    /** Repeated below-world movement must not supersede an in-flight rescue every tick. */
    public void rescueManaged(Player player, ArenaSlot<?> area, org.bukkit.Location safe) {
        if (!teleportRequests.containsKey(player.getUniqueId()))
            teleportManaged(player, area, safe, ignored -> {});
    }

    /** Preloads chunks before checking the current connection, session and latest request. */
    public void teleportManaged(
            @NotNull Player player,
            ArenaSlot<?> expectedArea,
            @NotNull org.bukkit.Location destination,
            @NotNull java.util.function.Consumer<Boolean> completion) {
        teleportManaged(player, expectedArea, destination, () -> true, completion);
    }

    private void teleportManaged(
            Player player,
            ArenaSlot<?> expectedArea,
            org.bukkit.Location destination,
            BooleanSupplier validTarget,
            java.util.function.Consumer<Boolean> completion) {
        UUID uuid = player.getUniqueId();
        SpectatorSession expected = sessions.get(uuid);
        if (!loaded
                || expected == null
                || expected.area() != expectedArea
                || routes.held(uuid, expectedArea)) return;
        var generation = teleportScope(expected);
        BooleanSupplier admission =
                expected.external() ? captureExternalAdmission(uuid, expectedArea) : () -> true;
        teleportRequests.start(
                plugin,
                player,
                destination.clone(),
                () ->
                        loaded
                                && generation.getAsBoolean()
                                && admission.getAsBoolean()
                                && currentConnectionSession(player, expected),
                validTarget,
                () -> applyPresentation(player),
                completion);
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

    private boolean applyPresentation(@NotNull Player player) {
        SpectatorSession session = sessions.get(player.getUniqueId());
        if (!currentSession(player.getUniqueId(), session)) return false;
        try {
            enforcePassiveState(player, session);
        } catch (RuntimeException failure) {
            if (sessions.get(session.uuid()) == session) rollbackEntry(player, session);
            throw failure;
        }
        if (sessions.get(session.uuid()) != session) return false;
        if (player.getGameMode() != GameMode.SPECTATOR) {
            rollbackEntry(player, session);
            return false;
        }
        if (session.area() != null) session.area().publishTestState(player);
        // External spectators have no game-owned inventory. Internal eliminated participants
        // such as Bingo players retain their read-only cards and receive the control compass.
        if (session.external()) player.getInventory().clear();
        ensureSpectatorHelmet(player);
        if (session.external()) {
            applyExternalControlItems(player, session);
        } else {
            setHotbarItem(player.getInventory(), "participant-controls", Map.of(), null);
        }
        if (activeInArea(session.uuid(), session.area()))
            session.area().applyManagedSpectatorPresentation(player);
        refreshTool(player, session);
        bindControls(player, session);
        plugin.getVisibilityManager().reconcilePlayer(player.getUniqueId());
        return true;
    }

    private void rollbackEntry(Player player, SpectatorSession session) {
        var snapshot = snapshots.get(session.uuid());
        forget(session.uuid());
        if (session.external()) routes.clear(session.uuid(), session.area());
        if (snapshot != null) {
            snapshot.restoreInventory(player);
            snapshot.restoreFlags(player);
        }
        projectionChanged(player);
        plugin.getVisibilityManager().reconcilePlayer(session.uuid());
    }

    private void clearPresentation(@NotNull Player player, boolean restoreSnapshot) {
        InventorySnapshot snapshot = snapshots.get(player.getUniqueId());
        clearPassiveState(player);
        if (restoreSnapshot && snapshot != null) {
            snapshot.restore(player);
            PlayerStateService.restored(player);
            return;
        }
        // A damage or world transfer grace period must not become permanent lobby protection.
        restoreParticipantHelmet(player);
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
        if (snapshot != null) snapshot.restoreFlags(player);
        clearLobbyFlags(player);
        if (player.getGameMode() == GameMode.ADVENTURE) PlayerStateService.restored(player);
        Boolean previousNoPhysics = participantNoPhysics.remove(player.getUniqueId());
        if (previousNoPhysics != null) player.setNoPhysics(previousNoPhysics);
    }

    static void clearLobbyFlags(Player player) {
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setInvulnerable(false);
        player.setCollidable(true);
    }

    private void clearPassiveState(@NotNull Player player) {
        SpectatorStateService.clear(player);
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
                plugin,
                player,
                this,
                PlayerListMenuConfig.spectatorPlayers(),
                Map.of("%empty%", MessageConfig.codeText("spectator.list-empty")),
                GuiConfig.spectatorView(),
                () -> currentConnectionSession(player, expected),
                () ->
                        playersInArea(expected.area(), player.getUniqueId()).stream()
                                .map(target -> menuTarget(target, viewerTeam, expected.area()))
                                .toList(),
                targetId -> selectPlayerTarget(player, expected, targetId));
    }

    private PlayerListMenu.Target menuTarget(
            Player target, ChampionshipTeam viewerTeam, ArenaSlot<?> area) {
        var id = target.getUniqueId();
        var role = gameManager.presence().presenceOf(id).displayRole();
        var team =
                role == SpectatorRole.GUEST
                        ? null
                        : plugin.getTeamManager().getTeamByPlayer(target);
        boolean teammate = viewerTeam != null && viewerTeam.equals(team);
        var badge = targetBadge(id, teammate);
        var name = target.getName();
        var label =
                role.watching()
                        ? Component.textOfChildren(
                                LegacyText.component(badge), Component.text(name, role.color()))
                        : targetLabel(badge, name, team);
        var match = area.activeSession();
        int arena = match == null || role == SpectatorRole.GUEST ? -1 : match.focusArena(id);
        return new PlayerListMenu.Target(
                id,
                Map.of("%player%", label),
                role,
                name,
                team == null ? "" : team.getName(),
                team == null
                        ? null
                        : Component.text(team.getName(), TeamColors.parse(team.getColorCode())),
                teammate,
                arena);
    }

    static Component targetLabel(String badge, String name, ChampionshipTeam team) {
        var label = Component.text(name);
        if (team != null) label = label.color(TeamColors.parse(team.getColorCode()));
        return Component.empty().append(LegacyText.component(badge)).append(label);
    }

    String targetBadge(UUID target, boolean teammate) {
        var sideline = gameManager.presence().presenceOf(target).sideline();
        if (sideline != null) return SidelineLabels.badge(sideline);
        if (isGameSpectator(target)) return MessageConfig.codeText("spectator.viewer-badge");
        return teammate ? MessageConfig.codeText("spectator.teammate-badge") : "";
    }

    private void selectPlayerTarget(Player player, SpectatorSession expected, UUID targetId) {
        if (!currentConnectionSession(player, expected)) return;
        ArenaSlot<?> area = expected.area();
        Player target =
                playersInArea(area, player.getUniqueId()).stream()
                        .filter(candidate -> candidate.getUniqueId().equals(targetId))
                        .findFirst()
                        .orElse(null);
        if (target == null) {
            feedback(player, MessageConfig.codeText("spectator.target-gone"), "unavailable", 0.8F);
            return;
        }
        String name = target.getName();
        teleportManaged(
                player,
                area,
                target.getLocation(),
                () ->
                        Bukkit.getPlayer(target.getUniqueId()) == target
                                && target.isOnline()
                                && !target.isDead()
                                && activeInArea(target.getUniqueId(), area),
                success -> {
                    if (success) {
                        if (area != null
                                && area.activeSession() != null
                                && area.isGameplayParticipant(targetId))
                            area.activeSession()
                                    .focus()
                                    .select(
                                            player.getUniqueId(),
                                            new SpectatorFocus(-1, null, targetId));
                        if (plugin.getSidebarManager() != null)
                            plugin.getSidebarManager().invalidate(player);
                        feedback(
                                player,
                                MapEditorMessages.SPECTATOR_TELEPORTED_TO_PLAYER.replace(
                                        "%player%", name),
                                "teleported",
                                1.2F);
                    }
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

    private void clearOverlay(Player player, SpectatorSession session) {
        var match = session.area().activeSession();
        if (match != null) {
            match.focus().forget(player.getUniqueId());
            match.clearSpectatorOverlay(player);
        }
        if (!session.external()) {
            restoreTool(player, session.audienceSlot());
            restoreTool(player, hotbarSlot("teammate-follow", 2));
            for (int index : session.area().spectatorToolSlots()) restoreTool(player, index);
        }
    }

    private void restoreTool(Player player, int index) {
        var snapshot = snapshots.get(player.getUniqueId());
        if (snapshot != null && index >= 0 && index < snapshot.contents().length) {
            var previous = snapshot.contents()[index];
            player.getInventory().setItem(index, previous == null ? null : previous.clone());
        }
    }

    private void refreshTool(Player player, SpectatorSession session) {
        var match = session.area().activeSession();
        if (match == null || !activeInArea(session.uuid(), session.area())) return;
        if (session.external()) {
            if (match.focus().multi())
                setHotbarItem(player.getInventory(), "focus-cycler", Map.of(), null);
        } else if (!match.focus().teammates(session.uuid()).isEmpty())
            setHotbarItem(player.getInventory(), "teammate-follow", Map.of(), null);
        else restoreTool(player, hotbarSlot("teammate-follow", 2));
    }

    /**
     * Copies are separate admissions. Reading a nearby court never moves the viewer's roster claim.
     */
    List<ArenaSlot<?>> copies(Player viewer, ArenaSlot<?> home) {
        var type = home.getGameTypeEnum();
        if (!type.pairedCopies()) return List.of(home);
        var copies = new java.util.ArrayList<ArenaSlot<?>>();
        for (var candidate : home.activeSession().focus().activeCopies()) {
            if (candidate.activeSession() == null
                    || candidate.getParticipantUniqueIds().isEmpty()
                    || !java.util.Objects.equals(candidate.getWorldName(), home.getWorldName())
                    || !gameManager.canJoinSpectatorArea(viewer, candidate)) continue;
            copies.add(candidate);
        }
        copies.sort(Comparator.comparingInt(ArenaSlot::getCopyIndex));
        return copies;
    }

    public ArenaSlot<?> focusArea(Player viewer, ArenaSlot<?> home) {
        var session = sessions.get(viewer.getUniqueId());
        if (session == null
                || !session.external()
                || home != session.area()
                || !home.getGameTypeEnum().pairedCopies()
                || home.activeSession() == null
                || !activeInArea(session.uuid(), home)) return home;
        var resolver = home.activeSession().focus();
        if (resolver.selected(session.uuid()) != null) {
            resolver.resolve(viewer, true);
            if (resolver.selected(session.uuid()) != null) return home;
        }
        var at = viewer.getLocation();
        if (!home.notInArea(at)) return home;
        var nearest = home;
        double best = Double.POSITIVE_INFINITY;
        for (var copy : copies(viewer, home)) {
            if (!copy.notInArea(at)) return copy;
            var spawn = copy.getSpectatorSpawnLocation();
            if (spawn == null || !java.util.Objects.equals(at.getWorld(), spawn.getWorld()))
                continue;
            double distance = spawn.distanceSquared(at);
            if (distance < best) {
                nearest = copy;
                best = distance;
            }
        }
        return nearest;
    }

    record Court(
            ArenaSlot<?> area, SpectatorFocusResolver.Destination destination, long generation) {}

    List<Court> courts(Player player, ArenaSlot<?> home) {
        var result = new java.util.ArrayList<Court>();
        for (var copy : copies(player, home)) {
            var match = copy.activeSession();
            if (match != null)
                for (var destination : match.focus().destinations())
                    result.add(new Court(copy, destination, copy.captureGameGeneration()));
        }
        return result;
    }

    void visitCourt(Player viewer, Court court) {
        var target = court.area();
        if (target.captureGameGeneration() != court.generation() || target.activeSession() == null)
            return;
        if (target.isManagedSpectator(viewer)) {
            visit(viewer, target, court.destination());
            return;
        }
        if (routes.select(viewer, target, court.destination().location())
                && target.activeSession() != null) {
            var pin =
                    new SpectatorFocus(
                            court.destination().arena(), court.destination().team(), null);
            target.activeSession().focus().select(viewer.getUniqueId(), pin);
            switched(viewer, focusStatus(pin));
        }
    }

    public SpectatorFocus focus(Player viewer, ArenaSlot<?> area) {
        var id = viewer.getUniqueId();
        var session = sessions.get(id);
        var match = area.activeSession();
        if (session == null
                || match == null
                || !activeInArea(id, session.area())
                || (session.area() != area && focusArea(viewer, session.area()) != area))
            return SpectatorFocus.OVERVIEW;
        var inspected = match.inspectedTeam(id);
        if (inspected != null) return new SpectatorFocus(-1, inspected, null);
        return match.focus().resolve(viewer, session.external());
    }

    public void showFocus(Player player, SpectatorFocus focus) {
        var session = sessions.get(player.getUniqueId());
        if (session == null) return;
        if (!session.external()) refreshTool(player, session);
        if (focus.player() == null && !focus.equals(SpectatorFocus.OVERVIEW))
            CoreMessages.spectatorStatus(player, focusStatus(focus));
    }

    private Component focusStatus(SpectatorFocus focus) {
        Component label;
        if (focus.team() != null) label = Component.text(focus.team().getName());
        else label = Component.text(MessageConfig.codeText("spectator.focus-overview"));
        if (focus.arena() >= 0) {
            var region =
                    ComponentTemplates.render(
                            MessageConfig.codeText("spectator.focus-area"),
                            Map.of("%area%", Component.text(focus.arena() + 1)));
            label =
                    focus.team() == null
                            ? region
                            : region.append(Component.text(" · ")).append(label);
        }
        return ComponentTemplates.render(
                MessageConfig.codeText("spectator.focus-status"), Map.of("%focus%", label));
    }

    /** Tells focused viewers about an award; its recipients already have their own feedback. */
    public void notifyScore(ArenaSlot<?> area, ChampionshipTeam team, UUID earner, double points) {
        var match = area.activeSession();
        if (match == null) return;
        int arena = earner == null ? -1 : match.focusArena(earner);
        forFocused(
                area,
                focus -> team.equals(focus.team()) || (arena >= 0 && arena == focus.arena()),
                viewer -> {
                    UUID id = viewer.getUniqueId();
                    if (earner == null ? team.getMembers().contains(id) : earner.equals(id)) return;
                    CoreMessages.pushToast(
                            viewer,
                            "spectator-score",
                            ComponentTemplates.render(
                                    MessageConfig.codeText("spectator.focus-score"),
                                    Map.of(
                                            "%team%",
                                            LegacyText.legacyComponent(team.getColoredName()),
                                            "%points%",
                                            Component.text(LegacyText.formatPoints(points)))));
                    CoreMessages.spectatorScoreCues(id).forEach(cue -> cue.play(viewer));
                });
    }

    public void forFocused(
            ArenaSlot<?> area,
            java.util.function.Predicate<SpectatorFocus> selected,
            java.util.function.Consumer<Player> send) {
        for (var session : sessions.values()) {
            if (session.area().getGameTypeEnum() != area.getGameTypeEnum()
                    || !activeInArea(session.uuid(), session.area())) continue;
            Player viewer = Bukkit.getPlayer(session.uuid());
            if (viewer == null || !viewer.isOnline() || focusArea(viewer, session.area()) != area)
                continue;
            var focus = focus(viewer, area);
            if (selected.test(focus)) send.accept(viewer);
        }
    }

    private void followTeammate(Player player, ArenaSlot<?> area) {
        var match = area.activeSession();
        if (match == null) return;
        var id = player.getUniqueId();
        var roster = match.focus().teammates(id);
        if (roster.isEmpty()) return;
        var chosen = match.focus().selected(id);
        int index =
                chosen == null || chosen.player() == null ? -1 : roster.indexOf(chosen.player());
        var target = Bukkit.getPlayer(roster.get((index + 1) % roster.size()));
        if (target == null || !match.isGameplayParticipant(target)) return;
        int bout = match.boutIndex();
        teleportManaged(
                player,
                area,
                target.getLocation(),
                () ->
                        match.current()
                                && bout == match.boutIndex()
                                && Bukkit.getPlayer(target.getUniqueId()) == target
                                && !target.isDead()
                                && match.isGameplayParticipant(target),
                success -> {
                    if (!success || !match.current() || !match.isGameplayParticipant(target))
                        return;
                    match.focus().select(id, new SpectatorFocus(-1, null, target.getUniqueId()));
                    switched(player);
                });
    }

    public void cycleLocation(Player player, ArenaSlot<?> area, SpectatorControlAction action) {
        var match = area.activeSession();
        if (match == null || !match.focus().multi() || !area.isManagedSpectator(player)) return;
        boolean menu = action.rightClick() || action.inventoryClick();
        if (area.getGameTypeEnum().pairedCopies() && !menu) {
            var options = courts(player, area);
            if (options.isEmpty()) return;
            var showing = focusArea(player, area);
            int active = focus(player, showing).arena();
            int index = -1;
            for (int i = 0; i < options.size(); i++) {
                var option = options.get(i);
                if (option.area() == showing && option.destination().arena() == active) index = i;
            }
            visitCourt(player, options.get((index + 1) % options.size()));
            return;
        }
        if (menu) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, .24f, 1.1f);
            gameManager.openSpectatorLocations(player, area);
            return;
        }
        var next = match.focus().next(focus(player, area).arena());
        if (next != null) visit(player, area, next);
    }

    void visit(Player player, ArenaSlot<?> area, SpectatorFocusResolver.Destination destination) {
        var match = area.activeSession();
        if (match == null || destination.location() == null) return;
        teleportManaged(
                player,
                area,
                destination.location(),
                () -> match.current() && match.focus().destinations().contains(destination),
                success -> {
                    if (!success || !match.current()) return;
                    var next = new SpectatorFocus(destination.arena(), destination.team(), null);
                    match.focus().select(player.getUniqueId(), next);
                    switched(
                            player,
                            destination.arena() < 0
                                    ? LegacyText.component(
                                            MessageConfig.codeText("spectator.focus-hub"))
                                    : focusStatus(next));
                });
    }

    public void switched(Player player, Component text) {
        CoreMessages.sendActionBar(player, text);
        switched(player);
    }

    private void switched(Player player) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, .24f, 1.15f);
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidate(player);
    }

    private static void feedback(
            @NotNull Player player, @NotNull String message, @NotNull String style, float pitch) {
        CoreMessages.sendActionBar(
                player,
                ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates.render(
                        GuiConfig.text("spectator.feedback." + style),
                        Map.of("%message%", LegacyText.component(message))));
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.26F, pitch);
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

    // A hold keeps the managed flight and controls, but the old game's tools and targets expire.
    private boolean activeInArea(UUID id, ArenaSlot<?> area) {
        return area != null && gameManager.presence().activeMatchOf(id) == area;
    }

    private List<Player> playersInArea(ArenaSlot<?> area, UUID viewerId) {
        if (area != null && !activeInArea(viewerId, area)) return List.of();
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !player.getUniqueId().equals(viewerId))
                .filter(player -> area == null || activeInArea(player.getUniqueId(), area))
                .<Player>map(player -> player)
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static java.util.Set<Integer> controlSlots(boolean external) {
        var reserved = new java.util.HashSet<Integer>();
        if (external) {
            reserved.add(hotbarSlot("night-vision", 0));
            reserved.add(hotbarSlot("player-teleport", 1));
            reserved.add(hotbarSlot("leave", 5));
            reserved.add(hotbarSlot("flight-speed", 7));
            reserved.add(hotbarSlot("venue-selector", 8));
        } else reserved.add(hotbarSlot("participant-controls", 8));
        return reserved;
    }

    private static int resolveAudienceSlot(ArenaSlot<?> area, boolean external) {
        var reserved = controlSlots(external);
        reserved.addAll(area.spectatorToolSlots());
        reserved.add(hotbarSlot(external ? "focus-cycler" : "teammate-follow", 2));
        return SpectatorView.buttonSlot(
                GuiConfig.integer("spectator.hotbar.audience.slot", 3), reserved);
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
        return ink.ziip.championshipscore.core.gui.GuiMenu.item(material, name, lore, glint);
    }

    private record SpectatorSession(
            UUID uuid,
            ArenaSlot<?> area,
            boolean external,
            boolean nightVision,
            UUID token,
            int audienceSlot) {
        private SpectatorSession(
                UUID uuid, ArenaSlot<?> area, boolean external, boolean nightVision, UUID token) {
            this(uuid, area, external, nightVision, token, resolveAudienceSlot(area, external));
        }

        private SpectatorSession(UUID uuid, ArenaSlot<?> area, boolean external) {
            this(uuid, area, external, true, UUID.randomUUID());
        }

        private SpectatorSession renew() {
            return new SpectatorSession(uuid, area, external, nightVision, UUID.randomUUID());
        }

        private SpectatorSession withNightVision(boolean value) {
            return new SpectatorSession(uuid, area, external, value, token, audienceSlot);
        }
    }
}
