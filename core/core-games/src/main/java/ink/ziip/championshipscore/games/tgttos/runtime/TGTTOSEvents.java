package ink.ziip.championshipscore.games.tgttos.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.TGTTOSMessages;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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

public class TGTTOSEvents {
    private final TGTTOSSession session;

    private final RuntimePlugin plugin;

    public TGTTOSEvents(TGTTOSSession session) {
        this.session = session;
        this.plugin = session.slot().plugin();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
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

        if (session.stage() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        if (!session.slot().getGameConfig().getAreaType().equals("ROAD")) {
            event.setCancelled(true);
            return;
        }

        session.getBlockStates().add(event.getBlockPlaced().getState());
        event.getItemInHand().setAmount(64);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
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

        if (!session.getBlockStates().contains(event.getBlock().getState())) {
            event.setCancelled(true);
            return;
        }

        event.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            if (session.stage() == GameStageEnum.PROGRESS
                    && session.slot().getGameConfig().getAreaType().equals("ELYTRA")
                    && (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL
                            || event.getCause() == EntityDamageEvent.DamageCause.LAVA
                            || event.getCause() == EntityDamageEvent.DamageCause.VOID)
                    && !session.slot().isManagedSpectator(player)) {
                event.setCancelled(true);
                if (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL
                        && session.isElytraFinishSafeLocation(player.getLocation())) {
                    return;
                }
                String reason =
                        switch (event.getCause()) {
                            case FLY_INTO_WALL ->
                                    MessageConfig.codeText("games.TGTTOS.reset-reason.obstacle");
                            case LAVA -> MessageConfig.codeText("games.TGTTOS.reset-reason.lava");
                            case VOID -> MessageConfig.codeText("games.TGTTOS.reset-reason.fall");
                            default -> MessageConfig.codeText("games.TGTTOS.reset-reason.accident");
                        };
                session.resetElytraPlayerToStart(player, reason);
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

            event.setDamage(0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamageEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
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

            event.setDamage(0);

            if (event.getEntity() instanceof Chicken chicken) {
                if (!session.getArrivedPlayers().contains(player.getUniqueId())
                        && session.claimFinish(chicken)) {
                    event.getEntity().remove();
                    session.playerArrivedAtEndPoint(player);

                    session.slot()
                            .recoveryMechanic()
                            .deferSideline(
                                    player,
                                    SidelineReason.FINISHED,
                                    session.spectatorSpawn(),
                                    false);
                }
            }
        }
    }

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        // The roster is claimed before the template world is bound. Loading
        // movement belongs to admission, and settlement belongs to the hold.
        GameStageEnum stage = session.stage();
        if (stage != GameStageEnum.PREPARATION
                && stage != GameStageEnum.COUNTDOWN
                && stage != GameStageEnum.PROGRESS) return;
        if (session.slot().isIntroductionPhase()) return;

        if (session.updateElytraLandingState(player)) {
            session.resetElytraPlayerToStart(
                    player, MessageConfig.codeText("games.TGTTOS.reset-reason.landing"));
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            if (session.stage() == GameStageEnum.PROGRESS) {
                if (session.slot().isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(session.spectatorSpawn());
                    }
                    return;
                }

                if (session.slot().getGameConfig().getAreaType().equals("ELYTRA")) {
                    session.resetElytraPlayerToStart(
                            player,
                            MessageConfig.codeText("games.TGTTOS.reset-reason.out-of-bounds"));
                    return;
                }

                CoreMessages.sendActionBar(player, TGTTOSMessages.TGTTOS_FALL_INTO_VOID);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.75F, 0.75F);
            }
            session.handlePlayerJoin(player);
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
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerHarvest(PlayerHarvestBlockEvent event) {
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

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedByFall(EntityDamageEvent event) {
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

    @EventHandler(priority = EventPriority.LOWEST)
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
}
