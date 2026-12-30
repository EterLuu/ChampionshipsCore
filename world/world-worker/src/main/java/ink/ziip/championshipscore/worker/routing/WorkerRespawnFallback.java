package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.logging.Level;

/**
 * Repairs native Folia returns only while this generation, roster and connection still own them.
 */
public final class WorkerRespawnFallback {
    private final WorkerMatchSession session;
    private final PlatformScheduler tasks;
    private final java.util.function.Predicate<UUID> eligible;
    private final java.util.function.Consumer<Player> onArrival;

    public WorkerRespawnFallback(
            WorkerMatchSession session,
            PlatformScheduler tasks,
            java.util.function.Predicate<UUID> eligible,
            java.util.function.Consumer<Player> onArrival) {
        this.session = session;
        this.tasks = tasks;
        this.eligible = eligible;
        this.onArrival = onArrival;
    }

    public void clear() {
        returns.clear();
    }

    public void forget(UUID id) {
        returns.remove(id);
    }

    public void endExit(UUID id) {
        returns.put(id, new PendingReturn(Return.END));
    }

    public enum Return {
        DEATH,
        END
    }

    private static final class PendingReturn {
        private final Return cause;
        private final java.util.concurrent.atomic.AtomicBoolean moving =
                new java.util.concurrent.atomic.AtomicBoolean();

        PendingReturn(Return cause) {
            this.cause = cause;
        }
    }

    private final java.util.concurrent.ConcurrentMap<UUID, PendingReturn> returns =
            new java.util.concurrent.ConcurrentHashMap<>();

    public void death(UUID id) {
        returns.put(id, new PendingReturn(Return.DEATH));
    }

    // Folia 26.3-5's async ServerPlayer.respawn bypasses PlayerRespawnEvent. Recheck after
    // native placement on the owning entity thread. Preserve a bed or anchor in this generation.
    public static boolean needsFallback(
            Return cause, boolean inTriad, boolean inEnd, boolean viewer) {
        if (cause == Return.END) return !inEnd && !inTriad;
        return viewer || !inTriad;
    }

    public void recover(Player player, PlayerSnapshot role) {
        UUID id = role.uuid();
        var request = returns.get(id);

        if (!session.isCurrentRound()
                || request == null
                || player.isDead()
                || !player.isValid()
                || !session.connected(player, role)) return;
        var cause = request.cause;
        var worlds = session.worlds().triad();
        var source = player.getWorld();
        if (cause == Return.END && source == worlds.end()) return;
        boolean viewer = role.role() == ParticipantRole.SPECTATOR;
        if (!viewer && !eligible.test(id)) return;
        if (!request.moving.compareAndSet(false, true)) return;
        if (!needsFallback(cause, worlds.contains(source), source == worlds.end(), viewer)) {
            arrived(player, role, request, true);
            return;
        }
        Location destination =
                cause == Return.DEATH && !viewer
                        ? session.runtime().spawn(id)
                        : session.spectatorLocation();
        if (destination == null || !worlds.contains(destination.getWorld())) {
            request.moving.set(false);
            return;
        }
        try {
            SpectatorProtocolGateway.teleportAsync(session.plugin(), player, destination)
                    .whenComplete(
                            (ok, error) -> {
                                if (!session.isCurrentRound()) {
                                    request.moving.set(false);
                                    return;
                                }
                                Runnable done =
                                        () ->
                                                arrived(
                                                        player,
                                                        role,
                                                        request,
                                                        error == null && Boolean.TRUE.equals(ok));
                                if (!tasks.runEntity(player, done, () -> request.moving.set(false)))
                                    request.moving.set(false);
                            });
        } catch (RuntimeException error) {
            request.moving.set(false);
            session.plugin().getLogger().log(Level.WARNING, "World return failed for " + id, error);
        }
    }

    private void arrived(Player player, PlayerSnapshot role, PendingReturn request, boolean ok) {
        var id = role.uuid();
        try {

            if (!ok
                    || !session.isCurrentRound()
                    || !session.connected(player, role)
                    || player.isDead()
                    || !session.worlds().triad().contains(player.getWorld())
                    || !returns.remove(id, request)) return;
            if (role.role() == ParticipantRole.SPECTATOR)
                session.seats().restoreViewer(player, role);
            else onArrival.accept(player);
        } finally {
            request.moving.set(false);
        }
    }
}
