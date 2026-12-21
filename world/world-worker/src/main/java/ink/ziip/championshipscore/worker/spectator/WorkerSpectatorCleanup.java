package ink.ziip.championshipscore.worker.spectator;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorSnapshot;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Restoration data for effects actually applied to a connection. Only the roster grants access. */
final class WorkerSpectatorCleanup {
    record Applied(
            Player player,
            PlayerSnapshot role,
            SpectatorSnapshot original,
            WorkerSpectatorHotbar hotbar) {
        Applied rebind(PlayerSnapshot next) {
            return new Applied(player, next, original, hotbar);
        }
    }

    private final WorkerMatchSession session;
    private final Map<UUID, Applied> applied = new ConcurrentHashMap<>();
    private boolean closed;

    WorkerSpectatorCleanup(WorkerMatchSession session) {
        this.session = session;
    }

    boolean apply(Player player, PlayerSnapshot role, Runnable action) {
        if (!session.connected(player, role)) return false;
        var previous = applied.get(role.uuid());
        var original = previous;
        if (previous == null || previous.player() != player)
            original =
                    new Applied(
                            player,
                            role,
                            SpectatorSnapshot.capture(player, session.gameTime()),
                            new WorkerSpectatorHotbar());
        else if (previous.role() != role) return false;
        // Register before mutating the entity. A concurrent disable either prevents this
        // application or schedules restoration behind it on the same entity thread.
        synchronized (this) {
            if (closed || applied.get(role.uuid()) != previous || !session.connected(player, role))
                return false;
            applied.put(role.uuid(), original);
        }
        action.run();
        return true;
    }

    /** Called once under the registry lock, before the next session admits any entity. */
    synchronized void handoffTo(WorkerSpectatorCleanup next) {
        if (closed) return;
        closed = true;
        applied.forEach(
                (id, state) -> {
                    var role = next.session.participant(id);
                    if (role != null
                            && role.role() == state.role().role()
                            && session.participant(id) == state.role()
                            && next.session.onlinePlayer(id) == state.player()
                            && applied.remove(id, state)) {
                        next.applied.put(id, state.rebind(role));
                    }
                });
        applied.clear();
    }

    /** Only an explicit spectator admission may carry a still-applied state to a new seat. */
    synchronized void rebind(Player player, PlayerSnapshot previous, PlayerSnapshot next) {
        var state = applied.get(next.uuid());
        if (closed
                || state == null
                || state.player() != player
                || !session.current(next)
                || next.role() != ParticipantRole.SPECTATOR
                || state.role().role() != next.role()
                || previous != null && previous != state.role()) return;
        applied.put(next.uuid(), state.rebind(next));
    }

    /** A detached or removed seat may still owe cleanup, but a replacement owns its own effects. */
    synchronized Applied claim(Player player, PlayerSnapshot expected, boolean retained) {
        var id = player.getUniqueId();
        var state = applied.get(id);
        if (state == null
                || state.player() != player
                || expected != null && state.role() != expected) return null;
        var seat = session.participant(id);
        if (seat != null && seat != state.role()) return null;
        if (!retained) applied.remove(id);
        return state;
    }

    void close(
            PlatformScheduler scheduler,
            Predicate<PlayerSnapshot> current,
            Consumer<Applied> restore) {
        List<Applied> snapshot;
        synchronized (this) {
            if (closed) return;
            closed = true;
            snapshot = List.copyOf(applied.values());
        }
        for (var state : snapshot) {
            var player = state.player();
            scheduler
                    .runEntityFuture(
                            player,
                            () -> {
                                if (current.test(state.role())
                                        && player.isOnline()
                                        && session.onlinePlayer(state.role().uuid()) == player
                                        && claim(player, state.role(), false) == state)
                                    restore.accept(state);
                            })
                    .exceptionally(
                            failure -> {
                                Logger.getLogger(WorkerSpectatorCleanup.class.getName())
                                        .log(
                                                Level.WARNING,
                                                "Unable to restore Worker spectator "
                                                        + state.role().uuid(),
                                                failure);
                                return null;
                            });
        }
    }
}
