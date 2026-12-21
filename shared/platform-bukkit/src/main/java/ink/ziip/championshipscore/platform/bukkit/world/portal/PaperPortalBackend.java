package ink.ziip.championshipscore.platform.bukkit.world.portal;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerPortalEvent;

public final class PaperPortalBackend implements Listener {
    private final MultiWorldPortalRouter router;

    PaperPortalBackend(MultiWorldPortalRouter router) {
        this.router = router;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void player(PlayerPortalEvent event) {
        PortalType kind =
                switch (event.getCause()) {
                    case NETHER_PORTAL -> PortalType.NETHER;
                    case END_PORTAL -> PortalType.ENDER;
                    case END_GATEWAY -> PortalType.END_GATEWAY;
                    default -> null;
                };
        if (kind == null) return;
        var to = route(event.getPlayer(), event.getFrom(), event.getTo(), kind);
        if (to == null) {
            event.setCancelled(true);
            return;
        }
        if (kind == PortalType.END_GATEWAY) return;
        event.setTo(to);
        event.setCanCreatePortal(kind == PortalType.NETHER);
        event.setCreationRadius(16);
        event.setSearchRadius(
                to.getWorld().getEnvironment() == World.Environment.NETHER ? 16 : 128);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void entity(EntityPortalEvent event) {
        var kind = event.getPortalType();
        var to = route(event.getEntity(), event.getFrom(), event.getTo(), kind);
        if (to == null) {
            event.setCancelled(true);
            return;
        }
        if (kind == PortalType.END_GATEWAY) return;
        event.setTo(to);
        event.setCanCreatePortal(kind == PortalType.NETHER);
        event.setCreationRadius(16);
        event.setSearchRadius(
                to.getWorld().getEnvironment() == World.Environment.NETHER ? 16 : 128);
    }

    public static double scale(double coordinate, boolean entering, double diameter) {
        double limit = Math.max(0, diameter / 2 - 16);
        return Math.clamp(entering ? coordinate / 8 : coordinate * 8, -limit, limit);
    }

    private Location route(Entity entity, Location from, Location proposed, PortalType kind) {
        var triad = router.lookup.apply(from.getWorld());
        World target = MultiWorldPortalRouter.destination(triad, from.getWorld(), kind);
        if (target == null) return null;
        if (kind == PortalType.END_GATEWAY)
            return proposed != null && proposed.getWorld() == target ? proposed : null;
        router.departure(entity, triad, target);
        if (kind == PortalType.NETHER) {
            boolean entering = target == triad.nether();
            var diameter = target.getWorldBorder().getSize();
            return new Location(
                    target,
                    scale(from.getX(), entering, diameter),
                    Math.clamp(
                            from.getY(),
                            entering ? 5d : target.getMinHeight() + 2d,
                            entering ? 118d : target.getMaxHeight() - 4d),
                    scale(from.getZ(), entering, diameter),
                    from.getYaw(),
                    from.getPitch());
        }
        if (target == triad.end()) {
            router.platform(target);
            return new Location(target, 100.5, 49, 0.5, 90, 0);
        }
        return proposed != null && proposed.getWorld() == target
                ? proposed
                : target.getSpawnLocation();
    }
}
