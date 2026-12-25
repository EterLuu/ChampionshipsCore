package ink.ziip.championshipscore.worker.routing;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;

import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoEventSignals;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveListener;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.platform.bukkit.text.ChatMessageText;
import ink.ziip.championshipscore.platform.bukkit.text.TeamChatCommandParser;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger;
import ink.ziip.championshipscore.worker.presentation.WorkerMenuService;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerCards;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;

import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import io.papermc.paper.event.player.AsyncChatEvent;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.UUID;

public final class WorkerListener implements BingoObjectiveListener {

    private final Plugin plugin;
    private final java.util.concurrent.ConcurrentMap<UUID, Player> reviving =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentMap<UUID, ChatMessageText.Sender> chat =
            new java.util.concurrent.ConcurrentHashMap<>();

    public void refreshChat(Player player) {
        if (!PlayerStateService.connected(player)) return;
        var id = player.getUniqueId();
        chat.put(id, ChatMessageText.capture(player, registry.playerPresentation(id)));
    }

    private final NamespacedKey cardKey;
    private final WorkerMatchRegistry registry;
    private final PlatformScheduler scheduler;

    public WorkerListener(Plugin plugin, WorkerMatchRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
        this.cardKey = new NamespacedKey(plugin, "bingo_card");
        this.scheduler = new PlatformScheduler(plugin);
    }

    // Folia persists inventory across logins. Purge expired virtual map bindings before
    // the first inventory sync, without disturbing a reconnect to the current match.
    private void removeExpiredCards(Player player) {
        var session = registry.session(player.getUniqueId());
        String current = session == null ? null : session.manifest().matchId() + ":";
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var item = inventory.getItem(slot);
            if (item == null || item.getType() != org.bukkit.Material.FILLED_MAP) continue;
            var binding =
                    item.getPersistentDataContainer()
                            .get(cardKey, org.bukkit.persistence.PersistentDataType.STRING);
            if (binding != null && (current == null || !binding.startsWith(current)))
                inventory.setItem(slot, null);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent event) {
        event.joinMessage(null);
        var player = event.getPlayer();
        UUID id = player.getUniqueId();
        refreshChat(player);
        reviving.remove(id);
        if (PlayerStateService.needsRespawn(player)) {
            reviving.put(id, player);
            var owner = registry.session(id);
            if (owner != null
                    && owner.runtime().survivalRecovery()
                    && owner.state() == MatchState.RUNNING) owner.runtime().death(id);
            PlayerStateService.revive(player, null);
            finishRevival(player);
        } else admit(player);
    }

    private void finishRevival(Player player) {
        UUID id = player.getUniqueId();
        if (reviving.get(id) != player) return;
        if (!plugin.isEnabled() || !PlayerStateService.connected(player)) {
            reviving.remove(id, player);
            return;
        }
        if (PlayerStateService.needsRespawn(player)) {
            Runnable retired = () -> reviving.remove(id, player);
            if (!scheduler.runEntity(player, () -> finishRevival(player), retired)) retired.run();
            return;
        }
        if (!reviving.remove(id, player)) return;
        if (plugin instanceof SpectatorProtocolGateway.AsyncTeleportHost host
                && host.playerPackets() != null) host.playerPackets().recache(player);
        admit(player);
    }

