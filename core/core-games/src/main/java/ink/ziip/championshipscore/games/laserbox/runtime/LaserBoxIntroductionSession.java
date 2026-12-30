package ink.ziip.championshipscore.games.laserbox.runtime;

import static ink.ziip.championshipscore.games.laserbox.config.LaserBoxLesson.REQUIRED_LANES;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxLesson;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class LaserBoxIntroductionSession implements AutoCloseable {
    private static final double SPAWN_OCCUPANCY_RADIUS_SQUARED = 16.0D;

    private final RuntimePlugin plugin;
    private final World world;
    private final LaserBoxLesson lesson;

    private record Admission(
            LaserBoxSession session, EventScope events, LaserBoxIntroductionRun run) {}

    private final Map<ArenaSlot<LaserBoxConfig>, Admission> admissions = new LinkedHashMap<>();
    private boolean closed;
    private final int[] spawnCursors = new int[REQUIRED_LANES];

    public LaserBoxIntroductionSession(RuntimePlugin plugin, World world, LaserBoxLesson lesson) {
        this.plugin = plugin;
        this.world = world;
        this.lesson = lesson;
    }

    private Location bind(ConfiguredLocation point) {
        return new Location(world, point.x(), point.y(), point.z(), point.yaw(), point.pitch());
    }

    public boolean busy() {
        return !admissions.isEmpty();
    }

    boolean availableTo(LaserBoxSession session) {
        return !closed && session.current();
    }

    private int nextLane(int copyIndex) {
        int[] counts = new int[REQUIRED_LANES];
        for (var admission : admissions.values())
            if (admission.events().active()) counts[admission.run().lane()]++;
        int lane = Math.floorMod(copyIndex, REQUIRED_LANES);
        for (int i = 0; i < REQUIRED_LANES; i++) if (counts[i] < counts[lane]) lane = i;
        return lane;
    }

    LaserBoxIntroductionRun begin(LaserBoxSession session, LaserBoxEvents bindings) {
        if (!availableTo(session)) return null;
        var previous = admissions.get(session.slot());
        if (previous != null) {
            if (ownedBy(session)) return previous.run();
            previous.run().close();
        }
        var scope = session.phaseEvents(GameStageEnum.PREPARATION);
        var run =
                new LaserBoxIntroductionRun(
                        plugin, session, this, nextLane(session.slot().getCopyIndex()));
        admissions.put(session.slot(), new Admission(session, scope, run));
        try {
            bindings.combat(scope);
            return run;
        } catch (RuntimeException | Error failure) {
            run.close();
            throw failure;
        }
    }

    boolean ownedBy(LaserBoxSession session) {
        var admission = admissions.get(session.slot());
        return !closed
                && admission != null
                && admission.session() == session
                && admission.events().active();
    }

    void release(LaserBoxSession session) {
        var admission = admissions.get(session.slot());
        if (admission == null || admission.session() != session) return;
        admissions.remove(session.slot());
        admission.events().close();
        admission.run().retire();
    }

    Location spectatorSpawn() {
        return closed ? null : bind(lesson.spectator());
    }

    boolean contains(int lane, Location location) {
        return !closed
                && lane >= 0
                && lane < lesson.lanes().size()
                && location != null
                && world.equals(location.getWorld())
                && lesson.lanes().get(lane).bounds().contains(location.toVector());
    }

    Location leastPopulatedSpawn(int lane, UUID excluded) {
        var spawns = lesson.lanes().get(lane).spawns();
        List<Location> occupied = new ArrayList<>();
        for (var admission : admissions.values()) {
            if (admission.run().lane() != lane || !admission.events().active()) continue;
            for (Player player : admission.session().players()) {
                if (player.getUniqueId().equals(excluded)) continue;
                Location at = player.getLocation();
                if (at.getWorld() == world) occupied.add(at);
            }
        }
        int minimum = Integer.MAX_VALUE;
        List<Integer> candidates = new ArrayList<>();
        for (int index = 0; index < spawns.size(); index++) {
            Location spawn = bind(spawns.get(index));
            int nearby = 0;
            for (Location at : occupied) {
                double distance = at.distanceSquared(spawn);
                // Prefer an empty pad even when several pads are inside the same radius.
                if (distance < 1.0D) nearby += occupied.size() + 1;
                else if (distance <= SPAWN_OCCUPANCY_RADIUS_SQUARED) nearby++;
            }
            if (nearby < minimum) {
                minimum = nearby;
                candidates.clear();
            }
            if (nearby == minimum) candidates.add(index);
        }
        int selected = candidates.get(Math.floorMod(spawnCursors[lane]++, candidates.size()));
        return bind(spawns.get(selected));
    }

    List<Location> preloadLocations() {
        if (closed) return List.of();
        return lesson.lanes().stream()
                .flatMap(lane -> lane.spawns().stream())
                .map(this::bind)
                .toList();
    }

    @Override
    public void close() {
        closed = true;
        for (var admission : List.copyOf(admissions.values())) {
            var session = admission.session();
            boolean current = admission.events().active() && session.current();
            release(session);
            if (current) session.slot().cancelIntroduction();
        }
    }
}
