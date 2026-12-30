package ink.ziip.championshipscore.games.laserbox.config;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import java.util.ArrayList;
import java.util.List;

/** All match copies in the same world share these lanes. */
public record LaserBoxLesson(ConfiguredLocation spectator, List<Lane> lanes) {
    public static final int REQUIRED_LANES = 4;

    public record Lane(List<ConfiguredLocation> spawns, BlockBox bounds) {}

    static LaserBoxLesson read(MapSettings settings) {
        if (!settings.has("lesson")) return null;
        var spectator = settings.point("lesson.spectator");
        var rows = settings.rows("lesson.lanes");
        if (rows.size() != REQUIRED_LANES) settings.reject("lesson.lanes");
        var lanes = new ArrayList<Lane>();
        for (var row : rows) {
            var bounds = row.box("bounds");
            if (bounds != null && lanes.stream().anyMatch(lane -> lane.bounds().overlaps(bounds)))
                row.reject("bounds");
            var points = new ArrayList<ConfiguredLocation>();
            var spawns = row.rows("spawns");
            if (spawns.isEmpty()) row.reject("spawns");
            for (var spawn : spawns) {
                var point = spawn.point();
                if (point == null) continue;
                if (bounds != null && !bounds.contains(point.toVector())) spawn.reject();
                points.add(point);
            }
            if (bounds != null && !points.isEmpty())
                lanes.add(new Lane(List.copyOf(points), bounds));
        }
        return spectator == null || lanes.size() != REQUIRED_LANES
                ? null
                : new LaserBoxLesson(spectator, List.copyOf(lanes));
    }
}