    private void admit(Player player) {
        removeExpiredCards(player);
        var session = registry.session(player.getUniqueId());
        if (session != null && session.isSpectator(player.getUniqueId()))
            session.spectators().applySpectatorState(player);
        registry.onJoin(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChannelReady(PlayerRegisterChannelEvent event) {
        // A proxy can finish registering the client channel after the join snapshot was sent.
        String channel = event.getChannel();
        if (TestTelemetryChannel.NAME.equals(channel)) {
            var session = registry.session(event.getPlayer().getUniqueId());
            if (session != null && (session.testRun() || session.dailyMode()))
                session.audience().replayTelemetry(event.getPlayer());
        } else if (TestTelemetryChannel.BOT_STATE_CHANNEL.equals(channel)) {
            var session = registry.session(event.getPlayer().getUniqueId());
            if (session != null
                    && session.audience()
                            .isAuthorizedBot(
                                    event.getPlayer().getUniqueId(), System.currentTimeMillis()))
                session.audience().replayTelemetry(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        reviving.remove(event.getPlayer().getUniqueId(), event.getPlayer());
        chat.computeIfPresent(
                event.getPlayer().getUniqueId(),
                (id, prior) -> prior.connection() == event.getPlayer() ? null : prior);
        event.quitMessage(null);
        registry.onQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        var sender = registry.session(player.getUniqueId());
        if (sender == null) {
            event.setCancelled(true);
            return;
        }
        event.viewers()
                .removeIf(
                        target ->
                                target instanceof Player viewer
                                        && registry.session(viewer.getUniqueId()) != sender);
        var cached = chat.get(player.getUniqueId());
        if (cached == null || cached.connection() != player) {
            event.setCancelled(true);
            return;
        }
        event.renderer((source, display, message, viewer) -> cached.line(message));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHunger(org.bukkit.event.entity.FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    private boolean protectedPlayer(Player player) {
        var owner = registry.session(player.getUniqueId());
        return owner == null
                || registry.byWorld(player.getWorld().getUID()) != owner
                || registry.isProtectedParticipant(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTransfer(org.bukkit.event.player.PlayerTeleportEvent event) {
        if (event.getTo() == null || event.getTo().getWorld() == null) return;
        var owner = registry.session(event.getPlayer().getUniqueId());
        var target = registry.byWorld(event.getTo().getWorld().getUID());
        if (owner != target || owner == null && !registry.holding(event.getTo().getWorld()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeamMessageCommand(PlayerCommandPreprocessEvent event) {

        String message = TeamChatCommandParser.messageBody(event.getMessage());
        if (message == null) return;
        event.setCancelled(true);
        if (message.isEmpty()) {
            registry.sendConfiguredMessage(event.getPlayer(), "chat.team.usage");
            return;
        }
        registry.sendTeamMessage(event.getPlayer(), Component.text(message));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpectatorInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && registry.isSpectator(player.getUniqueId())) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpectatorInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && registry.isSpectator(player.getUniqueId())) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryMutation(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            registry.requestObserve(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        event.message(null);
        registry.observeAdvancement(event.getPlayer(), event.getAdvancement());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        registry.cancelTeammateTeleports(event.getEntity().getUniqueId());
        Player player = event.getEntity();
        var owner = registry.session(player.getUniqueId());
        if (owner != null
                && owner.runtime().survivalRecovery()
                && owner.state() == MatchState.RUNNING) {
            owner.runtime().death(player.getUniqueId());
            return;
        }
        registry.recoverRespawn(player, true);
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        if (registry.clearsInventoryOnDeath(player)) event.getDrops().clear();
        String cause = BingoEventSignals.resolveDeathCause(player);
        if (cause != null) signal(player, BingoEventTrigger.DIE, cause);
    }

    @Override
    public MovementAuthority movementAuthority() {
        return registry.movementAuthority();
    }

    @Override
    public boolean observes(Player player) {
        return registry.bingo(player.getUniqueId()) != null
                && registry.isRunningPlayer(player.getUniqueId());
    }

    @Override
    public BingoBlockActions blockActions() {
        var session = registry.activeSession();
        return session == null || BingoWorkerRuntime.of(session) == null
                ? null
                : BingoWorkerRuntime.of(session).progress().blocks();
    }

    @Override
    public void signal(Player player, BingoEventTrigger trigger, String param) {
        registry.observeEventSignal(player, trigger.key(), param);
    }

    @Override
    public void distinct(Player player, String bucket, String value) {
        registry.recordEventDistinct(player, bucket, value);
    }

    @Override
    public void count(Player player, String bucket) {
        registry.recordEventCount(player, bucket);
    }

    @Override
    public void requestInventoryScan(Player player) {
        registry.requestObserve(player);
    }

    @Override
    public void checkCampfireNextTick(Player player, Block block) {
        var session = registry.bingo(player.getUniqueId());
        if (session == null) return;
        var progress = BingoWorkerRuntime.of(session).progress();
        var check = progress.capture(player);
        if (check != null)
            scheduler.runEntityLater(
                    player,
                    () -> {
                        if (registry.bingo(player.getUniqueId()) == session
                                && progress.current(check)
                                && org.bukkit.Bukkit.isOwnedByCurrentRegion(block.getLocation())
                                && BingoEventSignals.campfireFilled(block))
                            progress.signal(check, BingoEventTrigger.FILL_CAMPFIRE.key(), "");
                    },
                    1L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedDrop(PlayerDropItemEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedPlace(BlockPlaceEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBreak(BlockBreakEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteract(PlayerInteractEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteractEntity(PlayerInteractEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityTarget(EntityTargetEvent event) {
        if (!(event.getTarget() instanceof Player player) || !protectedPlayer(player)) return;
        event.setCancelled(true);
        event.setTarget(null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedProjectileHit(ProjectileHitEvent event) {
        if (event.getHitEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityBlock(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityInteract(EntityInteractEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInsideBlock(EntityInsideBlockEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedGameEvent(GenericGameEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedArrowPickup(PlayerPickupArrowEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedAttemptPickup(PlayerAttemptPickupItemEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedVehicleEnter(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedVehicleCollision(VehicleEntityCollisionEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRidingMove(org.bukkit.event.player.PlayerMoveEvent event) {
        double centimeters = BingoRidingTravel.distance(event);
        if (centimeters > 0)
            registry.recordRidingMovement(
                    event.getPlayer(),
                    BingoRidingTravel.statistic(event.getPlayer().getVehicle()),
                    centimeters,
                    BingoRidingTravel.Source.PLAYER);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRidingEntityMove(io.papermc.paper.event.entity.EntityMoveEvent event) {
        recordVehicleTravel(event.getEntity(), event.getFrom(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleMove(VehicleMoveEvent event) {
        // Living mounts use EntityMoveEvent; keeping these streams disjoint avoids duplicate
        // credit.
        if (event.getVehicle() instanceof Boat
                || event.getVehicle() instanceof org.bukkit.entity.Minecart)
            recordVehicleTravel(event.getVehicle(), event.getFrom(), event.getTo());
    }

    private void recordVehicleTravel(org.bukkit.entity.Entity vehicle, Location from, Location to) {
        org.bukkit.Statistic statistic = BingoRidingTravel.statistic(vehicle);
        if (statistic == null) return;
        double centimeters = BingoRidingTravel.distance(from, to);
        if (centimeters <= 0) return;
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof Player player)
                registry.recordRidingMovement(
                        player, statistic, centimeters, BingoRidingTravel.Source.VEHICLE);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedArmorStand(PlayerArmorStandManipulateEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketEmpty(PlayerBucketEmptyEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketFill(PlayerBucketFillEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketEntity(PlayerBucketEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedSwapHands(PlayerSwapHandItemsEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedLeash(PlayerLeashEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedShear(PlayerShearEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedUnleash(PlayerUnleashEntityEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedRaidTrigger(RaidTriggerEvent event) {
        if (protectedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && protectedPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedDamageByEntity(EntityDamageByEntityEvent event) {
        UUID attacker = attackerId(event.getDamager());
        if (attacker != null && registry.isProtectedParticipant(attacker)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFinalCountdownMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null || event instanceof org.bukkit.event.player.PlayerTeleportEvent) return;
        var session = registry.session(event.getPlayer().getUniqueId());
        if (session == null) return;
        var access = session.access(event.getPlayer().getUniqueId());
        // Damage is suppressed before play. A player already below the floor cannot
        // settle by gravity, so hand the rescue to the existing entity-thread recovery.
        if (access.playing()
                && !access.runningPlayer()
                && to.getWorld() != null
                && to.getY() < to.getWorld().getMinHeight()) {
            event.getPlayer().setFallDistance(0);
            registry.recoverRespawn(event.getPlayer(), false);
            return;
        }
        if (!access.countdownPlayer() && !access.waitingPlayer()) return;
        if (access.waitingPlayer()) {
            Location held = event.getFrom().clone();
            held.setYaw(to.getYaw());
            held.setPitch(to.getPitch());
            event.setTo(held);
            event.getPlayer().setFallDistance(0);
        } else {
            var owner = registry.session(event.getPlayer().getUniqueId());
            if (owner != null) owner.runtime().constrain(event);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCriterionGrant(PlayerAdvancementCriterionGrantEvent event) {
        if (registry.bingo(event.getPlayer().getUniqueId()) == null
                || !registry.isPlaying(event.getPlayer().getUniqueId())) return;
        NamespacedKey key = event.getAdvancement().getKey();
        if (key != null
                && BingoStarterKitService.conflictingAdvancementKeys().contains(key.getKey())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        var session = registry.bingo(event.getPlayer().getUniqueId());
        var player = event.getPlayer();
        if (session == null) return;
        var role = session.participant(player.getUniqueId());
        if (role == null || !session.connected(player, role)) return;
        BingoWorkerRuntime.of(session).cards().forget(role.uuid());
        if (session.roundPrepared()) BingoWorkerRuntime.of(session).cards().push(player, role);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        var player = event.getPlayer();
        if (reviving.get(player.getUniqueId()) == player) {
            var landing = registry.respawnLocation(event);
            if (landing != null) event.setRespawnLocation(landing);
            return;
        }
        var owner = registry.session(player.getUniqueId());
        if (owner != null
                && owner.runtime().survivalRecovery()
                && owner.state() == MatchState.RUNNING) {
            var viewer = owner.participant(player.getUniqueId());
            if (owner.currentSpectator(viewer)) {
                event.setRespawnLocation(owner.spectatorLocation());
                owner.seats().restoreViewer(player, viewer);
            }
            return;
        }
        Location location = registry.respawnLocation(event);
        if (location == null) return;
        var session = registry.bingo(event.getPlayer().getUniqueId());
        if (session != null)
            BingoWorkerRuntime.of(session).cards().forget(event.getPlayer().getUniqueId());
        event.setRespawnLocation(location);
        if (event.getRespawnReason() != PlayerRespawnEvent.RespawnReason.END_PORTAL)
            registry.recoverRespawn(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCompass(PlayerInteractEvent event) {
        var session = registry.bingo(event.getPlayer().getUniqueId());
        Player player = event.getPlayer();
        if (event.getItem() == null || session == null || !session.owns(player.getUniqueId()))
            return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR
                && action != Action.RIGHT_CLICK_BLOCK
                && action != Action.LEFT_CLICK_AIR
                && action != Action.LEFT_CLICK_BLOCK) return;
        boolean rightClick = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        if (session.isManagedSpectator(player.getUniqueId())) return;
        org.bukkit.Material type = event.getItem().getType();
        if (type != org.bukkit.Material.COMPASS && type != org.bukkit.Material.FILLED_MAP) return;
        if (type == org.bukkit.Material.COMPASS
                && !registry.isRunningPlayer(event.getPlayer().getUniqueId())) return;
        Integer selectedTeam =
                type == org.bukkit.Material.FILLED_MAP
                        ? BingoWorkerRuntime.of(session).cards().boundCardTeam(event.getItem())
                        : null;
        if (type == org.bukkit.Material.FILLED_MAP && selectedTeam == null) return;
        if (type == org.bukkit.Material.FILLED_MAP && !rightClick) return;
        if (action == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null
                && event.getClickedBlock().getType().isInteractable()) return;
        if (type == org.bukkit.Material.FILLED_MAP
                && event.getHand() == EquipmentSlot.HAND
                && isOffhandWeapon(event.getPlayer().getInventory().getItemInOffHand().getType()))
            return;
        event.setCancelled(true);
        // Wait for Folia's use-item acknowledgement without rebinding the click to another match.
        var member = session.participant(player.getUniqueId());
        if (member == null) return;
        var phase = session.state();
        scheduler.runEntityLater(
                player,
                () -> {
                    if (registry.bingo(player.getUniqueId()) != session
                            || session.state() != phase
                            || !session.connected(player, member)
                            || !session.owns(member.uuid())) return;
                    if (selectedTeam == null) session.travel().openTeammates(player);
                    else
                        BingoWorkerRuntime.of(session)
                                .cards()
                                .open(
                                        player,
                                        member,
                                        selectedTeam,
                                        BingoWorkerRuntime.of(session).board());
                },
                1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCompassModeChange(org.bukkit.event.player.PlayerGameModeChangeEvent event) {
        registry.cancelTeammateTeleports(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuClick(InventoryClickEvent event) {
        if (!WorkerMenuService.isReadOnly(event.getView().getTopInventory())) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (PlayerListMenu.click(player, event.getView().getTopInventory(), event.getRawSlot()))
            return;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuDrag(InventoryDragEvent event) {
        if (WorkerMenuService.isReadOnly(event.getView().getTopInventory()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        org.bukkit.inventory.ItemStack item = event.getItemDrop().getItemStack();
        var session = registry.bingo(event.getPlayer().getUniqueId());
        if (session == null || !session.owns(event.getPlayer().getUniqueId())) return;
        if (item.getType() == org.bukkit.Material.COMPASS
                || BingoWorkerRuntime.of(session).cards().boundCardTeam(item) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBoundCardPickup(EntityPickupItemEvent event) {
        var session = registry.byWorld(event.getEntity().getWorld().getUID());
        if (session == null || BingoWorkerRuntime.of(session) == null) return;
        Integer teamId =
                BingoWorkerRuntime.of(session)
                        .cards()
                        .boundCardTeam(event.getItem().getItemStack());
        if (teamId == null) return;
        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        var member = session.participant(player.getUniqueId());
        if (member == null
                || !session.owns(member.uuid())
                || !session.connected(player, member)
                || !WorkerCards.canPickUp(member, teamId)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        UUID attacker = attackerId(event.getDamager());
        if (attacker != null
                && !attacker.equals(victim.getUniqueId())
                && registry.bingo(victim.getUniqueId()) != null
                && registry.isRunningPlayer(victim.getUniqueId())
                && registry.sameTeam(attacker, victim.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        UUID thrower = shooterId(event.getPotion().getShooter());
        if (thrower == null || !registry.isRunningPlayer(thrower)) return;
        for (var entity : event.getAffectedEntities()) {
            if (entity instanceof Player victim
                    && !victim.getUniqueId().equals(thrower)
                    && registry.sameTeam(thrower, victim.getUniqueId()))
                event.setIntensity(victim, 0.0);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAreaEffectCloud(AreaEffectCloudApplyEvent event) {
        AreaEffectCloud cloud = event.getEntity();
        UUID source = shooterId(cloud.getSource());
        if (source == null || !registry.isRunningPlayer(source)) return;
        event.getAffectedEntities()
                .removeIf(
                        entity ->
                                entity instanceof Player victim
                                        && !victim.getUniqueId().equals(source)
                                        && registry.sameTeam(source, victim.getUniqueId()));
    }

    private static UUID attackerId(Entity damager) {
        if (damager instanceof Player player) return player.getUniqueId();
        if (damager instanceof Projectile projectile) return shooterId(projectile.getShooter());
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player player) {
            return player.getUniqueId();
        }
        if (damager instanceof Tameable pet && pet.isTamed()) return pet.getOwnerUniqueId();
        return null;
    }

    private static UUID shooterId(ProjectileSource source) {
        return source instanceof Player player ? player.getUniqueId() : null;
    }

    private static boolean isOffhandWeapon(org.bukkit.Material material) {
        return material == org.bukkit.Material.SHIELD
                || material == org.bukkit.Material.TRIDENT
                || material == org.bukkit.Material.BOW
                || material == org.bukkit.Material.CROSSBOW;
    }
}
