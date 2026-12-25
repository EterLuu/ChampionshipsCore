package ink.ziip.championshipscore.worker.world;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.world.generation.SafeScatterService;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/**
 * Resolves one safe destination per team and reuses it for every member, including late arrivals.
 */
public final class WorkerTeamScatterService {
    private static final int MAX_CONCURRENT_SEARCHES = 4;
    private final LocationSearch search;

    private interface Teleport {
        CompletableFuture<Boolean> apply(Player player, Location location, BooleanSupplier current);
    }

    private final Teleport teleport;
    private final Runnable cancelSearch;
    private final Map<Integer, CompletableFuture<Location>> destinations =
            new ConcurrentHashMap<>();
    // A UUID is a seat, but only this exact connection can share in-flight work.
    private final Map<Player, CompletableFuture<Void>> teleports = new IdentityHashMap<>();
    private final Set<UUID> placedPlayers = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    public WorkerTeamScatterService(Plugin plugin) {
        PlatformScheduler scheduler = new PlatformScheduler(plugin);
        SafeScatterService safeLocations = new SafeScatterService(plugin);
        search =
                (world, chunk) ->
                        safeLocations.findSafeLocationInChunk(
                                world, chunk.minX() >> 4, chunk.minZ() >> 4);
        cancelSearch = safeLocations::cancelPending;
        teleport =
                (player, location, current) -> move(plugin, scheduler, player, location, current);
    }

    private static CompletableFuture<Boolean> move(
            Plugin plugin,
            PlatformScheduler scheduler,
            Player player,
            Location location,
            BooleanSupplier current) {
        return scheduler
                .supplyEntity(
                        player,
                        () ->
                                current.getAsBoolean()
                                        ? SpectatorProtocolGateway.teleportAsync(
                                                plugin, player, location)
                                        : null)
                .thenCompose(
                        result ->
                                result == null ? CompletableFuture.completedFuture(false) : result)
                .thenCompose(
                        success -> {
                            if (!Boolean.TRUE.equals(success) || !current.getAsBoolean())
                                return CompletableFuture.completedFuture(false);
                            return scheduler.supplyEntity(
                                    player,
                                    () -> {
                                        if (!current.getAsBoolean()) return false;
                                        player.setFallDistance(0F);
                                        player.setFireTicks(0);
                                        return true;
                                    });
                        });
    }

    public WorkerTeamScatterService(
            LocationSearch search,
            BiFunction<Player, Location, CompletableFuture<Boolean>> teleport) {
        this.search = search;
        this.teleport = (player, location, current) -> teleport.apply(player, location);
        this.cancelSearch = () -> {};
    }

    public CompletableFuture<Void> prepareAsync(
            World world, Collection<Integer> teamIds, int maxTries) {
        if (cancelled) return CompletableFuture.failedFuture(new CancellationException());
        double diameter =
                world == null ? WorkerScatterPlan.WORLD_SIZE : world.getWorldBorder().getSize();
        var plan = new WorkerScatterPlan(teamIds, ThreadLocalRandom.current(), maxTries, diameter);
        var searches = new Searches(world, plan);
        if (cancelled) return CompletableFuture.failedFuture(new CancellationException());
        searches.dispatch();
        return CompletableFuture.allOf(destinations.values().toArray(CompletableFuture[]::new));
    }

    /** Each team has at most one request in flight. A miss goes to the back of the queue. */
    private final class Searches {
        private record Request(int team, int attempt) {}

        private final World world;
        private final WorkerScatterPlan plan;
        private final ArrayDeque<Request> pending = new ArrayDeque<>();
        private int inFlight;
        private boolean dispatching;
        private boolean failed;

        Searches(World world, WorkerScatterPlan plan) {
            this.world = world;
            this.plan = plan;
            for (int team : plan.teams()) {
                destinations.put(team, new CompletableFuture<>());
                pending.add(new Request(team, 0));
            }
        }

