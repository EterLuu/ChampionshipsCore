package ink.ziip.championshipscore.platform.bukkit.world.portal;

import org.bukkit.*;
import org.bukkit.entity.Entity;

@FunctionalInterface
public interface PortalDepartureListener {
    void departing(Entity entity, Location from, World destination);
}
