package ink.ziip.championshipscore.core.game.arena;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.start.StartReadiness;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** Asynchronously warms landing chunks and keeps them resident for the lifetime of a game round. */
public final class ArenaChunkPreloader {
    // Bukkit tickets belong to the plugin, not to an individual match. All access occurs on main.
    private static final Map<RuntimePlugin, Map<ChunkTicket, Lease>> leases =
            new IdentityHashMap<>();

    private static final class Lease {
        private int users = 1;
        private final boolean owned;

        private Lease(boolean owned) {
            this.owned = owned;
        }
    }

    private ArenaChunkPreloader() {}

    public static @NotNull CompletableFuture<Void> preload(
            @NotNull RuntimePlugin plugin,
            @NotNull Collection<Location> locations,
            int radius,
            @NotNull Set<ChunkTicket> ownedTickets) {
        return preload(plugin, locations, radius, ownedTickets, () -> plugin.isLoaded());
    }

    public static @NotNull CompletableFuture<Void> preload(
            @NotNull RuntimePlugin plugin,
            @NotNull Collection<Location> locations,
            int radius,
            @NotNull Set<ChunkTicket> ownedTickets,
            @NotNull BooleanSupplier current) {
        Set<ChunkTicket> requested = new LinkedHashSet<>();
        for (Location location : locations) {
            if (location == null || location.getWorld() == null) continue;
            int centerX = location.getBlockX() >> 4;
            int centerZ = location.getBlockZ() >> 4;
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                    requested.add(new ChunkTicket(location.getWorld(), x, z));
                }
            }
        }

        if (requested.isEmpty()) return CompletableFuture.completedFuture(null);
        boolean main = Bukkit.isPrimaryThread();
        Map<ChunkTicket, CompletableFuture<Chunk>> loads = new LinkedHashMap<>();
        try {
            for (ChunkTicket ticket : requested) {
                World world = ticket.world();
                if (!ticket.loaded()) throw new IllegalStateException("Arena world replaced");
                if (main && world.isChunkLoaded(ticket.x(), ticket.z())) {
                    if (!plugin.isLoaded() || !current.getAsBoolean())
                        return CompletableFuture.completedFuture(null);
                    acquire(plugin, ticket, world.getChunkAt(ticket.x(), ticket.z()), ownedTickets);
                } else {
                    loads.put(ticket, world.getChunkAtAsync(ticket.x(), ticket.z(), true));
                }
            }
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        if (loads.isEmpty()) return CompletableFuture.completedFuture(null);

        // Keep failures fail-fast. Only a successful barrier schedules work, so join never blocks.
        return StartReadiness.all(loads.values())
                .thenRunAsync(
                        () -> {
                            for (var load : loads.entrySet()) {
                                if (!plugin.isLoaded() || !current.getAsBoolean()) return;
                                acquire(
                                        plugin,
                                        load.getKey(),
                                        load.getValue().join(),
                                        ownedTickets);
                            }
                        },
                        action -> {
                            if (plugin.isLoaded())
                                plugin.getServer().getScheduler().runTask(plugin, action);
                            else action.run();
                        });
    }

    private static void acquire(
            RuntimePlugin plugin, ChunkTicket ticket, Chunk chunk, Set<ChunkTicket> owners) {
        if (!ticket.loaded())
            throw new IllegalStateException("Arena world replaced during preload");
        if (!owners.add(ticket)) return;
        var pool = leases.computeIfAbsent(plugin, unused -> new HashMap<>());
        try {
            var lease = pool.get(ticket);
            if (lease == null) pool.put(ticket, new Lease(chunk.addPluginChunkTicket(plugin)));
            else lease.users++;
        } catch (RuntimeException failure) {
            owners.remove(ticket);
            if (pool.isEmpty()) leases.remove(plugin);
            throw failure;
        }
    }

    public static void release(
            @NotNull RuntimePlugin plugin, @NotNull Set<ChunkTicket> ownedTickets) {
        var pool = leases.get(plugin);
        RuntimeException failed = null;
        for (var ticket : List.copyOf(ownedTickets)) {
            if (!ownedTickets.remove(ticket) || pool == null) continue;
            var lease = pool.get(ticket);
            if (lease == null || --lease.users > 0) continue;
            pool.remove(ticket);
            if (!lease.owned || !ticket.loaded()) continue;
            try {
                ticket.world().removePluginChunkTicket(ticket.x(), ticket.z(), plugin);
            } catch (RuntimeException failure) {
                if (failed == null) failed = failure;
                else failed.addSuppressed(failure);
            }
        }
        if (pool != null && pool.isEmpty()) leases.remove(plugin);
        if (failed != null) throw failed;
    }

    /** Bukkit worlds can be reloaded with the same name and persistent UID. */
    public record ChunkTicket(@NotNull World world, int x, int z) {
        boolean loaded() {
            return Bukkit.getWorld(world.getName()) == world;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ChunkTicket ticket
                    && world == ticket.world
                    && x == ticket.x
                    && z == ticket.z;
        }

        @Override
        public int hashCode() {
            return 31 * (31 * System.identityHashCode(world) + x) + z;
        }
    }
}
