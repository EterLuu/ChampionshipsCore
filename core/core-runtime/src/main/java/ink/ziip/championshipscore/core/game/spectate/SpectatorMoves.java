package ink.ziip.championshipscore.core.game.spectate;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** An admission can change inside a synchronous teleport or mode-change listener. */
final class SpectatorMoves {
    private static final class Request {
        final Player player;

        Request(Player player) {
            this.player = player;
        }
    }

    private final ConcurrentHashMap<UUID, Request> pending = new ConcurrentHashMap<>();

    void clear() {
        pending.clear();
    }

    void remove(UUID id) {
        pending.remove(id);
    }

    boolean containsKey(UUID id) {
        return pending.containsKey(id);
    }

    boolean replaced(Player quitting) {
        var request = pending.get(quitting.getUniqueId());
        return request != null && request.player != quitting;
    }

    void start(
            Plugin plugin,
            Player player,
            Location destination,
            BooleanSupplier current,
            BooleanSupplier validTarget,
            BooleanSupplier present,
            Consumer<Boolean> completion) {
        var id = player.getUniqueId();
        var request = new Request(player);
        pending.put(id, request);
        BooleanSupplier valid =
                () -> pending.get(id) == request && plugin.isEnabled() && current.getAsBoolean();
        var world = destination.getWorld();
        if (world == null) {
            if (pending.remove(id, request) && current.getAsBoolean()) completion.accept(false);
            return;
        }
        Consumer<Boolean> move =
                loaded -> {
                    try {
                        if (!valid.getAsBoolean()) return;
                        boolean success =
                                loaded
                                        && validTarget.getAsBoolean()
                                        && valid.getAsBoolean()
                                        && player.teleport(destination)
                                        && player.getWorld() == world;
                        if (!valid.getAsBoolean() || success && !present.getAsBoolean()) return;
                        if (valid.getAsBoolean()) completion.accept(success);
                    } finally {
                        pending.remove(id, request);
                    }
                };
        try {
            world.getChunkAtAsync(destination)
                    .whenComplete(
                            (chunk, failure) -> {
                                if (!plugin.isEnabled()) {
                                    pending.remove(id, request);
                                    return;
                                }
                                try {
                                    plugin.getServer()
                                            .getScheduler()
                                            .runTask(
                                                    plugin,
                                                    () ->
                                                            move.accept(
                                                                    failure == null
                                                                            && chunk != null));
                                } catch (RuntimeException rejected) {
                                    pending.remove(id, request);
                                    if (plugin.isEnabled())
                                        plugin.getLogger()
                                                .log(
                                                        java.util.logging.Level.WARNING,
                                                        "Could not schedule spectator move",
                                                        rejected);
                                }
                            });
        } catch (RuntimeException failure) {
            pending.remove(id, request);
            throw failure;
        }
    }
}
