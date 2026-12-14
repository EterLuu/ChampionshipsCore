package ink.ziip.championshipscore.core.game.manager;

import com.destroystokyo.paper.event.entity.EntityPathfindEvent;

import io.papermc.paper.event.entity.EntityAttemptSpinAttackEvent;
import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import io.papermc.paper.event.entity.EntityCompostItemEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.World;
import org.bukkit.entity.*;
import org.bukkit.event.Event;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.*;
import org.bukkit.event.inventory.InventoryEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.*;
import org.bukkit.event.world.*;

/** Typed extraction for game listeners, including their inherited Bingo objective hooks. */
final class EventActors {
    private EventActors() {}

    private static Player player(Object entity) {
        if (entity instanceof Player p) return p;
        if (entity instanceof Projectile projectile
                && projectile.getShooter() instanceof Player shooter) return shooter;
        if (entity instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player source)
            return source;
        if (entity instanceof TNTPrimed tnt && tnt.getSource() instanceof Player source)
            return source;
        return null;
    }

    static Player primary(Event event) {
        return switch (event) {
            case PlayerEvent e -> e.getPlayer();
            case EntityEvent e -> player(e.getEntity());
            case BlockBreakEvent e -> e.getPlayer();
            case BlockPlaceEvent e -> e.getPlayer();
            case BlockDropItemEvent e -> e.getPlayer();
            case BlockIgniteEvent e -> player(e.getIgnitingEntity());
            case SignChangeEvent e -> e.getPlayer();
            case EntityBlockFormEvent e -> player(e.getEntity());
            case EntityCompostItemEvent e -> player(e.getEntity());
            case InventoryEvent e -> player(e.getView().getPlayer());
            case PlayerLeashEntityEvent e -> e.getPlayer();
            case HangingPlaceEvent e -> e.getPlayer();
            case HangingBreakByEntityEvent e -> player(e.getRemover());
            case GenericGameEvent e -> player(e.getEntity());
            case PortalCreateEvent e -> player(e.getEntity());
            case EntityCollideWithEntityEvent e -> player(e.getEntities().getFirst());
            case VehicleEnterEvent e -> player(e.getEntered());
            case VehicleExitEvent e -> player(e.getExited());
            case VehicleEntityCollisionEvent e -> player(e.getEntity());
            case VehicleDamageEvent e -> player(e.getAttacker());
            case VehicleDestroyEvent e -> player(e.getAttacker());
            case VehicleMoveEvent e ->
                    e.getVehicle().getPassengers().isEmpty()
                            ? null
                            : player(e.getVehicle().getPassengers().getFirst());
            default -> null;
        };
    }

    static Player secondary(Event event) {
        return switch (event) {
            case EntityDamageByEntityEvent e -> player(e.getDamager());
            case EntityTargetEvent e -> player(e.getTarget());
            case EntityPathfindEvent e -> player(e.getTargetEntity());
            case EntityAttemptSpinAttackEvent e -> player(e.getTarget());
            case EntityPushedByEntityAttackEvent e -> player(e.getPushedBy());
            case ProjectileHitEvent e -> player(e.getHitEntity());
            case EntityMountEvent e -> player(e.getMount());
            case EntityTameEvent e -> player(e.getOwner());
            case EntityBreedEvent e -> player(e.getBreeder());
            case PlayerInteractEntityEvent e -> player(e.getRightClicked());
            case PlayerFishEvent e -> player(e.getCaught());
            case PlayerShieldDisableEvent e -> player(e.getDamager());
            case PrePlayerAttackEntityEvent e -> player(e.getAttacked());
            case EntityCollideWithEntityEvent e -> player(e.getEntities().getLast());
            default -> null;
        };
    }

    static World world(Event event) {
        return switch (event) {
            case EntityEvent e -> e.getEntity().getWorld();
            case BlockEvent e -> e.getBlock().getWorld();
            case WorldEvent e -> e.getWorld();
            case VehicleEvent e -> e.getVehicle().getWorld();
            case HangingEvent e -> e.getEntity().getWorld();
            case EntityCollideWithEntityEvent e -> e.getEntities().getFirst().getWorld();
            default -> null;
        };
    }
}
