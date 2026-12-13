package ink.ziip.championshipscore.api.game.tgttos.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.TGTTOSMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;

@Getter
@Setter
public class TGTTOSHandler extends BaseListener {
    private TGTTOSTeamArea tgttosTeamArea;

    protected TGTTOSHandler(ChampionshipsCore plugin) {
        super(plugin);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (tgttosTeamArea.notAreaPlayer(player)) {
            return;
        }
        if (tgttosTeamArea.isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (tgttosTeamArea.notInArea(location)) {
            return;
        }

        if (tgttosTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        if (!tgttosTeamArea.getGameConfig().getAreaType().equals("ROAD")) {
            event.setCancelled(true);
            return;
        }

        tgttosTeamArea.getBlockStates().add(event.getBlockPlaced().getState());
        event.getItemInHand().setAmount(64);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (tgttosTeamArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (tgttosTeamArea.notInArea(location)) {
            return;
        }

        if (tgttosTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        if (!tgttosTeamArea.getBlockStates().contains(event.getBlock().getState())) {
            event.setCancelled(true);
            return;
        }

        event.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (tgttosTeamArea.notAreaPlayer(player)) {
                return;
            }

            if (tgttosTeamArea.getGameStageEnum() == GameStageEnum.PROGRESS
                    && tgttosTeamArea.getGameConfig().getAreaType().equals("ELYTRA")
                    && (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL
                            || event.getCause() == EntityDamageEvent.DamageCause.LAVA
                            || event.getCause() == EntityDamageEvent.DamageCause.VOID)
                    && !tgttosTeamArea.isManagedSpectator(player)) {
                event.setCancelled(true);
                if (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL
                        && tgttosTeamArea.isElytraFinishSafeLocation(player.getLocation())) {
                    return;
                }
                String reason =
                        switch (event.getCause()) {
                            case FLY_INTO_WALL ->
                                    MessageConfig.codeText("tgttos-handler.on-player-damaged-1");
                            case LAVA ->
                                    MessageConfig.codeText("tgttos-handler.on-player-damaged-2");
                            case VOID ->
                                    MessageConfig.codeText("tgttos-handler.on-player-damaged-3");
                            default -> MessageConfig.codeText("tgttos-handler.on-player-damaged-4");
                        };
                tgttosTeamArea.resetElytraPlayerToStart(player, reason);
                return;
            }

            Location location = player.getLocation();
            if (tgttosTeamArea.notInArea(location)) {
                return;
            }

            if (tgttosTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
                return;
            }

            event.setDamage(0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamageEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
            if (tgttosTeamArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (tgttosTeamArea.notInArea(location)) {
                return;
            }

            if (tgttosTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
                return;
            }

            event.setDamage(0);

            if (event.getDamager() instanceof Player && event.getEntity() instanceof Chicken) {
                if (!tgttosTeamArea.getArrivedPlayers().contains(player.getUniqueId())) {
                    event.getEntity().remove();
                    tgttosTeamArea.playerArrivedAtEndPoint(player);
                    ChampionshipsCore championshipsCore = ChampionshipsCore.getInstance();
                    plugin.getGameManager()
                            .getSpectatorManager()
                            .scheduleParticipantSpectator(
                                    player,
                                    tgttosTeamArea,
                                    tgttosTeamArea.getSpectatorSpawnLocation(),
                                    false);
                }
            }
        }
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (tgttosTeamArea.notAreaPlayer(player)) {
            return;
        }
        if (tgttosTeamArea.isIntroductionPhase()) {
            return;
        }

        if (tgttosTeamArea.updateElytraLandingState(player)) {
            tgttosTeamArea.resetElytraPlayerToStart(
                    player,
                    MessageConfig.codeText("tgttos-handler.handle-routed-player-move-low-1"));
            return;
        }

        Location location = player.getLocation();
        if (tgttosTeamArea.notInArea(location)) {
            if (tgttosTeamArea.getGameStageEnum() == GameStageEnum.PROGRESS) {
                if (tgttosTeamArea.isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(tgttosTeamArea.getSpectatorSpawnLocation());
                    }
                    return;
                }

                if (tgttosTeamArea.getGameConfig().getAreaType().equals("BOAT")) {
                    tgttosTeamArea.giveBoatToPlayer(player);
                }
                if (tgttosTeamArea.getGameConfig().getAreaType().equals("ROAD")) {
                    tgttosTeamArea.giveRoadToolToPlayer(player);
                }
                if (tgttosTeamArea.getGameConfig().getAreaType().equals("ELYTRA")) {
                    tgttosTeamArea.resetElytraPlayerToStart(
                            player,
                            MessageConfig.codeText(
                                    "tgttos-handler.handle-routed-player-move-low-2"));
                    return;
                }

                CoreMessages.sendActionBar(player, TGTTOSMessages.TGTTOS_FALL_INTO_VOID);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.75F, 0.75F);
            }
            tgttosTeamArea.teleportPlayerToSpawnPoint(player);
            Location after = player.getLocation();
            if (after != null && after.getWorld() != null) {
                after.getWorld()
                        .spawnParticle(
                                Particle.CLOUD,
                                after.clone().add(0, 0.5, 0),
                                10,
                                0.3,
                                0.3,
                                0.3,
                                0.03);
            }
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerInteraction(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (tgttosTeamArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (tgttosTeamArea.notInArea(location)) {
            return;
        }

        if (tgttosTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerHarvest(PlayerHarvestBlockEvent event) {
        Player player = event.getPlayer();
        if (tgttosTeamArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (tgttosTeamArea.notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedByFall(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (tgttosTeamArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (tgttosTeamArea.notInArea(location)) {
                return;
            }

            if (event.getCause() == EntityDamageEvent.DamageCause.FALL) event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (tgttosTeamArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (tgttosTeamArea.notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }
}
