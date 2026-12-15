package ink.ziip.championshipscore.games.tntrun.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.*;

public class TNTRunEvents {
    private final TNTRunSession session;

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        GameStageEnum stage = session.stage();
        if (stage == GameStageEnum.PROGRESS && session.slot().isManagedSpectator(player)) {
            if (session.slot().notInArea(location) && location.getY() < -64) {
                player.teleport(session.spectatorSpawn());
            }
            return;
        }
        boolean outside =
                stage == GameStageEnum.PROGRESS
                        ? session.notInPlayerArea(location)
                        : session.slot().notInArea(location);
        if (outside) {
            if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
                session.teleportPlayerToSpawnPoint(player);
                player.setFallDistance(0f);
                return;
            }
            if (stage == GameStageEnum.PROGRESS) {
                session.addDeathPlayer(player);

                session.slot()
                        .plugin()
                        .getGameManager()
                        .getSpectatorManager()
                        .scheduleParticipantSpectator(
                                player, session.slot(), session.spectatorSpawn(), false);
            }
            return;
        }
        // The area's tick task probes foot blocks; movement events enforce arena boundaries.
    }

    public void onPlayerDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            GameStageEnum stage = session.stage();
            if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
                event.setCancelled(true);
                return;
            }

            Location location = player.getLocation();
            if (session.notInPlayerArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    public void onEntityExplode(EntityExplodeEvent event) {
        if (!session.inside(event.getLocation())) return;

        for (Block block : event.blockList()) {
            if (block.getType() != Material.AIR
                    && session.getBlockUnderLocation(block.getLocation().add(0, -1, 0), 0.3)
                            != null) {
                event.setCancelled(true);
            }
        }
        event.setYield(0);
    }

    public void onBlockExplode(BlockExplodeEvent event) {
        if (!session.inside(event.getBlock().getLocation())) return;

        for (Block block : event.blockList()) {
            if (block.getType() != Material.AIR
                    && session.getBlockUnderLocation(block.getLocation().add(0, -1, 0), 0.3)
                            != null) {
                event.setCancelled(true);
            }
        }
        event.setYield(0);
    }

    public void onFoodLevelChange(FoodLevelChangeEvent event) {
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

    public void onPlayerInventoryDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        event.setCancelled(true);
    }

    public void onPlayerItemDamage(PlayerItemDamageEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        event.setCancelled(true);
    }

    TNTRunEvents(TNTRunSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(EntityDamageEvent.class, EventPriority.LOWEST, false, this::onPlayerDamaged);
        events.on(EntityExplodeEvent.class, EventPriority.LOWEST, false, this::onEntityExplode);
        events.on(BlockExplodeEvent.class, EventPriority.LOWEST, false, this::onBlockExplode);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodLevelChange);
        events.on(
                PlayerDropItemEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerInventoryDrop);
        events.on(
                PlayerItemDamageEvent.class, EventPriority.LOWEST, false, this::onPlayerItemDamage);
        events.onMove(EventPriority.LOW, this::handleRoutedPlayerMoveLow);
    }
}
