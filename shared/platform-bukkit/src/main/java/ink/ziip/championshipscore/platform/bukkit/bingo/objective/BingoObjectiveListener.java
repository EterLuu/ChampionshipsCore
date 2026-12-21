package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger;

import io.papermc.paper.event.entity.EntityCompostItemEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;

import org.bukkit.Bukkit;
import org.bukkit.GameEvent;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

/**
 * Bukkit discovers these methods on each runtime's existing gameplay listener. Keep registration,
 * player admission and deferred work with that owner so the same gates apply to every objective.
 */
public interface BingoObjectiveListener extends Listener {
    boolean observes(Player player);

    MovementAuthority movementAuthority();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onElytraBoost(PlayerElytraBoostEvent event) {
        Player player = event.getPlayer();
        if (observes(player)) movementAuthority().grantTemporaryFlightExemption(player, 40);
    }

    BingoBlockActions blockActions();

    void signal(Player player, BingoEventTrigger trigger, String param);

    void distinct(Player player, String bucket, String value);

    void count(Player player, String bucket);

    void requestInventoryScan(Player player);

    void checkCampfireNextTick(Player player, Block block);

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && observes(player)) {
            requestInventoryScan(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player && observes(player)) {
            if (event.getRecipe() != null) {
                Material result = event.getRecipe().getResult().getType();
                if (result != Material.AIR && result.isItem()) {
                    distinct(player, "craft_unique", result.name());
                }
            }
            requestInventoryScan(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (!observes(player)) return;
        ItemStack item = event.getItem();
        Material type = item.getType();
        if (type == Material.MILK_BUCKET) {
            if (!player.getActivePotionEffects().isEmpty()) {
                signal(player, BingoEventTrigger.REMOVE_EFFECT_MILK, "");
            }
        } else if (type == Material.POTION
                && item.getItemMeta() instanceof PotionMeta meta
                && meta.getBasePotionType() == PotionType.WATER) {
            signal(player, BingoEventTrigger.DRINK, "WATER_BOTTLE");
        } else if (type.isEdible() || type == Material.HONEY_BOTTLE) {
            signal(player, BingoEventTrigger.EAT, type.name());
            distinct(player, "eat_unique", type.name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventItemBreak(PlayerItemBreakEvent event) {
        Player player = event.getPlayer();
        if (!observes(player)) return;
        Material type = event.getBrokenItem().getType();
        String kind = BingoEventSignals.brokenItemKind(type);
        if (kind != null) signal(player, BingoEventTrigger.BREAK_ITEM, kind);
        signal(player, BingoEventTrigger.BREAK_ITEM, type.name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player && observes(player)) {
            signal(player, BingoEventTrigger.TAME, event.getEntityType().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventLeash(PlayerLeashEntityEvent event) {
        if (observes(event.getPlayer())) {
            signal(event.getPlayer(), BingoEventTrigger.LEASH, event.getEntity().getType().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventBreed(EntityBreedEvent event) {
        if (!(event.getBreeder() instanceof Player player) || !observes(player)) return;
        String species = event.getMother().getType().name();
        signal(player, BingoEventTrigger.BREED, species);
        distinct(player, "breed_unique", species);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!observes(player) || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (block == null) return;
        Material type = block.getType();
        if ((type == Material.SUSPICIOUS_SAND || type == Material.SUSPICIOUS_GRAVEL)
                && item != null
                && item.getType() == Material.BRUSH) {
            var blocks = blockActions();
            if (blocks != null) blocks.brush(player.getUniqueId(), block.getLocation());
        } else if (type == Material.COMPOSTER && BingoEventSignals.isComposterFull(block)) {
            signal(player, BingoEventTrigger.USE, "COMPOSTER");
        } else if ((type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE)
                && item != null
                && item.getType().isEdible()
                && BingoEventSignals.campfireHasFreeSlot(block)) {
            checkCampfireNextTick(player, block);
        } else if (type == Material.CAKE && player.getFoodLevel() < 20) {
            signal(player, BingoEventTrigger.EAT, "CAKE");
            distinct(player, "eat_unique", "CAKE");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventCompost(EntityCompostItemEvent event) {
        if (!(event.getEntity() instanceof Player player) || !observes(player)) return;
        Material type = event.getItem().getType();
        if (type.isEdible()) distinct(player, "compost_unique", type.name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventBlockDrop(BlockDropItemEvent event) {
        Player player = event.getPlayer();
        if (!observes(player)) return;
        var blocks = blockActions();
        if (blocks == null) return;
        Material type = event.getBlockState().getType();
        if ((type == Material.SUSPICIOUS_SAND || type == Material.SUSPICIOUS_GRAVEL)
                && blocks.completeBrush(player.getUniqueId(), event.getBlock().getLocation())) {
            signal(player, BingoEventTrigger.USE_BRUSH, "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!observes(player)) return;
        ItemStack item = player.getInventory().getItem(event.getHand());
        if (item.getType() == Material.GOLDEN_DANDELION
                && event.getRightClicked() instanceof Ageable ageable
                && !ageable.isAdult()) {
            signal(player, BingoEventTrigger.USE_GOLDEN_DANDELION, "");
            return;
        }
        String objective = BingoNameTagObjective.match(item, event.getRightClicked().getType());
        if (objective != null) signal(player, BingoEventTrigger.NAME, objective);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (!observes(player)) return;
        Material placed = event.getBlockPlaced().getType();
        if (placed.name().endsWith("HANGING_SIGN")) {
            signal(player, BingoEventTrigger.PLACE, "HANGING_SIGN");
        } else if (placed == Material.CARVED_PUMPKIN) {
            var blocks = blockActions();
            if (blocks != null)
                blocks.placePumpkin(player.getUniqueId(), event.getBlock().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventHangingPlace(HangingPlaceEvent event) {
        Player player = event.getPlayer();
        if (player != null
                && observes(player)
                && event.getEntity().getType() == EntityType.PAINTING) {
            signal(player, BingoEventTrigger.PLACE, "PAINTING");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventShieldDisable(PlayerShieldDisableEvent event) {
        if (observes(event.getPlayer())) {
            signal(event.getPlayer(), BingoEventTrigger.SHIELD_DISABLED, "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onInstrument(GenericGameEvent event) {
        if (event.getEvent() != GameEvent.INSTRUMENT_PLAY
                || !(event.getEntity() instanceof Player player)
                || !observes(player)
                || player.getActiveItem().getType() != Material.GOAT_HORN) return;
        signal(player, BingoEventTrigger.TOOT_GOAT_HORN, "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventShoot(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player
                && event.getBow() != null
                && event.getBow().getType() == Material.CROSSBOW
                && event.getProjectile() instanceof Firework
                && observes(player)) {
            signal(player, BingoEventTrigger.SHOOT_FIREWORK_CROSSBOW, "");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventCreatureSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.BUILD_COPPERGOLEM) return;
        var blocks = blockActions();
        if (blocks == null) return;
        var id = blocks.recentPlacer(event.getLocation());
        Player player = id == null ? null : Bukkit.getPlayer(id);
        if (player != null && (!Bukkit.isOwnedByCurrentRegion(player) || !observes(player)))
            player = null;
        if (player == null) player = nearestRunningPlayer(event.getEntity(), 8);
        if (player != null) signal(player, BingoEventTrigger.CONSTRUCT_COPPER_GOLEM, "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventTarget(EntityTargetLivingEntityEvent event) {
        if (!(event.getTarget() instanceof Player player) || !observes(player)) return;
        EntityType type = event.getEntity().getType();
        if (type == EntityType.ENDERMAN || type == EntityType.ZOMBIFIED_PIGLIN) {
            signal(player, BingoEventTrigger.ENRAGE, type.name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventExplode(EntityExplodeEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal) || blockActions() == null) return;
        Player player = BingoEventSignals.crystalDamager(crystal);
        if (player == null) player = nearestRunningPlayer(crystal, 16);
        if (player != null && (!Bukkit.isOwnedByCurrentRegion(player) || !observes(player))) return;
        if (player != null) signal(player, BingoEventTrigger.EXPLODE_END_CRYSTAL, "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    default void onEventEntityDeath(EntityDeathEvent event) {
        Player player = event.getEntity().getKiller();
        if (player == null || !observes(player)) return;
        LivingEntity living = event.getEntity();
        EntityType type = living.getType();
        if (Tag.ENTITY_TYPES_UNDEAD.isTagged(type)) {
            count(player, "kill_family:UNDEAD");
        } else if (Tag.ENTITY_TYPES_ARTHROPOD.isTagged(type)) {
            count(player, "kill_family:ARTHROPOD");
        }
        if (living instanceof Monster) distinct(player, "kill_unique:HOSTILE", type.name());
    }

    private Player nearestRunningPlayer(Entity center, double radius) {
        Player best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : center.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof Player player)
                    || !Bukkit.isOwnedByCurrentRegion(player)
                    || !observes(player)) continue;
            double distance = player.getLocation().distanceSquared(center.getLocation());
            if (distance < bestDistance) {
                best = player;
                bestDistance = distance;
            }
        }
        return best;
    }
}
