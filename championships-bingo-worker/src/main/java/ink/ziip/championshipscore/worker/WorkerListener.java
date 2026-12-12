package ink.ziip.championshipscore.worker;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoEventSignals;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoNameTagObjective;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.text.ChatMessageText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.platform.bukkit.text.TeamChatCommandParser;

import io.papermc.paper.event.entity.EntityCompostItemEvent;
import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Boat;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.CraftItemEvent;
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
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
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
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionType;
import org.bukkit.projectiles.ProjectileSource;

import java.util.UUID;

final class WorkerListener implements Listener {

    private final WorkerMatchRegistry registry;
    private final PlatformScheduler scheduler;
    private final WorkerChatService chat;

    WorkerListener(Plugin plugin, WorkerMatchRegistry registry, WorkerChatService chat) {
        this.registry = registry;
        this.scheduler = new PlatformScheduler(plugin);
        this.chat = chat;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerPresentation presentation = registry.playerPresentation(player.getUniqueId());
        event.joinMessage(
                Component.translatable(
                        "multiplayer.player.joined", presentation.identity(player.getName())));
        registry.onJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        PlayerPresentation presentation = registry.playerPresentation(player.getUniqueId());
        event.quitMessage(
                Component.translatable(
                        "multiplayer.player.left", presentation.identity(player.getName())));
        registry.onQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        PlayerPresentation presentation = registry.playerPresentation(player.getUniqueId());
        event.renderer(
                (source, sourceDisplayName, message, viewer) ->
                        presentation.chatLine(
                                player.getName(), ChatMessageText.format(player, message)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void publishCrossServerChat(AsyncChatEvent event) {
        chat.publish(event.getPlayer(), event.message());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeamMessageCommand(PlayerCommandPreprocessEvent event) {
        if (registry.nativeTeamMutationSupported()) return;
        String message = TeamChatCommandParser.messageBody(event.getMessage());
        if (message == null) return;
        event.setCancelled(true);
        if (message.isEmpty()) {
            registry.sendConfiguredMessage(event.getPlayer(), "chat.team.usage");
            return;
        }
        registry.sendTeamMessage(event.getPlayer(), Component.text(message));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) {
            registry.requestObserve(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            if (registry.isRunningPlayer(player.getUniqueId()) && event.getRecipe() != null) {
                Material result = event.getRecipe().getResult().getType();
                if (result != Material.AIR && result.isItem()) {
                    registry.recordEventDistinct(player, "craft_unique", result.name());
                }
            }
            registry.requestObserve(player);
        }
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
        if (!registry.isRunningPlayer(event.getPlayer().getUniqueId())) event.message(null);
        registry.observeAdvancement(event.getPlayer(), event.getAdvancement());
    }

    // ── EventTask signals and tracked counters ──────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        ItemStack item = event.getItem();
        Material type = item.getType();
        if (type == Material.GOAT_HORN) {
            registry.observeEventSignal(player, "toot_goat_horn", "");
        } else if (type == Material.MILK_BUCKET) {
            if (!player.getActivePotionEffects().isEmpty()) {
                registry.observeEventSignal(player, "remove_effect_milk", "");
            }
        } else if (type == Material.POTION
                && item.getItemMeta() instanceof PotionMeta meta
                && meta.getBasePotionType() == PotionType.WATER) {
            registry.observeEventSignal(player, "drink", "WATER_BOTTLE");
        } else if (type.isEdible()) {
            registry.observeEventSignal(player, "eat", type.name());
            registry.recordEventDistinct(player, "eat_unique", type.name());
            if (BingoEventSignals.isSoup(type))
                registry.recordEventDistinct(player, "eat_all:SOUPS", type.name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventItemBreak(PlayerItemBreakEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        Material type = event.getBrokenItem().getType();
        String kind = BingoEventSignals.brokenItemKind(type);
        if (kind != null) registry.observeEventSignal(player, "break_item", kind);
        registry.observeEventSignal(player, "break_item", type.name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        registry.cancelTeammateTeleports(event.getEntity().getUniqueId());
        Player player = event.getEntity();
        registry.recoverRespawn(player, true);
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        if (registry.clearsInventoryOnDeath(player)) event.getDrops().clear();
        String cause = BingoEventSignals.resolveDeathCause(player);
        if (cause != null) registry.observeEventSignal(player, "die", cause);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player
                && registry.isRunningPlayer(player.getUniqueId())) {
            registry.observeEventSignal(player, "tame", event.getEntityType().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventLeash(PlayerLeashEntityEvent event) {
        if (registry.isRunningPlayer(event.getPlayer().getUniqueId())) {
            registry.observeEventSignal(
                    event.getPlayer(), "leash", event.getEntity().getType().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventBreed(EntityBreedEvent event) {
        if (!(event.getBreeder() instanceof Player player)
                || !registry.isRunningPlayer(player.getUniqueId())) return;
        String species = event.getMother().getType().name();
        registry.observeEventSignal(player, "breed", species);
        registry.recordEventDistinct(player, "breed_unique", species);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())
                || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (block == null) return;
        Material type = block.getType();
        if ((type == Material.SUSPICIOUS_SAND || type == Material.SUSPICIOUS_GRAVEL)
                && item != null
                && item.getType() == Material.BRUSH) {
            var session = registry.activeSession();
            if (session != null)
                session.progress().blocks().brush(player.getUniqueId(), block.getLocation());
        } else if (type == Material.COMPOSTER && BingoEventSignals.isComposterFull(block)) {
            registry.observeEventSignal(player, "use", "COMPOSTER");
        } else if ((type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE)
                && item != null
                && item.getType().isEdible()
                && BingoEventSignals.campfireHasFreeSlot(block)) {
            var session = registry.activeSession();
            if (session == null) return;
            var progress = session.progress();
            var check = progress.capture(player);
            if (check != null)
                scheduler.runEntityLater(
                        player,
                        () -> {
                            if (registry.activeSession() == session
                                    && progress.current(check)
                                    && org.bukkit.Bukkit.isOwnedByCurrentRegion(block.getLocation())
                                    && BingoEventSignals.campfireFilled(block))
                                progress.signal(check, "fill_campfire", "");
                        },
                        1L);
        } else if (type == Material.CAKE && player.getFoodLevel() < 20) {
            registry.observeEventSignal(player, "eat", "CAKE");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventCompost(EntityCompostItemEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !registry.isRunningPlayer(player.getUniqueId())) return;
        Material type = event.getItem().getType();
        if (type.isEdible()) registry.recordEventDistinct(player, "compost_unique", type.name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventBlockDrop(BlockDropItemEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        var session = registry.activeSession();
        if (session == null) return;
        Material type = event.getBlockState().getType();
        if ((type == Material.SUSPICIOUS_SAND || type == Material.SUSPICIOUS_GRAVEL)
                && session.progress()
                        .blocks()
                        .completeBrush(player.getUniqueId(), event.getBlock().getLocation())) {
            registry.observeEventSignal(player, "use_brush", "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        ItemStack item = player.getInventory().getItem(event.getHand());
        if (item.getType() == Material.GOLDEN_DANDELION
                && event.getRightClicked() instanceof Ageable ageable
                && !ageable.isAdult()) {
            registry.observeEventSignal(player, "use_golden_dandelion", "");
            return;
        }
        String objective = BingoNameTagObjective.match(item, event.getRightClicked().getType());
        if (objective != null) registry.observeEventSignal(player, "name", objective);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (!registry.isRunningPlayer(player.getUniqueId())) return;
        Material placed = event.getBlockPlaced().getType();
        if (placed.name().endsWith("HANGING_SIGN")) {
            registry.observeEventSignal(player, "place", "HANGING_SIGN");
        } else if (placed == Material.CARVED_PUMPKIN) {
            var session = registry.activeSession();
            if (session != null)
                session.progress()
                        .blocks()
                        .placePumpkin(player.getUniqueId(), event.getBlock().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventHangingPlace(HangingPlaceEvent event) {
        Player player = event.getPlayer();
        if (player != null
                && registry.isRunningPlayer(player.getUniqueId())
                && event.getEntity().getType() == EntityType.PAINTING) {
            registry.observeEventSignal(player, "place", "PAINTING");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventShieldDisable(PlayerShieldDisableEvent event) {
        if (registry.isRunningPlayer(event.getPlayer().getUniqueId())) {
            registry.observeEventSignal(event.getPlayer(), "shield_disabled", "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof Firework firework
                && firework.getShooter() instanceof Player player
                && registry.isRunningPlayer(player.getUniqueId())) {
            registry.observeEventSignal(player, "shoot_firework_crossbow", "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventCreatureSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.BUILD_COPPERGOLEM) return;
        Player player = recentPumpkinPlacer(event.getLocation());
        if (player == null) player = nearestRunningPlayer(event.getEntity(), 8);
        if (player != null) registry.observeEventSignal(player, "construct_copper_golem", "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventTarget(EntityTargetLivingEntityEvent event) {
        if (!(event.getTarget() instanceof Player player)
                || !registry.isRunningPlayer(player.getUniqueId())) return;
        EntityType type = event.getEntity().getType();
        if (type == EntityType.ENDERMAN || type == EntityType.ZOMBIFIED_PIGLIN) {
            registry.observeEventSignal(player, "enrage", type.name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventExplode(EntityExplodeEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal)) return;
        Player player = BingoEventSignals.crystalDamager(crystal);
        if (player == null) player = nearestRunningPlayer(crystal, 16);
        if (player != null) registry.observeEventSignal(player, "explode_end_crystal", "");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEventEntityDeath(EntityDeathEvent event) {
        Player player = event.getEntity().getKiller();
        if (player == null || !registry.isRunningPlayer(player.getUniqueId())) return;
        LivingEntity living = event.getEntity();
        EntityType type = living.getType();
        if (Tag.ENTITY_TYPES_UNDEAD.isTagged(type)) {
            registry.recordEventCount(player, "kill_family:UNDEAD");
        } else if (Tag.ENTITY_TYPES_ARTHROPOD.isTagged(type)) {
            registry.recordEventCount(player, "kill_family:ARTHROPOD");
        }
        if (living instanceof Monster)
            registry.recordEventDistinct(player, "kill_unique:HOSTILE", type.name());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedDrop(PlayerDropItemEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedPlace(BlockPlaceEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBreak(BlockBreakEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteract(PlayerInteractEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteractEntity(PlayerInteractEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityTarget(EntityTargetEvent event) {
        if (!(event.getTarget() instanceof Player player)
                || !registry.isProtectedParticipant(player.getUniqueId())) return;
        event.setCancelled(true);
        event.setTarget(null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedProjectileHit(ProjectileHitEvent event) {
        if (event.getHitEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityBlock(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedEntityInteract(EntityInteractEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedInsideBlock(EntityInsideBlockEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedGameEvent(GenericGameEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedArrowPickup(PlayerPickupArrowEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedAttemptPickup(PlayerAttemptPickupItemEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedVehicleEnter(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedVehicleCollision(VehicleEntityCollisionEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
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
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketEmpty(PlayerBucketEmptyEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketFill(PlayerBucketFillEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedBucketEntity(PlayerBucketEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedSwapHands(PlayerSwapHandItemsEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedLeash(PlayerLeashEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedShear(PlayerShearEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedUnleash(PlayerUnleashEntityEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedRaidTrigger(RaidTriggerEvent event) {
        if (registry.isProtectedParticipant(event.getPlayer().getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProtectedDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player
                && registry.isProtectedParticipant(player.getUniqueId())) event.setCancelled(true);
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
        var session = registry.activeSession();
        if (session == null) return;
        var access = session.access(event.getPlayer().getUniqueId());
        if (!access.countdownPlayer() && !access.waitingPlayer()) return;
        if (access.waitingPlayer()) {
            Location held = event.getFrom().clone();
            held.setYaw(to.getYaw());
            held.setPitch(to.getPitch());
            event.setTo(held);
            event.getPlayer().setFallDistance(0);
        } else
            ink.ziip.championshipscore.platform.bukkit.bingo.BingoCountdownMovement.constrain(
                    event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCriterionGrant(PlayerAdvancementCriterionGrantEvent event) {
        if (!registry.isPlaying(event.getPlayer().getUniqueId())) return;
        NamespacedKey key = event.getAdvancement().getKey();
        if (key != null
                && BingoStarterKitService.conflictingAdvancementKeys().contains(key.getKey())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        Location location = registry.respawnLocation(event);
        if (location == null) return;
        event.setRespawnLocation(location);
        registry.recoverRespawn(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCompass(PlayerInteractEvent event) {
        var session = registry.activeSession();
        Player player = event.getPlayer();
        if (event.getItem() == null || session == null || !session.owns(player.getUniqueId()))
            return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR
                && action != Action.RIGHT_CLICK_BLOCK
                && action != Action.LEFT_CLICK_AIR
                && action != Action.LEFT_CLICK_BLOCK) return;
        boolean rightClick = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        if (event.getHand() == EquipmentSlot.HAND
                && registry.handleSpectatorControl(
                        event.getPlayer(), event.getItem(), rightClick)) {
            event.setCancelled(true);
            return;
        }
        org.bukkit.Material type = event.getItem().getType();
        if (type != org.bukkit.Material.COMPASS && type != org.bukkit.Material.FILLED_MAP) return;
        if (type == org.bukkit.Material.COMPASS
                && !registry.isRunningPlayer(event.getPlayer().getUniqueId())) return;
        Integer selectedTeam =
                type == org.bukkit.Material.FILLED_MAP
                        ? session.cards().boundCardTeam(event.getItem())
                        : null;
        if (type == org.bukkit.Material.FILLED_MAP && selectedTeam == null) return;
        if (type == org.bukkit.Material.FILLED_MAP && !rightClick) return;
        if (action == Action.RIGHT_CLICK_BLOCK) return;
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
                    if (registry.activeSession() != session
                            || session.state() != phase
                            || !session.connected(player, member)
                            || !session.owns(member.uuid())) return;
                    if (selectedTeam == null) session.travel().openTeammates(player);
                    else session.cards().open(player, member, selectedTeam, session.board());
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
        var session = registry.activeSession();
        if (session == null || !session.owns(event.getPlayer().getUniqueId())) return;
        if (item.getType() == org.bukkit.Material.COMPASS
                || session.cards().boundCardTeam(item) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBoundCardPickup(EntityPickupItemEvent event) {
        var session = registry.activeSession();
        if (session == null) return;
        Integer teamId = session.cards().boundCardTeam(event.getItem().getItemStack());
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
                && registry.isRunningPlayer(victim.getUniqueId())
                && registry.sameTeam(attacker, victim.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        UUID thrower = shooterId(event.getPotion().getShooter());
        if (thrower == null || !registry.isRunningPlayer(thrower)) return;
        event.getAffectedEntities()
                .removeIf(
                        entity ->
                                entity instanceof Player victim
                                        && !victim.getUniqueId().equals(thrower)
                                        && registry.sameTeam(thrower, victim.getUniqueId()));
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

    private Player nearestRunningPlayer(Entity center, double radius) {
        Player best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : center.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof Player player)
                    || !registry.isRunningPlayer(player.getUniqueId())) continue;
            double distance = player.getLocation().distanceSquared(center.getLocation());
            if (distance < bestDistance) {
                best = player;
                bestDistance = distance;
            }
        }
        return best;
    }

    private Player recentPumpkinPlacer(Location spawnLocation) {
        var session = registry.activeSession();
        if (session == null) return null;
        var id = session.progress().blocks().recentPlacer(spawnLocation);
        var player = id == null ? null : Bukkit.getPlayer(id);
        return player != null
                        && Bukkit.isOwnedByCurrentRegion(player)
                        && registry.isRunningPlayer(id)
                ? player
                : null;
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
