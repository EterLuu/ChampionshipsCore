package ink.ziip.championshipscore.games.bingo.runtime;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoEventSignals;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveListener;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.UUID;

/**
 * Per-session bingo listener: defers item/statistic progress checks on inventory events (pickup,
 * craft, click) to the next tick (inventory events fire before the item lands), forwards
 * advancement-done events, and keeps same-team friendly fire off during a round. The
 * first-3-minutes PvP grace is enforced at the world level via {@code world.setPVP} (see {@link
 * BingoSession}), not here.
 */
public class BingoEvents implements BingoObjectiveListener {

    private final BingoSession session;

    private final RuntimePlugin plugin;

    public BingoEvents(BingoSession session) {
        this.session = session;
        this.plugin = session.slot().plugin();
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        var p = event.getPlayer();
        session.cardViews.forget(p.getUniqueId());
        session.pushCard(p);
    }

    private boolean running() {
        return session.stage() == GameStageEnum.PROGRESS && session.getRound() != null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventTaskDeath(PlayerDeathEvent event) {
        session.recoverRespawn(event.getEntity(), true);
        if (!running() || session.slot().notAreaPlayer(event.getEntity())) return;
        String cause = BingoEventSignals.resolveDeathCause(event.getEntity());
        if (cause != null) signal(event.getEntity(), BingoEventTrigger.DIE, cause);
    }

    @Override
    public MovementAuthority movementAuthority() {
        return plugin.getMovementAuthority();
    }

    @Override
    public boolean observes(Player player) {
        return running() && session.canObserve(player);
    }

    @Override
    public BingoBlockActions blockActions() {
        return running() ? session.getRound().layoutProgress().blocks() : null;
    }

    @Override
    public void signal(Player player, BingoEventTrigger trigger, String param) {
        session.onEventSignal(player, trigger.key(), param);
    }

    @Override
    public void distinct(Player player, String bucket, String value) {
        session.recordEventDistinct(player, bucket, value);
    }

    @Override
    public void count(Player player, String bucket) {
        session.recordEventCount(player, bucket);
    }

    @Override
    public void requestInventoryScan(Player player) {
        session.requestProgressCheck(player);
    }

    @Override
    public void checkCampfireNextTick(Player player, Block block) {
        var round = session.getRound();
        var layout = round.layoutProgress();
        session.slot()
                .scheduleGameplayAction(
                        player,
                        () -> {
                            if (running()
                                    && session.getRound() == round
                                    && round.layoutProgress() == layout
                                    && BingoEventSignals.campfireFilled(block))
                                signal(player, BingoEventTrigger.FILL_CAMPFIRE, "");
                        },
                        1L);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!running()) return;
        if (event.getWhoClicked() instanceof Player player
                && !session.slot().notAreaPlayer(player)) {
            session.requestProgressCheck(player);
        }
    }

