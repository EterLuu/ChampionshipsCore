package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.List;

/** Constraints common to all rooms, in source-world coordinates. */
public record CourseReader(BlockBox bounds) {
    public static VerificationCourse read(MapSettings settings) {
        var bounds = settings.box("bounds");
        if (bounds != null
                && (!BlockBox.integral(bounds.min())
                        || !BlockBox.integral(bounds.max())
                        || !withinWorld(bounds.min())
                        || !withinWorld(bounds.max()))) settings.reject("bounds");
        var step = settings.vector("replication.step");
        if (step != null
                && (!BlockBox.integral(step)
                        || !withinWorld(step)
                        || bounds != null && bounds.overlaps(bounds.translated(step))))
            settings.reject("replication.step");

        var reader = new CourseReader(bounds);
        reader.point(settings, "spawns.spectator");
        if (settings.has("spawns.introduction")) reader.point(settings, "spawns.introduction");
        var course = settings.section("course");
        var tracks = EntryTrack.read(reader, course.section("entry"));
        var warehouse = WarehouseRoom.read(reader, course.section("warehouse"));
        var slider = SliderRoom.read(reader, course.section("slider"));
        var joint = JointPlaza.read(reader, course.section("joint"));
        var park = ParkGarden.read(reader, course.section("park"));
        var sprint = SprintStadium.read(reader, course.section("sprint"));
        if (!course.valid() || bounds == null || step == null) return null;
        var result =
                new VerificationCourse(
                        bounds,
                        new RowArenaGrid(bounds.min(), step),
                        tracks,
                        warehouse,
                        slider,
                        joint,
                        park,
                        sprint);
        result.checkConnections(course);
        return settings.valid() ? result : null;
    }

    private static boolean withinWorld(Vector v) {
        return Math.abs(v.getX()) <= 30_000_000
                && Math.abs(v.getY()) <= 30_000_000
                && Math.abs(v.getZ()) <= 30_000_000;
    }

    BlockBox box(MapSettings row, String key) {
        var box = row.box(key);
        if (box != null
                && (!BlockBox.integral(box.min())
                        || !BlockBox.integral(box.max())
                        || bounds != null && !bounds.contains(box))) row.reject(key);
        return box;
    }

    BlockBox floorArea(MapSettings row, String key) {
        var area = box(row, key);
        if (area != null
                && bounds != null
                && (area.minBlockY() <= bounds.minBlockY()
                        || area.minBlockY() >= bounds.maxBlockY())) row.reject(key);
        return area;
    }

    BlockBox gate(MapSettings row, String key) {
        var box = floorArea(row, key);
        if (box != null
                && bounds != null
                && (box.minBlockX() <= bounds.minBlockX()
                        || box.maxBlockX() >= bounds.maxBlockX()
                        || box.maxBlockY() >= bounds.maxBlockY())) row.reject(key);
        return box;
    }

    ConfiguredLocation point(MapSettings row, String key) {
        var p = row.point(key);
        if (p != null
                && (p.world() != null
                        || Math.abs(p.pitch()) > 90
                        || bounds != null && !bounds.contains(p.toVector()))) row.reject(key);
        return p;
    }

    ConfiguredLocation spawn(MapSettings row, String key, BlockBox area) {
        var p = point(row, key);
        if (p != null
                && (bounds != null
                                && (p.y() < bounds.minBlockY() + 1 || p.y() >= bounds.maxBlockY())
                        || area != null && !area.contains(p.toVector()))) row.reject(key);
        return p;
    }

    List<ConfiguredLocation> spawns(MapSettings row, String key, BlockBox area) {
        return row.distinctRows(key, EntryTrack.COUNT, child -> spawn(child, "", area));
    }

    ConfiguredLocation anchor(MapSettings row, String key, int... directions) {
        var p = point(row, key);
        if (p != null
                && (!BlockBox.integral(p.toVector())
                        || p.pitch() != 0
                        || Arrays.stream(directions).noneMatch(yaw -> yaw == p.yaw())))
            row.reject(key);
        return p;
    }
}
