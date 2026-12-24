package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryInteractEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;

record ParkourWarriorEvents(ParkourWarriorSession session) {
    void open(EventScope events) {
        events.onMove(
                EventPriority.LOW,
                event -> {
                    if (session.stage() != GameStageEnum.PROGRESS) recover(event);
                });
        events.on(EntityDamageEvent.class, EventPriority.LOW, false, this::onPlayerDamaged);
        events.on(
                PlayerInteractEvent.class, EventPriority.LOWEST, false, this::onPlayerInteraction);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodLevelChange);
        events.on(
                EntityDamageEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerDamageCrystalEvent);
        events.on(
                EntityDamageByEntityEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerDamageCrystalEvent2);
        events.on(
                InventoryInteractEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerInventoryMove);
        events.on(PlayerJoinEvent.class, EventPriority.LOWEST, false, this::onPlayerJoin);
        events.on(
                EntityPortalEvent.class,
                EventPriority.LOWEST,
                false,
                this::onEntityEnterNetherPortal);
        events.on(
                PlayerPortalEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerEnterNetherPortal);
    }

    void progress(EventScope events) {
        events.onMove(
                EventPriority.LOW,
                event -> {
                    Player player = event.getPlayer();
                    if (session.slot().notInArea(event.getTo())) {
                        recover(event);
                        return;
                    }
                    if (session.remainingSeconds() <= session.slot().getGameConfig().getTimer()
                            && (player.getGameMode() == GameMode.ADVENTURE
                                    || player.getGameMode() == GameMode.CREATIVE))
                        session.handlePlayerMove(player);
                });
    }

    private void recover(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!session.isGameplayParticipant(player)) return;
        // A completed runner remains in the participant roster until settlement, but is no
        // longer a runner. In particular, do not let the out-of-bounds recovery below turn
        // a spectator back into adventure mode.
        if (session.isFinishedPlayer(player.getUniqueId())) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        if (session.slot().notInArea(event.getTo())) {
            GameStageEnum stage = session.stage();
            if (session.terminal(player.getUniqueId()) || session.eliminateOnFailure(player))
                return;
            if (stage == GameStageEnum.PREPARATION
                    || stage == GameStageEnum.COUNTDOWN
                    || stage == GameStageEnum.PROGRESS) {
                player.setGameMode(GameMode.ADVENTURE);
                player.setFlying(false);
                player.setAllowFlight(false);
                session.teleportPlayerToSpawnPoint(player, stage == GameStageEnum.PROGRESS);
            }
        }
    }

    private void onPlayerDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            if (!event.isCancelled()
                    && session.isGameplayParticipant(player)
                    && (event.getCause() == EntityDamageEvent.DamageCause.VOID
                            || event.getFinalDamage() >= player.getHealth())
                    && session.eliminateOnFailure(player)) {
                event.setCancelled(true);
                return;
            }
            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setDamage(0);
        }
    }

    private void onPlayerInteraction(PlayerInteractEvent event) {
        var player = event.getPlayer();
        if (!session.isGameplayParticipant(player)
                || session.isFinishedPlayer(player.getUniqueId())
                || session.slot().notInArea(player.getLocation())) return;
        if (session.stage() == GameStageEnum.PROGRESS
                && session.remainingSeconds() <= session.slot().getGameConfig().getTimer()
                && (event.getAction() == Action.RIGHT_CLICK_AIR
                        || event.getAction() == Action.RIGHT_CLICK_BLOCK)
                && event.getItem() != null
                && event.getItem().getType() == Material.BARRIER)
            session.requestBackToMainSpawnPoint(player);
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

    private void onPlayerDamageCrystalEvent(EntityDamageEvent event) {
        if (event.getEntity() instanceof EnderCrystal enderCrystal) {
            Location location = enderCrystal.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerDamageCrystalEvent2(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof EnderCrystal enderCrystal) {
            Location location = enderCrystal.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerInventoryMove(InventoryInteractEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!session.slot().notAreaPlayer(player)) {
            session.hideAndShowPlayer(player);
        }
        if (session.slot().isSpectator(player)) {
            session.hideAndShowPlayer(player);
        }
    }

    private void onEntityEnterNetherPortal(EntityPortalEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notInArea(player.getLocation())) {
                return;
            }
            event.setCancelled(true);
        }
    }

    private void onPlayerEnterNetherPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notInArea(player.getLocation())) {
            return;
        }
        event.setCancelled(true);
    }
}
