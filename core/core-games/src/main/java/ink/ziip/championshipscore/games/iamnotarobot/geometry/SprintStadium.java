package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import java.util.List;

public record SprintStadium(
        BlockBox area,
        int finishZ,
        List<ConfiguredLocation> spawns,
        List<ConfiguredLocation> finishSpawns) {
    static SprintStadium read(CourseReader reader, MapSettings settings) {
        var area = reader.floorArea(settings, "area");
        var finish = settings.integer("finish-z");
        var spawns = reader.spawns(settings, "spawns", area);
        var finished = reader.spawns(settings, "finish-spawns", area);
        if (!settings.valid()) return null;
        if (area.minBlockY() + 2 > area.maxBlockY()) settings.reject("area");
        if (finish <= area.minBlockZ() || finish > area.maxBlockZ()) settings.reject("finish-z");
        else {
            for (var p : spawns) if (p.z() >= finish) settings.reject("spawns");
            for (var p : finished) if (p.z() < finish) settings.reject("finish-spawns");
        }
        return new SprintStadium(area, finish, spawns, finished);
    }

    public SprintStadium {
        spawns = List.copyOf(spawns);
        finishSpawns = List.copyOf(finishSpawns);
    }
}
