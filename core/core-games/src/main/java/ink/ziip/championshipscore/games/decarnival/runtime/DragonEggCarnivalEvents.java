package ink.ziip.championshipscore.games.decarnival.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.DragonEggCarnivalMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderDragonPart;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class DragonEggCarnivalEvents {
    private final DragonEggCarnivalSession session;
    private final Map<UUID, UUID> crystalAttackers = new HashMap<>();

    private final RuntimePlugin plugin;

    public DragonEggCarnivalEvents(DragonEggCarnivalSession session) {
        this.session = session;
        this.plugin = session.slot().plugin();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) player.removeScoreboardTag("final");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (session.slot().notAreaPlayer(player)) return;
        if (session.slot().notInArea(player.getLocation())) return;
        if (session.stage() != GameStageEnum.PROGRESS) event.setCancelled(true);
    }

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player) || session.slot().isIntroductionPhase()) return;

        Location location = player.getLocation();
        if (!session.slot().notInArea(location)) return;
        GameStageEnum stage = session.stage();
        if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
            session.teleportPlayerToSpawnLocation(player);
            return;
        }
        if (stage != GameStageEnum.PROGRESS) return;
        if (session.slot().isManagedSpectator(player)) {
            if (location.getY() <= -64D) player.teleport(session.spectatorSpawn());
            return;
        }

        session.teleportPlayerToSpawnLocation(player);
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team != null) {
            session.slot()
                    .audience()
                    .message(
                            DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_OUT_OF_BORDER.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, player)));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCrystalDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal)) return;
        if (session.stage() != GameStageEnum.PROGRESS) return;
        if (session.slot().notInArea(crystal.getLocation())) return;
        Player player = causingPlayer(event);
        if (player == null) player = crystalChainAttacker(event);
        if (player == null || !session.isGameplayParticipant(player)) return;
        crystalAttackers.put(crystal.getUniqueId(), player.getUniqueId());
        Player creditedPlayer = player;

        session.slot()
                .scheduleGameplayAction(
                        creditedPlayer,
                        () -> {
                            if (!crystal.isValid() || crystal.isDead()) {
                                session.recordCrystalDestroyed(
                                        creditedPlayer, crystal.getUniqueId());
                            }
                        },
                        1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDragonDamaged(EntityDamageEvent event) {
        EnderDragon dragon =
                switch (event.getEntity()) {
                    case EnderDragon direct -> direct;
                    case EnderDragonPart part -> part.getParent();
                    default -> null;
                };
        if (dragon == null || session.stage() != GameStageEnum.PROGRESS) return;
        if (session.slot().notInArea(dragon.getLocation())) return;
        Player player = causingPlayer(event);
        if (player == null) player = crystalChainAttacker(event);
        if (player == null || session.slot().notAreaPlayer(player)) return;
        AttributeInstance maxHealth = dragon.getAttribute(Attribute.MAX_HEALTH);
        double maximumHealth = maxHealth == null ? dragon.getHealth() : maxHealth.getValue();
        session.recordDragonDamage(player, event.getFinalDamage(), maximumHealth);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEggPickup(EntityPickupItemEvent event) {
        if (event.getRemaining() == 0
                && event.getItem().getItemStack().getType() == Material.DRAGON_EGG
                && event.getEntity() instanceof Player player) session.eggClaimed(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        session.recordAdvancement(player, event.getAdvancement().getKey().getKey());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeamConcretePlaced(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        Material type = event.getItemInHand().getType();
        if (!type.name().endsWith("_CONCRETE")) return;
        session.replenishTeamConcrete(player, event.getItemInHand());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerEnterPortal(PlayerPortalEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())
                || session.slot().isManagedSpectator(event.getPlayer())) event.setCancelled(true);
    }

    private static Player causingPlayer(EntityDamageEvent event) {
        Entity causing = event.getDamageSource().getCausingEntity();
        if (causing instanceof Player player) return player;
        Entity direct = event.getDamageSource().getDirectEntity();
        if (direct instanceof Player player) return player;
        if (direct instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) return player;
        }
        return null;
    }

    private Player crystalChainAttacker(EntityDamageEvent event) {
        Entity causing = event.getDamageSource().getCausingEntity();
        Entity direct = event.getDamageSource().getDirectEntity();
        UUID attackerId =
                causing instanceof EnderCrystal crystal
                        ? crystalAttackers.get(crystal.getUniqueId())
                        : direct instanceof EnderCrystal crystal
                                ? crystalAttackers.get(crystal.getUniqueId())
                                : null;
        return attackerId == null ? null : Bukkit.getPlayer(attackerId);
    }
}
