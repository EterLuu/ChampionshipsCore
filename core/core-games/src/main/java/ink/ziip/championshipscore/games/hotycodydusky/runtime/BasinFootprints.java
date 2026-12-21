package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;

import net.kyori.adventure.text.Component;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Zombie;
import org.joml.Matrix4f;

import java.util.*;

final class BasinFootprints {
    static final int MAX_LIVE_MARKS = 160;

    private record Mark(TextDisplay display, int end) {}

    private final Deque<TextDisplay> idle = new ArrayDeque<>();

    private static final int RANGE = 16;

    // Each live TextDisplay incurs tracking work for the full five seconds.
    // Thin dense trails per source, so one sprinter cannot exhaust another's share.
    static final class TrailBudget {
        private final Map<UUID, Integer> last = new HashMap<>();

        boolean admit(UUID source, int tick, int liveMarks) {
            Integer previous = last.get(source);
            if (liveMarks >= 128 && previous != null && tick - previous < 16) return false;
            last.put(source, tick);
            return true;
        }
    }

    private final TrailBudget budget = new TrailBudget();
    private final RuntimePlugin plugin;
    private final Map<UUID, Integer> counters = new HashMap<>();
    private final Map<UUID, Location> cloneLocations = new HashMap<>();
    private final Deque<Mark> marks = new ArrayDeque<>();
    private boolean left;

    BasinFootprints(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    void tick(int now, Map<Integer, List<Player>> groups) {
        while (!marks.isEmpty() && marks.getFirst().end() <= now) {
            var display = marks.removeFirst().display();
            if (idle.size() < 32 && display.isValid()) {
                display.text(Component.empty());
                idle.addLast(display);
            } else display.remove();
        }
        for (var group : groups.values()) {
            for (Player player : group) {
                int cm = player.getStatistic(Statistic.SPRINT_ONE_CM);
                UUID id = player.getUniqueId();
                int previous = counters.computeIfAbsent(id, ignored -> cm);
                if (cm < previous || cm - previous >= 50) {
                    counters.put(id, cm);
                    if (cm > previous && budget.admit(id, now, marks.size()))
                        stamp(player.getLocation(), player, now);
                }
            }
        }
    }

    void cloneStep(Zombie body, Player owner, int now) {
        UUID id = body.getUniqueId();
        Location at = body.getLocation();
        Location previous = cloneLocations.get(id);
        if (previous == null || previous.getWorld() != at.getWorld()) {
            cloneLocations.put(id, at.clone());
            return;
        }
        double dx = at.getX() - previous.getX();
        double dz = at.getZ() - previous.getZ();
        if (dx * dx + dz * dz >= 0.25) {
            cloneLocations.put(id, at.clone());
            if (budget.admit(id, now, marks.size())) stamp(at.clone(), owner, now);
        }
    }

    private void stamp(Location at, Player owner, int now) {
        var color = BasinAppearance.teamColor(plugin.getTeamManager().getTeamByPlayer(owner));
        var glyph = Component.text(left ? "■    " : "    ■", color);
        left = !left;
        stamp(at, glyph, now);
    }

    void stamp(Location at, Component glyph, int now) {
        at.setPitch(90);
        TextDisplay display =
                marks.size() >= MAX_LIVE_MARKS ? marks.removeFirst().display() : idle.pollFirst();
        if (display != null) {
            if (display.isValid() && display.teleport(at)) {
                display.text(glyph);
                marks.addLast(new Mark(display, now + 100));
                return;
            }
            display.remove();
        }
        display =
                at.getWorld()
                        .spawn(
                                at,
                                TextDisplay.class,
                                e -> {
                                    e.setVisibleByDefault(true);
                                    e.setPersistent(false);
                                    e.setViewRange(RANGE / 64f);
                                    e.text(glyph);
                                    e.setAlignment(TextDisplay.TextAlignment.LEFT);
                                    e.setBackgroundColor(Color.fromARGB(0));
                                    e.setTextOpacity((byte) 90);
                                    e.setTransformationMatrix(
                                            new Matrix4f()
                                                    .translation(0, 0, -0.001f)
                                                    .scale(-1, 1, -1));
                                });
        marks.addLast(new Mark(display, now + 100));
    }

    void forget(UUID id) {
        counters.remove(id);
        cloneLocations.remove(id);
        budget.last.remove(id);
    }

    void close() {
        marks.forEach(m -> m.display().remove());
        marks.clear();
        idle.forEach(TextDisplay::remove);
        idle.clear();
        counters.clear();
        cloneLocations.clear();
        budget.last.clear();
    }
}
