package ink.ziip.championshipscore.games.skyisland.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.SkyIslandMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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

public class SkyIslandEvents {
    private final SkyIslandSession session;

    private final RuntimePlugin plugin;

    public SkyIslandEvents(SkyIslandSession session) {
        this.session = session;
        this.plugin = session.slot().plugin();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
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
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedByPlayer(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (!session.isGameplayParticipant(player)) {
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
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedDamageByBlock(EntityDamageByBlockEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (session.stage() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedDamageByBlock(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (session.stage() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDropItems(PlayerDropItemEvent event) {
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
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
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
    public void onPlayerFish(PlayerFishEvent event) {
        Player player = event.getPlayer();
        if (!session.isGameplayParticipant(player)) {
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

        if (event.getCaught() instanceof Player caught && session.isGameplayParticipant(caught)) {
            caught.damage(0.00001, player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMountHappyGhast(EntityMountEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getMount() instanceof HappyGhast happyGhast)
                || !session.mounts().isTeamHappyGhast(happyGhast)
                || session.canRideTeamHappyGhast(player, happyGhast)) {
            return;
        }

        event.setCancelled(true);
        CoreMessages.sendActionBar(player, session.message(SkyIslandMessages.WRONG_TEAM_GHAST));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerDamagePlayer(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (!session.isGameplayParticipant(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (session.stage() != GameStageEnum.PROGRESS) {
                return;
            }

            Player attacker =
                    event.getDamager() instanceof Player direct
                            ? direct
                            : event.getDamager() instanceof Projectile projectile
                                            && projectile.getShooter() instanceof Player shooter
                                    ? shooter
                                    : null;
            if (attacker == null || !session.isGameplayParticipant(attacker)) return;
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
                || session.stage() != GameStageEnum.PROGRESS
                || !session.mounts().isTeamHappyGhast(happyGhast)
                || happyGhast.getHealth() > event.getFinalDamage()) {
            return;
        }

        UUID killerUuid = resolvePlayerDamager(event.getDamager());
        if (killerUuid != null && session.isGameplayParticipant(killerUuid)) {
            session.mounts().recordHappyGhastKill(happyGhast, killerUuid);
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

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        if (!event.isCancelled() && event.hasChangedPosition())
            session.warnNearBorder(player, event.getTo());
        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            if (session.stage() == GameStageEnum.PREPARATION) {
                if (!session.slot().isIntroductionPhase())
                    session.teleportPlayerToAssignedTeamSpawn(player);
                return;
            }
            if (session.stage() == GameStageEnum.PROGRESS) {
                if (session.slot().isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(session.spectatorSpawn());
                    }
                } else if (session.isGameplayParticipant(player)) {
                    UUID uuid = player.getUniqueId();
                    // A falling player can emit many movement events before respawn. Once the
                    // elimination has been recorded, do not enqueue another main-thread task on
                    // every event; an unbounded queue here can make a death look like a server
                    // hang.
                    if (session.eliminated(uuid)) {
                        return;
                    }

                    Player assailant = player.getKiller();
                    UUID assailantUuid = assailant == null ? null : assailant.getUniqueId();
                    UUID happyGhastKiller = session.mounts().consumeHappyGhastKiller(player);
                    if (happyGhastKiller != null) {
                        assailantUuid = happyGhastKiller;
                    }

                    // Commit the loss and queue landing even for a team kill or a
                    // missing attacker team. Only the scoring path depends on attribution.
                    session.addDeathPlayer(player);
                    session.slot()
                            .scheduleParticipantRecovery(
                                    player, () -> session.landEliminated(player), 1L);
                    if (assailantUuid != null && session.isGameplayParticipant(assailantUuid)) {
                        ChampionshipTeam playerTeam =
                                plugin.getTeamManager().getTeamByPlayer(player);
                        ChampionshipTeam assailantTeam =
                                plugin.getTeamManager().getTeamByPlayer(assailantUuid);

                        if (playerTeam == null || assailantTeam == null) return;

                        if (playerTeam.equals(assailantTeam)) return;

                        String message = session.message(SkyIslandMessages.KILL_PLAYER_BY_VOID);

                        message =
                                message.replace(
                                                "%player%",
                                                CoreMessages.formatPlayerName(plugin, player))
                                        .replace(
                                                "%killer%",
                                                CoreMessages.formatPlayerName(
                                                        plugin, assailantUuid));

                        session.slot().audience().message(message);
                        session.addPlayerPoints(assailantUuid, session.getKillPoints());
                        Player killerPlayer = Bukkit.getPlayer(assailantUuid);
                        if (killerPlayer != null && killerPlayer.isOnline()) {
                            killerPlayer.playSound(
                                    killerPlayer.getLocation(),
                                    Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                                    0.85F,
                                    1.3F);
                        }

                    } else {

                        String message = session.message(SkyIslandMessages.PLAYER_DEATH_BY_VOID);

                        message =
                                message.replace(
                                        "%player%", CoreMessages.formatPlayerName(plugin, player));
                        session.slot().audience().message(message);
                    }
                }
            }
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
    public void onPortalCreate(PortalCreateEvent event) {
        if (event.getReason() != PortalCreateEvent.CreateReason.FIRE) {
            return;
        }
        if (session.slot().notInArea(event.getBlocks().getFirst().getLocation())) {
            return;
        }
        if (event.getEntity() != null && event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            if (session.stage() == GameStageEnum.PROGRESS) {
                session.slot()
                        .audience()
                        .message(
                                session.message(SkyIslandMessages.PLAYER_CREATE_PORTAL)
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
            if (session.slot().notInArea(player.getLocation())) {
                return;
            }
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerEnterNetherPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notInArea(player.getLocation())) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void spawnCreeper(PlayerInteractEvent event) {
        var player = event.getPlayer();
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || event.getMaterial() != Material.CREEPER_SPAWN_EGG
                || event.getClickedBlock() == null
                || event.getHand() == null
                || session.stage() != GameStageEnum.PROGRESS
                || !session.isGameplayParticipant(player)) return;
        var block = event.getClickedBlock().getRelative(event.getBlockFace());
        if (session.slot().notInArea(block.getLocation()) || !block.isPassable()) return;
        event.setCancelled(true);
        var at = block.getLocation().add(.5, 0, .5);
        var creeper =
                at.getWorld()
                        .spawn(
                                at,
                                Creeper.class,
                                CreatureSpawnEvent.SpawnReason.SPAWNER_EGG,
                                c ->
                                        c.getPersistentDataContainer()
                                                .set(
                                                        new NamespacedKey(
                                                                plugin, "island_creeper_owner"),
                                                        org.bukkit.persistence.PersistentDataType
                                                                .STRING,
                                                        player.getUniqueId().toString()));
        if (creeper.isValid() && player.getGameMode() != GameMode.CREATIVE) {
            var eggs = player.getInventory().getItem(event.getHand());
            if (eggs.getType() == Material.CREEPER_SPAWN_EGG) eggs.subtract();
        }
    }

    static UUID owner(Creeper creeper, RuntimePlugin plugin) {
        var id =
                creeper.getPersistentDataContainer()
                        .get(
                                new NamespacedKey(plugin, "island_creeper_owner"),
                                org.bukkit.persistence.PersistentDataType.STRING);
        try {
            return id == null ? null : UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
