package ink.ziip.championshipscore.api.game.arena;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.start.StartReadiness;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** Asynchronously warms landing chunks and keeps them resident for the lifetime of a game round. */
public final class ArenaChunkPreloader {
    // Bukkit tickets belong to the plugin, not to an individual match. All access occurs on main.
    private static final Map<ChampionshipsCore, Map<ChunkTicket, Lease>> leases =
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
            @NotNull ChampionshipsCore plugin,
            @NotNull Collection<Location> locations,
            int radius,
            @NotNull Set<ChunkTicket> ownedTickets) {
        return preload(plugin, locations, radius, ownedTickets, () -> plugin.isLoaded());
    }

    public static @NotNull CompletableFuture<Void> preload(
            @NotNull ChampionshipsCore plugin,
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

        List<CompletableFuture<?>> futures = new ArrayList<>(requested.size());
        for (ChunkTicket ticket : requested) {
            World world = ticket.world();
            if (!ticket.loaded())
                return CompletableFuture.failedFuture(
                        new IllegalStateException("Arena world replaced"));
            futures.add(
                    world.getChunkAtAsync(ticket.x(), ticket.z(), true)
                            .thenCompose(
                                    chunk -> {
                                        var applied = new CompletableFuture<Void>();
                                        if (!plugin.isLoaded())
                                            return CompletableFuture.completedFuture(null);
                                        try {
                                            plugin.getServer()
                                                    .getScheduler()
                                                    .runTask(
                                                            plugin,
                                                            () -> {
                                                                try {
                                                                    if (plugin.isLoaded()
                                                                            && current
                                                                                    .getAsBoolean())
                                                                        acquire(
                                                                                plugin,
                                                                                ticket,
                                                                                chunk,
                                                                                ownedTickets);
                                                                    applied.complete(null);
                                                                } catch (RuntimeException failure) {
                                                                    applied.completeExceptionally(
                                                                            failure);
                                                                }
                                                            });
                                        } catch (RuntimeException rejected) {
                                            applied.completeExceptionally(rejected);
                                        }
                                        return applied;
                                    }));
        }
        return StartReadiness.all(futures);
    }

    private static void acquire(
            ChampionshipsCore plugin,
            ChunkTicket ticket,
            org.bukkit.Chunk chunk,
            Set<ChunkTicket> owners) {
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
            @NotNull ChampionshipsCore plugin, @NotNull Set<ChunkTicket> ownedTickets) {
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