    public void handleRoutedPlayerMoveHigh(org.bukkit.event.player.PlayerMoveEvent event) {
        if (!running()) return;
        double centimeters = BingoRidingTravel.distance(event);
        if (centimeters > 0)
            session.recordRidingMovement(
                    event.getPlayer(),
                    BingoRidingTravel.statistic(event.getPlayer().getVehicle()),
                    centimeters,
                    BingoRidingTravel.Source.PLAYER);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRidingEntityMove(io.papermc.paper.event.entity.EntityMoveEvent event) {
        if (!running()) return;
        recordVehicleTravel(event.getEntity(), event.getFrom(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleMove(VehicleMoveEvent event) {
        if (!running()) return;
        // Living mounts use EntityMoveEvent; keeping these streams disjoint avoids duplicate
        // credit.
        if (event.getVehicle() instanceof Boat
                || event.getVehicle() instanceof org.bukkit.entity.Minecart)
            recordVehicleTravel(event.getVehicle(), event.getFrom(), event.getTo());
    }

    private void recordVehicleTravel(org.bukkit.entity.Entity vehicle, Location from, Location to) {
        org.bukkit.Statistic statistic = BingoRidingTravel.statistic(vehicle);
        if (statistic == null) return;
        double centimeters = BingoRidingTravel.distance(from, to);
        if (centimeters <= 0) return;
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof Player player)
                session.recordRidingMovement(
                        player, statistic, centimeters, BingoRidingTravel.Source.VEHICLE);
        }
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        if (running()) session.onAdvancement(player, event.getAdvancement());
        else event.message(null);
    }

    // Suppress only kit advancements already excluded by BingoStarterKit.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCriterionGrant(PlayerAdvancementCriterionGrantEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        GameStageEnum stage = session.stage();
        // The first inventory change can re-grant kit advancements after preparation.
        if (stage != GameStageEnum.PREPARATION
                && stage != GameStageEnum.COUNTDOWN
                && stage != GameStageEnum.PROGRESS) return;
        NamespacedKey key = event.getAdvancement().getKey();
        if (key != null && BingoStarterKit.conflictingAdvancementKeys().contains(key.getKey())) {
            event.setCancelled(true);
        }
    }

    // ── death respawn ──────────────────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        GameStageEnum stage = session.stage();
        if (stage != GameStageEnum.PREPARATION
                && stage != GameStageEnum.COUNTDOWN
                && stage != GameStageEnum.PROGRESS) return;
        // Vanilla respawns a bedless player at the main-world spawn (the lobby); redirect into the
        // bingo world so a death mid-round doesn't drop the player out of the running game.
        Location respawn =
                ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRespawnLocations
                        .eventDestination(
                                event,
                                session.isGameplayParticipant(player),
                                session::containsWorld,
                                session::getRespawnLocation);
        if (respawn != null && respawn.getWorld() != null) {
            event.setRespawnLocation(respawn);
        }
        session.recoverRespawn(player, false);
    }

    // ── friendly fire off ──────────────────────────────────────────────────────────────────────
    // The first-3-minutes PvP grace is enforced at the world level (BingoSession toggles
    // world.setPVP),
    // so this handler only needs to keep same-team friendly fire off once PvP turns on.

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!running()) return;
        if (!(event.getEntity() instanceof Player victim) || session.slot().notAreaPlayer(victim))
            return;

        UUID attackerId = resolveAttackerId(event.getDamager());
        if (attackerId == null || attackerId.equals(victim.getUniqueId())) return;
        if (sameTeam(victim, attackerId)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        if (!running()) return;
        UUID throwerId = resolveProjectileShooterId(event.getPotion().getShooter());
        if (throwerId == null) return;
        event.getAffectedEntities()
                .removeIf(
                        le ->
                                le instanceof Player victim
                                        && !victim.getUniqueId().equals(throwerId)
                                        && sameTeam(victim, throwerId));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAreaEffectCloudApply(AreaEffectCloudApplyEvent event) {
        if (!running()) return;
        AreaEffectCloud cloud = event.getEntity();
        UUID sourceId = resolveProjectileShooterId(cloud.getSource());
        if (sourceId == null) return;
        event.getAffectedEntities()
                .removeIf(
                        le ->
                                le instanceof Player victim
                                        && !victim.getUniqueId().equals(sourceId)
                                        && sameTeam(victim, sourceId));
    }

    private boolean sameTeam(Player victim, UUID attackerId) {
        if (session.slot().notAreaPlayer(victim)) return false;
        ChampionshipTeam victimTeam = plugin.getTeamManager().getTeamByPlayer(victim);
        if (victimTeam == null) return false;
        ChampionshipTeam attackerTeam = plugin.getTeamManager().getTeamByPlayer(attackerId);
        return victimTeam.equals(attackerTeam);
    }

    private static UUID resolveAttackerId(Entity damager) {
        if (damager instanceof Player player) return player.getUniqueId();
        if (damager instanceof Projectile projectile) {
            return resolveProjectileShooterId(projectile.getShooter());
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player igniter) {
            return igniter.getUniqueId();
        }
        if (damager instanceof Tameable pet && pet.isTamed() && pet.getOwnerUniqueId() != null) {
            return pet.getOwnerUniqueId();
        }
        return null;
    }

    private static UUID resolveProjectileShooterId(ProjectileSource shooter) {
        return shooter instanceof Player player ? player.getUniqueId() : null;
    }
}
