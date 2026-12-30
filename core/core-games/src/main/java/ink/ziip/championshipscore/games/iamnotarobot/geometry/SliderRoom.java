package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static ink.ziip.championshipscore.games.iamnotarobot.model.SliderPuzzle.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderStationId;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

public record SliderRoom(
        BlockBox area,
        BlockBox entrance,
        BlockBox exit,
        List<ConfiguredLocation> spawns,
        List<Station> stations) {
    static SliderRoom read(CourseReader reader, MapSettings settings) {
        var area = reader.box(settings, "area");
        var entrance = reader.gate(settings, "entrance");
        var exit = reader.gate(settings, "exit");
        var spawns = reader.spawns(settings, "spawns", area);
        var ids = SliderStationId.values();
        var rows = settings.rows("stations");
        if (rows.size() != ids.length) settings.reject("stations");
        var stations = new ArrayList<Station>();
        for (int i = 0; i < Math.min(rows.size(), ids.length); i++)
            stations.add(Station.read(reader, rows.get(i), ids[i], area, entrance));
        if (!settings.valid()) return null;
        if (!area.contains(entrance)
                || entrance.minBlockZ() != area.minBlockZ()
                || entrance.maxBlockZ() >= exit.minBlockZ()) settings.reject("entrance");
        if (!area.contains(exit) || exit.maxBlockZ() != area.maxBlockZ()) settings.reject("exit");
        var room = new SliderRoom(area, entrance, exit, spawns, stations);
        for (int i = 0; i < spawns.size(); i++) {
            var p = spawns.get(i).toVector();
            if (p.getZ() < entrance.maxBlockZ() + 1 || !room.contains(p, false))
                settings.reject("spawns[" + i + "]");
        }
        for (var station : stations)
            for (int i = 0; i <= LAST + 1; i++)
                if (room.station(station.railX(i), (int) station.rail.y(), station.trench())
                        != station.id) rows.get(station.id.ordinal()).reject("rail");
        return room;
    }

    public SliderRoom {
        spawns = List.copyOf(spawns);
        stations = List.copyOf(stations);
    }

    /** Screen anchor is the top left backing block as seen by the viewer. Rail starts at grip 0. */
    public record Station(
            SliderStationId id,
            ConfiguredLocation screen,
            ConfiguredLocation rail,
            ConfiguredLocation outside,
            ConfiguredLocation nameplate) {
        private static Station read(
                CourseReader reader,
                MapSettings row,
                SliderStationId id,
                BlockBox area,
                BlockBox entrance) {
            var screen = reader.anchor(row, "screen", 0, 180);
            var rail = reader.spawn(row, "rail", area);
            var outside = reader.spawn(row, "outside", area);
            if (!row.valid() || entrance == null) return null;
            var facing =
                    new Vector(
                            (entrance.minBlockX() + entrance.maxBlockX() + 1) * .5 - outside.x(),
                            0,
                            entrance.minBlockZ() - outside.z());
            var label = outside.toVector().toLocation(null).add(0, 2.6, 0).setDirection(facing);
            if (reader.bounds() != null && !reader.bounds().contains(label.toVector()))
                row.reject("outside");
            var station =
                    new Station(id, screen, rail, outside, LocationConfig.captureLocal(label));
            if (Math.abs(rail.yaw()) != 90 || rail.pitch() != 0 || rail.y() != Math.floor(rail.y()))
                row.reject("rail");
            if (area != null) {
                if (!area.contains(screen.toVector())
                        || !area.contains(
                                station.mapX(MAP_COLUMNS - 1),
                                station.mapY(MAP_ROWS - 1),
                                screen.z() + station.step())) row.reject("screen");
                if (!area.contains(station.railX(0), rail.y(), rail.z() + station.step())
                        || !area.contains(station.railX(LAST + 1), rail.y() + 1, rail.z()))
                    row.reject("rail");
            }
            return station;
        }

        public int step() {
            return screen.yaw() == 0 ? 1 : -1;
        }

        public int run() {
            return rail.yaw() == -90 ? 1 : -1;
        }

        public int mapX(int column) {
            return (int) screen.x() + step() * column;
        }

        public int mapY(int row) {
            return (int) screen.y() - row;
        }

        public double planeZ(double depth) {
            return screen.z() + (step() == 1 ? 1 : 0) + step() * depth;
        }

        /** Position 0 marks the entrance. Positions 1 through 23 are the grips. */
        public int railX(int col) {
            return (int) Math.floor(rail.x()) + (col - 1) * run();
        }

        public double frameZ() {
            return planeZ(1 / 32.0);
        }

        public int trench() {
            return (int) Math.floor(rail.z());
        }

        public int holdingColumn(int x, int y, int z) {
            int c = (x - railX(1)) * run();
            return y == rail.y() && z == trench() && c >= 0 && c <= LAST ? c : -1;
        }

        public double viewerLeft(double slideX, double width) {
            return run() == step() ? slideX : MAP_COLUMNS - slideX - width;
        }
    }

    public Station station(SliderStationId id) {
        return stations.get(id.ordinal());
    }

    public SliderStationId station(int x, int y, int z) {
        for (int i = 0; i < stations.size(); i++) {
            var s = stations.get(i);
            if (y == s.rail.y()
                    && z == s.trench()
                    && (x == s.railX(0) || s.holdingColumn(x, y, z) >= 0)) return s.id;
        }
        return null;
    }

    public boolean inFrameRange(double x, double z, int range) {
        for (int i = 0; i < stations.size(); i++) {
            var s = stations.get(i);
            double first = x - s.mapX(0) - .5;
            double column = Math.clamp(Math.rint(first * s.step()), 0, MAP_COLUMNS - 1);
            double dx = first - s.step() * column;
            double dz = z - s.frameZ();
            if (dx * dx + dz * dz <= range * range) return true;
        }
        return false;
    }

    public boolean contains(Vector position, boolean cleared) {
        int y = position.getBlockY(), z = position.getBlockZ();
        if (!area.contains(position)) return false;
        if (z <= entrance.maxBlockZ() && y <= entrance.maxBlockY())
            return entrance.contains(position);
        if (z >= exit.minBlockZ() && y <= exit.maxBlockY())
            return cleared && exit.contains(position);
        return true;
    }
}