        synchronized void dispatch() {
            // A cached chunk may complete inline. Let the outer loop drain those requests.
            if (dispatching) return;
            dispatching = true;
            try {
                while (!cancelled
                        && !failed
                        && inFlight < MAX_CONCURRENT_SEARCHES
                        && !pending.isEmpty()) {
                    var request = pending.removeFirst();
                    var chunk = plan.next(request.team(), request.attempt());
                    if (chunk == null)
                        throw new IllegalStateException(
                                "No safe Bingo spawn for team "
                                        + request.team()
                                        + " after "
                                        + request.attempt()
                                        + " chunks");
                    inFlight++;
                    search.find(world, chunk)
                            .whenComplete(
                                    (location, failure) ->
                                            complete(request, chunk, location, failure));
                }
            } catch (RuntimeException failure) {
                fail(failure);
            } finally {
                dispatching = false;
            }
        }

        private synchronized void complete(
                Request request,
                WorkerScatterPlan.SearchArea chunk,
                Location location,
                Throwable failure) {
            inFlight--;
            if (cancelled || failed) return;
            if (failure != null) {
                fail(failure);
                return;
            }
            if (location == null)
                pending.addLast(new Request(request.team(), request.attempt() + 1));
            else {
                plan.placed(request.team(), chunk);
                destinations.get(request.team()).complete(location.clone());
            }
            dispatch();
        }

        private void fail(Throwable failure) {
            failed = true;
            pending.clear();
            cancelSearch.run();
            destinations.values().forEach(result -> result.completeExceptionally(failure));
        }
    }

    CompletableFuture<Void> teleportAsync(Player player, int teamId) {
        return teleportAsync(player, teamId, () -> true);
    }

    public CompletableFuture<Void> teleportAsync(
            Player player, int teamId, BooleanSupplier current) {
        if (cancelled) return CompletableFuture.failedFuture(new CancellationException());
        CompletableFuture<Location> destination = destinations.get(teamId);
        if (destination == null)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("No Bingo scatter destination for team " + teamId));
        var completion = new CompletableFuture<Void>();
        synchronized (teleports) {
            if (cancelled) return CompletableFuture.failedFuture(new CancellationException());
            var previous = teleports.putIfAbsent(player, completion);
            if (previous != null) return previous;
        }
        BooleanSupplier connected = () -> !cancelled && current.getAsBoolean() && player.isOnline();
        destination
                .thenCompose(
                        location ->
                                connected.getAsBoolean()
                                        ? teleport.apply(player, location.clone(), connected)
                                        : CompletableFuture.completedFuture(false))
                .handle(
                        (success, failure) -> {
                            // A retired connection no longer participates in the roster barrier.
                            // Only a failed placement of a current player can abort the round.
                            if (!connected.getAsBoolean()) return null;
                            if (failure != null)
                                throw new java.util.concurrent.CompletionException(failure);
                            if (!Boolean.TRUE.equals(success))
                                throw new IllegalStateException(
                                        "Bingo team teleport was rejected: "
                                                + player.getUniqueId());
                            synchronized (teleports) {
                                if (!cancelled) placedPlayers.add(player.getUniqueId());
                            }
                            return null;
                        })
                .whenComplete(
                        (unused, failure) -> {
                            synchronized (teleports) {
                                teleports.remove(player);
                            }
                            if (failure == null) completion.complete(null);
                            else completion.completeExceptionally(failure);
                        });
        return completion;
    }

    public boolean hasPlacedPlayer(UUID playerId) {
        return placedPlayers.contains(playerId);
    }

    public void cancelPending() {
        List<CompletableFuture<Void>> pending;
        synchronized (teleports) {
            cancelled = true;
            pending = List.copyOf(teleports.values());
            teleports.clear();
        }
        pending.forEach(future -> future.cancel(false));
        cancelSearch.run();
        destinations
                .values()
                .forEach(future -> future.completeExceptionally(new CancellationException()));
    }

    @FunctionalInterface
    interface LocationSearch {
        CompletableFuture<Location> find(World world, WorkerScatterPlan.SearchArea chunk);
    }
}
