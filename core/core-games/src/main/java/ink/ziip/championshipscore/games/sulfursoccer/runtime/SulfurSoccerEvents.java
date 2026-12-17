package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.entity.SulfurCubeSwallowItemEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

public final class SulfurSoccerEvents {
    private final SulfurSoccerSession session;

    public SulfurSoccerEvents(SulfurSoccerSession session) {
        this.session = session;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (session.isBall(event.getAttacked())) {
            if (!session.canKick(event.getPlayer())) {
                event.setCancelled(true);
                if (session.isShootoutPreparingShooter(event.getPlayer())) {
                    ink.ziip.championshipscore.core.presentation.text.CoreMessages.sendActionBar(
                            event.getPlayer(),
                            ink.ziip.championshipscore.core.config.message.MessageConfig.codeText(
                                    "games.SulfurSoccer.early-swing"));
                }
            }
        } else if (!session.slot().notAreaPlayer(event.getPlayer())
                || event.getAttacked() instanceof Player player
                        && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        if (session.isBall(event.getEntity())
                || event.getEntity() instanceof Player player
                        && !session.slot().notAreaPlayer(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
            return;
        }
        if (!session.isBall(event.getEntity())) return;
        // Sulfur cubes use a separate attack-push path even when vanilla damage is immune.
        if (!(event instanceof EntityPushedByEntityAttackEvent attack)
                || !(attack.getPushedBy() instanceof Player player)
                || !session.allowAttackPush(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCollision(EntityCollideWithEntityEvent event) {
        if (event.getEntities().stream().noneMatch(session::isBall)) return;
        if (event.getEntities().stream()
                .filter(entity -> !session.isBall(entity))
                .anyMatch(
                        entity ->
                                !(entity instanceof Player player)
                                        || !session.canContactBall(player)))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBallInteract(PlayerInteractEntityEvent event) {
        if (session.isBall(event.getRightClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucket(PlayerBucketEntityEvent event) {
        if (session.isBall(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwallow(SulfurCubeSwallowItemEvent event) {
        if (session.isBall(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPearlInteract(PlayerInteractEvent event) {
        if (session.isShootout() && !session.slot().notAreaPlayer(event.getPlayer())) {
            event.setCancelled(true);
            session.selectPenaltyDirection(
                    event.getPlayer(), event.getPlayer().getInventory().getHeldItemSlot());
            return;
        }
        if (!session.slot().notAreaPlayer(event.getPlayer())
                && event.getItem() != null
                && event.getItem().getType() == Material.ENDER_PEARL
                && !session.canUsePearl(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPearlLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof EnderPearl pearl
                && pearl.getShooter() instanceof Player player
                && !session.slot().notAreaPlayer(player)
                && !session.canUsePearl(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPearlLaunched(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof EnderPearl pearl
                && pearl.getShooter() instanceof Player player
                && session.isGameplayParticipant(player)
                && session.canUsePearl(player)) {
            session.recordPearlLaunch(player, pearl);
            CoreMessages.pushToast(
                    player,
                    "pearl",
                    LegacyText.component(MessageConfig.codeText("games.SulfurSoccer.pearl-used")));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, .20f, 1.18f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || session.slot().notAreaPlayer(event.getPlayer())) return;
        if (session.isShootout()
                || !session.canKick(event.getPlayer())
                || !session.validPearlDestination(event.getTo())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(SulfurSoccerMessages.SULFUR_SOCCER_PEARL_REJECTED);
        } else event.getPlayer().setFallDistance(0);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldItem(PlayerItemHeldEvent event) {
        session.selectPenaltyDirection(event.getPlayer(), event.getNewSlot());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (session.isShootout()
                && event.getWhoClicked() instanceof Player player
                && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == player.getInventory()
                    && session.selectPenaltyDirection(player, event.getSlot()))
                player.getInventory().setHeldItemSlot(event.getSlot());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (session.isShootout()
                && event.getWhoClicked() instanceof Player player
                && !session.slot().notAreaPlayer(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        if (session.isShootout() && !session.slot().notAreaPlayer(event.getPlayer()))
            event.setCancelled(true);
    }

    public void handleRoutedPlayerMoveHigh(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)
                || session.slot().isManagedSpectator(player)
                || session.slot().isIntroductionPhase()
                || event.getTo() == null) return;
        if (session.isPlayPhase() && session.isPaused()) {
            if (!event.getFrom().toVector().equals(event.getTo().toVector()))
                event.setTo(event.getFrom());
        } else if (session.isPlayPhase() && session.isShootout()) {
            event.setTo(session.penaltyMoveDestination(player, event.getFrom(), event.getTo()));
        } else if (session.isPlayPhase() && session.slot().notInArea(event.getTo())) {
            session.teleportParticipant(player);
        }
    }
}
