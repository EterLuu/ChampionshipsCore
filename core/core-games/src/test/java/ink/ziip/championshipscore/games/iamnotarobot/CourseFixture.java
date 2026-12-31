package ink.ziip.championshipscore.games.iamnotarobot;

import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.util.*;
import java.util.stream.IntStream;

/** Small test course with short entry tracks and a negative replication step. */
public final class CourseFixture {
    private CourseFixture() {}

    private static Map<String, Number> block(int x, int y, int z) {
        return Map.of("x", x, "y", y, "z", z);
    }

    public static Map<String, Number> point(double x, double y, double z, int yaw) {
        return Map.of("x", x, "y", y, "z", z, "yaw", yaw, "pitch", 0);
    }

    private static Map<String, ?> box(int x, int y, int z, int xx, int yy, int zz) {
        return Map.of("min", block(x, y, z), "max", block(xx, yy, zz));
    }

    private static Map<String, ?> gate(int x, int z) {
        return box(x - 1, 1, z, x + 1, 3, z);
    }

    private static List<?> spawns(int z) {
        return IntStream.range(7, 11).mapToObj(x -> point(x + .5, 1, z + .5, 0)).toList();
    }

    private static Map<String, ?> track(int x) {
        var checkpoints =
                IntStream.of(-27, -22, -17, -12)
                        .mapToObj(
                                z ->
                                        Map.of(
                                                "trigger",
                                                gate(x, z),
                                                "spawn",
                                                point(x + .5, 1, z + .5, 0)))
                        .toList();
        return Map.of(
                "area",
                box(x - 3, 0, -28, x + 3, 7, -7),
                "start-gate",
                gate(x, -25),
                "checkpoints",
                checkpoints,
                "finish",
                gate(x, -8),
                "finish-spawn",
                point(x + .5, 1, -7.5, 0));
    }

    public static YamlConfiguration yaml() {
        var doc = new YamlConfiguration();
        doc.set("dont-edit-this.version", 2);
        doc.set("prepare.published", true);
        doc.set("prepare.dirty", false);
        doc.set("prepare.revision", 1);
        doc.set("prepare.world-built", true);
        doc.set("timer", 360);
        doc.set("name", "venue");
        doc.set("bounds", box(-40, -5, -30, 60, 25, 164));
        doc.set("replication.count", 1);
        doc.set("replication.step", block(-123, 0, 0));
        doc.set("spawns.spectator", point(0, 10, 0, 45));
        var xs = List.of(-6, 4, 14, 24);
        doc.set("course.entry.tracks", xs.stream().map(CourseFixture::track).toList());
        doc.set("course.warehouse.area", box(-11, 1, -4, 29, 8, 18));
        doc.set(
                "course.warehouse.entrances",
                xs.stream().map(x -> box(x - 1, 1, -6, x + 1, 3, -5)).toList());
        doc.set(
                "course.warehouse.exits",
                List.of(gate(-6, 14), box(7, 1, 14, 11, 3, 14), gate(24, 14)));
        doc.set("course.warehouse.partitions-x", List.of(-2, 20));
        doc.set(
                "course.warehouse.spawns",
                xs.stream().map(x -> point(x + .5, 1, -2.5, 0)).toList());
        doc.set("course.warehouse.chests", List.of(block(-8, 2, 4), block(25, 2, 3)));
        doc.set("course.warehouse.barrels", xs.stream().map(x -> point(x, 1, 11, 180)).toList());
        doc.set(
                "course.warehouse.racks",
                IntStream.range(0, 8).mapToObj(i -> block(i % 4 * 5 + 1, 1, i / 4 * 6)).toList());
        doc.set("course.slider.area", box(-28, 1, 19, 46, 20, 38));
        doc.set("course.slider.entrance", box(7, 1, 19, 11, 4, 19));
        doc.set("course.slider.exit", box(7, 1, 38, 11, 4, 38));
        doc.set("course.slider.spawns", spawns(20));
        doc.set(
                "course.slider.stations",
                IntStream.range(0, 4)
                        .mapToObj(
                                i -> {
                                    boolean left = i % 2 == 0, front = i < 2;
                                    return Map.of(
                                            "rail",
                                            point(
                                                    left ? 4.5 : 14.5,
                                                    1,
                                                    front ? 20.5 : 37.5,
                                                    left ? 90 : -90),
                                            "screen",
                                            point(
                                                    (left ? -8 : 11) + (front ? 0 : 15),
                                                    12,
                                                    front ? 19 : 38,
                                                    front ? 0 : 180),
                                            "outside",
                                            point(
                                                    left ? 5.5 : 13.5,
                                                    1,
                                                    front ? 22.5 : 35.5,
                                                    front ? 180 : 0));
                                })
                        .toList());
        doc.set("course.joint.entrance", box(7, 1, 39, 11, 4, 39));
        doc.set("course.joint.yard", box(-20, 1, 40, 40, 13, 81));
        doc.set("course.joint.exit", box(7, 1, 82, 11, 4, 82));
        doc.set("course.joint.spawns", spawns(41));
        doc.set("course.joint.ejection", box(-2, 1, 57, 20, 1, 57));
        doc.set("course.joint.gray-load", point(4, 2, 60, -90));
        doc.set("course.joint.white-load", point(13, 2, 60, 90));
        doc.set("course.joint.button", point(10, 2, 50, 0));
        doc.set("course.joint.title", point(9, 12, 75, 180));
        doc.set("course.joint.status", point(9, 11, 75, 180));
        doc.set("course.joint.progress", point(9, 10, 75, 180));
        doc.set("course.park.area", box(-11, 1, 83, 29, 13, 140));
        doc.set("course.park.exit", box(7, 1, 141, 11, 4, 141));
        doc.set("course.park.spawns", spawns(83));
        doc.set("course.sprint.area", box(5, 1, 142, 12, 8, 159));
        doc.set("course.sprint.spawns", spawns(143));
        doc.set("course.sprint.finish-z", 154);
        doc.set("course.sprint.finish-spawns", spawns(158));
        return doc;
    }

    public static VerificationCourse course() {
        RobotConfig config;
        try {
            config = new RobotConfig(TestObjects.allocate(TestPlugin.class), "venue");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        config.loadFromConfiguration(yaml());
        return Objects.requireNonNull(config.getCourse(), config::settingsError);
    }
}
