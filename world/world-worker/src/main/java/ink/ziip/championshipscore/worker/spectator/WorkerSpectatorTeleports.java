package ink.ziip.championshipscore.worker.spectator;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class WorkerSpectatorTeleports {

    private volatile boolean closed;
    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();

    public WorkerSpectatorTeleports(
            WorkerMatchSession session, Plugin plugin, PlatformScheduler scheduler) {
        this.session = session;
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    public void forget(UUID player) {
        for (var request : pending.values()) {
            if (player.equals(request.source.uuid()) || player.equals(request.target))
                request.result.complete(false);
        }
    }

    public void close() {
        closed = true;
        clear();
    }

    public void clear() {
        for (var request : List.copyOf(pending.values())) request.result.complete(false);
    }

    public CompletableFuture<Boolean> request(
            Player viewer,
            PlayerSnapshot source,
            List<PlayerSnapshot> candidates,
            Location fallback,
            boolean automatic) {
        if (closed) return CompletableFuture.completedFuture(false);
        var next = new Request(viewer, source, automatic);
        var previous = pending.put(source.uuid(), next);
        if (previous != null) {
            if (previous.viewer == viewer && previous.source == source && !automatic) {
                // Only the initial automatic request represents admission. Superseded
                // manual requests complete false while the admission follows the winner.
                next.admission = previous.admission;
                previous.admission = null;
            }
            if (previous.result != next.admission) previous.result.complete(false);
        }
        next.result.whenComplete(
                (ok, error) -> {
                    pending.remove(source.uuid(), next);
                    var admission = next.admission;
                    if (admission != null && admission != next.result)
                        admission.complete(Boolean.TRUE.equals(ok));
                });
        try {
            next.capture(candidates.iterator(), fallback)
                    .thenCompose(next::preload)
                    .thenCompose(next::apply)
                    .whenComplete(
                            (ok, error) -> {
                                if (pending.get(source.uuid()) != next) return;
                                if (error != null) next.result.completeExceptionally(error);
                                else next.result.complete(Boolean.TRUE.equals(ok));
                            });
        } catch (RuntimeException failure) {
            next.result.completeExceptionally(failure);
        }
        return next.result;
    }

    /** A target connection and the exact location whose chunk was loaded. */
    public record Destination(
            Location location, Player target, PlayerSnapshot snapshot, boolean requireGameplay) {
        public boolean current(WorkerMatchSession session) {
            if (snapshot == null) return target == null;
            return session.current(snapshot)
                    && session.owns(snapshot.uuid())
                    && (!requireGameplay || session.isRunningPlayer(snapshot.uuid()))
                    && session.onlinePlayer(snapshot.uuid()) == target;
        }
    }

    private final class Request {
        private final Player viewer;
        private final PlayerSnapshot source;
        private final boolean automatic;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private volatile CompletableFuture<Boolean> admission;
        private volatile UUID target;

        Request(Player viewer, PlayerSnapshot source, boolean automatic) {
            this.viewer = viewer;
            this.source = source;
            this.automatic = automatic;
            if (automatic) admission = result;
        }

        private boolean current() {
            return !closed
                    && !result.isDone()
                    && pending.get(source.uuid()) == this
                    && session.state() != MatchState.SETTLING
                    && session.currentSpectator(source);
        }

        private boolean allowed(Location at) {
            if (at == null || !at.isWorldLoaded()) return false;
            var world = at.getWorld();
            return world != null
                    && session.worlds().ownsWorldName(world.getName())
                    && plugin.getServer().getWorld(world.getName()) == world;
        }

        private boolean eligible(Player player, PlayerSnapshot snapshot) {
            return current()
                    && session.connected(player, snapshot)
                    && !player.isDead()
                    && (!automatic
                            || (session.isRunningPlayer(snapshot.uuid())
                                    && !SpectatorStateService.isSpectatorMode(
                                            player.getGameMode())));
        }

        private CompletableFuture<Destination> capture(
                java.util.Iterator<PlayerSnapshot> candidates, Location fallback) {
            while (current() && candidates.hasNext()) {
                var snapshot = candidates.next();
                var player = session.onlinePlayer(snapshot.uuid());
                if (player == null) continue;
                target = snapshot.uuid();
                return scheduler
                        .supplyEntity(
                                player,
                                () -> {
                                    if (!eligible(player, snapshot)) return null;
                                    var at = player.getLocation();
                                    return allowed(at)
                                            ? new Destination(at, player, snapshot, automatic)
                                            : null;
                                })
                        .thenCompose(
                                destination ->
                                        destination == null
                                                ? capture(candidates, fallback)
                                                : CompletableFuture.completedFuture(destination));
            }
            target = null;
            return CompletableFuture.completedFuture(
                    current() && allowed(fallback)
                            ? new Destination(fallback.clone(), null, null, false)
                            : null);
        }

        private CompletableFuture<Destination> preload(Destination destination) {
            if (!current() || destination == null || !allowed(destination.location()))
                return CompletableFuture.completedFuture(null);
            var at = destination.location();
            return at.getWorld()
                    .getChunkAtAsync(at)
                    .thenCompose(
                            chunk -> {
                                if (!current() || chunk == null)
                                    return CompletableFuture.completedFuture(null);
                                var player = destination.target();
                                if (player == null)
                                    return CompletableFuture.completedFuture(destination);
                                // A player can die or change worlds without leaving the roster
                                // during the load.
                                return scheduler.supplyEntity(
                                        player,
                                        () ->
                                                eligible(player, destination.snapshot())
                                                                && player.getWorld()
                                                                        == at.getWorld()
                                                        ? destination
                                                        : null);
                            });
        }

        private CompletableFuture<Boolean> apply(Destination destination) {
            if (!current() || destination == null) return CompletableFuture.completedFuture(false);
            return scheduler
                    .supplyEntity(
                            viewer,
                            () -> {
                                if (!current()
                                        || !session.connected(viewer, source)
                                        || viewer.isDead()
                                        || !allowed(destination.location())
                                        || !destination.current(session)) return null;
                                return SpectatorProtocolGateway.teleportAsync(
                                        plugin, viewer, destination.location());
                            })
                    .thenCompose(
                            move -> move == null ? CompletableFuture.completedFuture(false) : move);
        }
    }
}
