package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Frame;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.State;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;

/** Each viewer has an independent warning distance for the nearest hunter. */
final class HuntBorders implements AutoCloseable {
    private static final class View {
        final WorldBorder border = Bukkit.createWorldBorder();
        int warning;
    }

    private final Map<UUID, View> viewers = new HashMap<>();
    private final double x, z;
    private Frame frame;
    private long arrival;
    private double target;
    private boolean closed;

    HuntBorders(Location center, double initial) {
        x = center.getX();
        z = center.getZ();
        target = initial;
        frame = new Frame(State.IDLE, initial, initial, 0);
    }

    void update(long tick, Frame frame) {
        this.frame = frame;
        boolean moving = frame.state() == State.SHRINKING;
        double next = moving ? frame.target() : frame.size();
        long end = moving ? tick + frame.ticksLeft() : 0;
        // The virtual border ticks on the server. Only changes of motion require a broadcast.
        if (next == target && end == arrival) return;
        target = next;
        arrival = end;
        for (var id : List.copyOf(viewers.keySet())) {
            var viewer = Bukkit.getPlayer(id);
            if (viewer == null) viewers.remove(id);
            else apply(viewer, true);
        }
    }

    void apply(Player player, boolean force) {
        if (closed || !force && viewers.containsKey(player.getUniqueId())) return;
        var view =
                viewers.computeIfAbsent(
                        player.getUniqueId(),
                        id -> {
                            var fresh = new View();
                            fresh.border.setCenter(x, z);
                            fresh.border.setDamageAmount(0);
                            fresh.border.setWarningTimeTicks(0);
                            fresh.border.setWarningDistance(0);
                            return fresh;
                        });
        view.border.setSize(frame.size());
        if (frame.state() == State.SHRINKING)
            view.border.changeSize(frame.target(), frame.ticksLeft());
        player.setWorldBorder(view.border);
    }

    void warning(Player player, int distance) {
        var view = viewers.get(player.getUniqueId());
        if (view != null && distance != view.warning) {
            view.border.setWarningDistance(distance);
            view.warning = distance;
        }
    }

    void clear(Player player) {
        var view = viewers.remove(player.getUniqueId());
        if (view != null && player.getWorldBorder() == view.border) player.setWorldBorder(null);
    }

    void forget(UUID id) {
        viewers.remove(id);
    }

    @Override
    public void close() {
        closed = true;
        ResourceCleanup.run(
                viewers.keySet().stream()
                        .map(Bukkit::getPlayer)
                        .filter(Objects::nonNull)
                        .map(p -> (Runnable) () -> clear(p))
                        .toArray(Runnable[]::new));
        viewers.clear();
    }
}
