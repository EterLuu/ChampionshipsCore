package ink.ziip.championshipscore.platform.bukkit.world.portal;

import org.bukkit.World;

/** A portal link can be a persistent LOCAL map or a disposable Worker generation. */
public interface PortalWorldSet {
    World overworld();

    World nether();

    World end();

    default boolean contains(World world) {
        return world == overworld() || world == nether() || world == end();
    }
}
