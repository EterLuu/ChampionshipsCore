package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import java.util.List;

public record ParkGarden(BlockBox area, BlockBox exit, List<ConfiguredLocation> spawns) {
    public ParkGarden {
        spawns = List.copyOf(spawns);
    }

    static ParkGarden read(CourseReader reader, MapSettings settings) {
        var area = reader.floorArea(settings, "area");
        var exit = reader.gate(settings, "exit");
        var spawns = reader.spawns(settings, "spawns", area);
        if (!settings.valid()) return null;
        if (exit.minBlockZ() != area.maxBlockZ() + 1
                || exit.maxBlockZ() != exit.minBlockZ()
                || exit.minBlockX() < area.minBlockX()
                || exit.maxBlockX() > area.maxBlockX()) settings.reject("exit");
        return new ParkGarden(area, exit, spawns);
    }
}
