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

import java.util.List;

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
        if (event.isCancelled() || !session.inside(event.getLocation())) return;
        event.setYield(0);
        if (!clearExplosion(event.blockList())) event.setCancelled(true);
    }

    public void onBlockExplode(BlockExplodeEvent event) {
        if (event.isCancelled() || !session.inside(event.getBlock().getLocation())) return;
        event.setYield(0);
        if (!clearExplosion(event.blockList())) event.setCancelled(true);
    }

    private boolean clearExplosion(List<Block> blocks) {
        // Check the entire footprint before changing terrain. Keep both layers and all corners.
        if (blocks.isEmpty()) return true;
        Location probe = new Location(blocks.getFirst().getWorld(), 0, 0, 0);
        for (Block block : blocks) {
            if (block.getType() == Material.AIR) continue;
            probe.set(block.getX(), block.getY() - 1, block.getZ());
            if (session.getBlockUnderLocation(probe, 0.3) != null) return false;
        }
        for (Block block : blocks) {
            if (block.getType() != Material.AIR) block.setType(Material.AIR, false);
        }
        blocks.clear();
        return true;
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
        events.on(EntityExplodeEvent.class, EventPriority.HIGHEST, true, this::onEntityExplode);
        events.on(BlockExplodeEvent.class, EventPriority.HIGHEST, true, this::onBlockExplode);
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
