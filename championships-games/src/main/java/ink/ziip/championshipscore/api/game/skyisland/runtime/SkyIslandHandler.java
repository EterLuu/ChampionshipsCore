package ink.ziip.championshipscore.api.game.skyisland.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.SkyIslandMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.PortalCreateEvent;

import java.util.UUID;

@Getter
@Setter
public class SkyIslandHandler extends BaseListener {
    private SkyIslandArea area;

    protected SkyIslandHandler(CorePlugin plugin) {
        super(plugin);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }
        if (area.isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedByPlayer(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (area.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (area.notInArea(location)) {
                return;
            }

            if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
                return;
            }

            if (event.getDamager() instanceof Creeper creeper) {
                Player spawner = Bukkit.getPlayer(creeper.getName());
                if (spawner == null) return;
                if (area.notAreaPlayer(spawner)) return;
                if (player.getHealth() <= event.getDamage()
                        && !area.eliminated(player.getUniqueId())) {
                    area.addDeathPlayer(player);
                    String message = area.message(SkyIslandMessages.KILL_PLAYER_BY_CREEPER);
                    ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(player);
                    ChampionshipTeam assailantTeam =
                            plugin.getTeamManager().getTeamByPlayer(spawner);
                    if (playerTeam == null || assailantTeam == null) return;
                    message =
                            message.replace(
                                            "%player%",
                                            CoreMessages.formatPlayerName(plugin, player))
                                    .replace(
                                            "%killer%",
                                            CoreMessages.formatPlayerName(plugin, spawner));
                    area.audience().message(message);

                    if (!playerTeam.equals(assailantTeam)) {
                        area.addPlayerPoints(spawner.getUniqueId(), area.getKillPoints());
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedDamageByBlock(EntityDamageByBlockEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (area.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (area.notInArea(location)) {
                return;
            }

            if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedDamageByBlock(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (area.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (area.notInArea(location)) {
                return;
            }

            if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDropItems(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerFish(PlayerFishEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        if (event.getCaught() instanceof Player caught) {
            caught.damage(0.00001, player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMountHappyGhast(EntityMountEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getMount() instanceof HappyGhast happyGhast)
                || !area.mounts().isTeamHappyGhast(happyGhast)
                || area.canRideTeamHappyGhast(player, happyGhast)) {
            return;
        }

        event.setCancelled(true);
        CoreMessages.sendActionBar(player, area.message(SkyIslandMessages.WRONG_TEAM_GHAST));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerDamagePlayer(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (!area.isGameplayParticipant(player)) {
                return;
            }

            Location location = player.getLocation();
            if (area.notInArea(location)) {
                return;
            }

            if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
                return;
            }

            Player attacker =
                    event.getDamager() instanceof Player direct
                            ? direct
                            : event.getDamager() instanceof Projectile projectile
                                            && projectile.getShooter() instanceof Player shooter
                                    ? shooter
                                    : null;
            if (attacker == null || !area.isGameplayParticipant(attacker)) return;
            if (event.getDamager() instanceof Snowball) {
                event.setDamage(0.0001);
                return;
            }
            if (event.getDamager() instanceof AbstractArrow
                    || event.getDamager() instanceof Player
                            && attacker.getInventory()
                                    .getItemInMainHand()
                                    .getType()
                                    .name()
                                    .endsWith("_AXE")) {
                event.setDamage(Math.min(7, event.getDamage()));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeamHappyGhastKilled(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof HappyGhast happyGhast)
                || area.getGameStageEnum() != GameStageEnum.PROGRESS
                || !area.mounts().isTeamHappyGhast(happyGhast)
                || happyGhast.getHealth() > event.getFinalDamage()) {
            return;
        }

        UUID killerUuid = resolvePlayerDamager(event.getDamager());
        if (killerUuid != null && area.getParticipantUniqueIds().contains(killerUuid)) {
            area.mounts().recordHappyGhastKill(happyGhast, killerUuid);
        }
    }

    private UUID resolvePlayerDamager(Entity damager) {
        if (damager instanceof Player player) {
            return player.getUniqueId();
        }
        if (damager instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            return player.getUniqueId();
        }
        return null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }
        if (area.isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            if (area.getGameStageEnum() == GameStageEnum.PREPARATION) {
                if (!area.isIntroductionPhase()) area.teleportPlayerToAssignedTeamSpawn(player);
                return;
            }
            if (area.getGameStageEnum() == GameStageEnum.PROGRESS) {
                if (area.isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(area.getSpectatorSpawnLocation());
                    }
                } else {
                    UUID uuid = player.getUniqueId();
                    // A falling player can emit many movement events before respawn. Once the
                    // elimination has been recorded, do not enqueue another main-thread task on
                    // every event; an unbounded queue here can make a death look like a server
                    // hang.
                    if (area.eliminated(uuid)) {
                        return;
                    }

                    Player assailant = player.getKiller();
                    UUID assailantUuid = assailant == null ? null : assailant.getUniqueId();
                    UUID happyGhastKiller = area.mounts().consumeHappyGhastKiller(player);
                    if (happyGhastKiller != null) {
                        assailantUuid = happyGhastKiller;
                    }

                    if (assailantUuid != null) {
                        ChampionshipTeam playerTeam =
                                plugin.getTeamManager().getTeamByPlayer(player);
                        ChampionshipTeam assailantTeam =
                                plugin.getTeamManager().getTeamByPlayer(assailantUuid);

                        if (playerTeam == null || assailantTeam == null) return;

                        if (playerTeam.equals(assailantTeam)) {
                            area.addDeathPlayer(player);
                            return;
                        }

                        String message = area.message(SkyIslandMessages.KILL_PLAYER_BY_VOID);

                        message =
                                message.replace(
                                                "%player%",
                                                CoreMessages.formatPlayerName(plugin, player))
                                        .replace(
                                                "%killer%",
                                                CoreMessages.formatPlayerName(
                                                        plugin, assailantUuid));

                        area.audience().message(message);
                        area.addPlayerPoints(assailantUuid, area.getKillPoints());
                        Player killerPlayer = Bukkit.getPlayer(assailantUuid);
                        if (killerPlayer != null && killerPlayer.isOnline()) {
                            killerPlayer.playSound(
                                    killerPlayer.getLocation(),
                                    Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                                    0.85F,
                                    1.3F);
                        }

                        area.addDeathPlayer(player);
                    } else {

                        String message = area.message(SkyIslandMessages.PLAYER_DEATH_BY_VOID);

                        message =
                                message.replace(
                                        "%player%", CoreMessages.formatPlayerName(plugin, player));
                        area.audience().message(message);
                        area.addDeathPlayer(player);
                    }

                    plugin.getGameManager()
                            .getSpectatorManager()
                            .scheduleParticipantSpectator(
                                    player, area, area.getSpectatorSpawnLocation(), false);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerHarvest(PlayerHarvestBlockEvent event) {
        Player player = event.getPlayer();
        if (area.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (area.notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPortalCreate(PortalCreateEvent event) {
        if (event.getReason() != PortalCreateEvent.CreateReason.FIRE) {
            return;
        }
        if (area.notInArea(event.getBlocks().getFirst().getLocation())) {
            return;
        }
        if (event.getEntity() != null && event.getEntity() instanceof Player player) {
            if (area.notAreaPlayer(player)) {
                return;
            }

            if (area.getGameStageEnum() == GameStageEnum.PROGRESS) {
                area.audience()
                        .message(
                                area.message(SkyIslandMessages.PLAYER_CREATE_PORTAL)
                                        .replace(
                                                "%player%",
                                                CoreMessages.formatPlayerName(plugin, player)));
            }
        }

        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityEnterNetherPortal(EntityPortalEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (area.notInArea(player.getLocation())) {
                return;
            }
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerEnterNetherPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        if (area.notInArea(player.getLocation())) {
            return;
        }
        event.setCancelled(true);
    }
}
