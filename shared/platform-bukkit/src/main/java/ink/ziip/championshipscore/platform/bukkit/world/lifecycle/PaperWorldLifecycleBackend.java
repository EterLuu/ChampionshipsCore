package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Objects;

public final class PaperWorldLifecycleBackend implements WorldLifecycleBackend {
    private final Plugin plugin;

    public PaperWorldLifecycleBackend(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin);
    }

    private void requireMainThread() {
        if (!plugin.getServer().isPrimaryThread())
            throw new IllegalStateException("Expected Paper main thread");
    }

    @Override
    public World mount(String name, World.Environment environment, long seed) {
        requireMainThread();
        var creator = WorldLifecycleBackend.creator(name, environment, seed);
        var server = plugin.getServer();
        if (server.getWorld(name) != null || server.getWorld(creator.key()) != null)
            throw new IllegalStateException("Dimension already loaded: " + name);
        var world = creator.createWorld();
        if (world == null
                || !world.getName().equals(name)
                || world.getEnvironment() != environment
                || world.getSeed() != seed)
            throw new IllegalStateException("Failed to mount dimension: " + name);
        return world;
    }

    @Override
    public boolean drained(World world) {
        requireMainThread();
        return world.getPlayers().isEmpty()
                && world.getPluginChunkTickets().isEmpty()
                && world.getForceLoadedChunks().isEmpty();
    }

    @Override
    public boolean close(List<World> worlds) {
        WorldLifecycleBackend.requireTriad(worlds);
        return closeFailedMount(worlds);
    }

    @Override
    public boolean closeFailedMount(List<World> worlds) {
        if (!WorldLifecycleBackend.sameGeneration(worlds)) return false;
        requireMainThread();
        var server = plugin.getServer();
        for (var world : worlds) {
            if (server.getWorld(world.getUID()) != world
                    || server.getWorlds().getFirst() == world
                    || !drained(world)) return false;
        }
        // Bukkit fires WorldUnloadEvent itself. A partial cancellation quarantines the whole set.
        for (var world : worlds) if (!server.unloadWorld(world, false)) return false;
        return true;
    }
}
