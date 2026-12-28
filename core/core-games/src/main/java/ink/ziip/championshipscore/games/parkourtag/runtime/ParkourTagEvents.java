package ink.ziip.championshipscore.games.parkourtag.runtime;

import ink.ziip.championshipscore.core.config.message.ParkourTagMessages;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

record ParkourTagEvents(ParkourTagSession session) {
    void open(EventScope events) {
        events.on(PlayerInteractEvent.class, EventPriority.MONITOR, false, this::onPlayerInteract);
        events.on(
                EntityDamageEvent.class, EventPriority.LOWEST, false, this::onPlayerDamagedByFall);
        events.on(
                EntityDamageByEntityEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerDamagedByPlayer);
        events.on(PlayerDropItemEvent.class, EventPriority.LOWEST, false, this::onPlayerDropItems);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodLevelChange);
        events.on(BlockPlaceEvent.class, EventPriority.LOWEST, false, this::onPlayerPlaceBlock);
        events.on(BlockBreakEvent.class, EventPriority.LOWEST, false, this::onPlayerBreakBlock);
        events.onMove(EventPriority.LOW, this::move);
        events.on(
                PlayerHarvestBlockEvent.class, EventPriority.LOWEST, false, this::onPlayerHarvest);
        events.on(SignChangeEvent.class, EventPriority.LOWEST, false, this::onPlayerChangeSign);
    }

    void progress(EventScope events) {
        events.on(
                PlayerInteractEvent.class, EventPriority.LOWEST, false, this::onPlayerUseEnderEye);
        events.on(PlayerInteractEvent.class, EventPriority.LOWEST, false, this::onPlayerUseFeather);
    }

    void preparation(EventScope events) {
        events.on(
                PlayerInteractEvent.class, EventPriority.LOWEST, false, this::onPlayerChooseChaser);
    }

    private void onPlayerChooseChaser(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        if (session.stage() == GameStageEnum.PREPARATION) {
            Block block = event.getClickedBlock();
            if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                    && block != null
                    && Tag.BUTTONS.isTagged(block.getType())
                    && session.isChaserButton(player, block)) {
                event.setCancelled(true);
                session.chooseChaser(player);
            }
        }
    }

    private void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        Block block = event.getClickedBlock();
        if (block != null && block.getType() != Material.BELL) event.setCancelled(true);
    }

    private void onPlayerDamagedByFall(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (event.getCause() == EntityDamageEvent.DamageCause.FALL) event.setCancelled(true);
        }
    }

    private void onPlayerUseEnderEye(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        if (session.stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                || event.getAction() == Action.RIGHT_CLICK_AIR) {
            ItemStack mainHandItem = player.getInventory().getItemInMainHand();
            ItemStack offHandItem = player.getInventory().getItemInOffHand();
            if (mainHandItem.getType() == Material.ENDER_EYE
                    || offHandItem.getType() == Material.ENDER_EYE) {
                session.useEnderEye(player);
            }
        }

        event.setCancelled(true);
    }

    private void onPlayerUseFeather(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        if (session.stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                || event.getAction() == Action.RIGHT_CLICK_AIR) {
            ItemStack mainHandItem = player.getInventory().getItemInMainHand();
            ItemStack offHandItem = player.getInventory().getItemInOffHand();
            if ((mainHandItem.getType() == Material.FEATHER
                            || offHandItem.getType() == Material.FEATHER)
                    && session.currentMatch() != null
                    && session.currentMatch().useFeather(player.getUniqueId())) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 1));
                player.playSound(player.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.4F, 1.35F);
                CoreMessages.sendActionBar(player, ParkourTagMessages.PARKOUR_TAG_KITS_USE_FEATHER);
                if (mainHandItem.getType() == Material.FEATHER) mainHandItem.setAmount(0);
                if (offHandItem.getType() == Material.FEATHER) offHandItem.setAmount(0);
            }
        }

        event.setCancelled(true);
    }

    private void onPlayerDamagedByPlayer(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (event.getDamager() instanceof Player assailant) {
                if (session.slot().notAreaPlayer(player)) {
                    return;
                }

                Location location = player.getLocation();
                if (session.slot().notInArea(location)) {
                    return;
                }

                if (session.stage() != GameStageEnum.PROGRESS) {
                    event.setCancelled(true);
                    return;
                }

                if (session.handleChaserDamage(player, assailant)) {
                    event.setCancelled(true);
                }
            }
        }
    }

    private void onPlayerDropItems(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        // Kit items (ender eye / feather / wind charge) are never droppable for match players,
        // regardless of where they currently stand.
        ItemStack dropped = event.getItemDrop().getItemStack();
        if (dropped.getType() == Material.ENDER_EYE
                || dropped.getType() == Material.FEATHER
                || dropped.getType() == Material.WIND_CHARGE) {
            event.setCancelled(true);
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    private void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    private void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    private void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        if (session.stage() == GameStageEnum.PREPARATION) {
            if (session.slot().notInArea(player.getLocation()))
                player.teleport(
                        session.slot().getPreparationTeleportLocation(session.spectatorSpawn()));
            return;
        }
        if (session.stage() != GameStageEnum.PROGRESS) return;
        if (session.slot().isManagedSpectator(player)) {
            if (player.getLocation().getY() < -64) player.teleport(session.spectatorSpawn());
            return;
        }
        if (!session.isGameplayParticipant(player)) return;
        // Cancelling a move when the origin is already outside pins the player
        // there forever (for example after a forced teleport below the arena).
        if (!session.inside(event.getFrom())) {
            ParkourTagMatch match = session.matchOf(player);
            if (match == null) return;
            Location spawn = match.cageSpawn(player.getUniqueId());
            if (spawn != null) event.setTo(spawn.clone());
        } else if (!session.inside(event.getTo())) {
            event.setCancelled(true);
        }
    }

    private void onPlayerHarvest(PlayerHarvestBlockEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    private void onPlayerChangeSign(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }
}
