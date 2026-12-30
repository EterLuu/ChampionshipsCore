package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

public record WarehouseRoom(
        BlockBox area,
        List<BlockBox> entrances,
        List<BlockBox> exits,
        int leftPartition,
        int rightPartition,
        List<ConfiguredLocation> spawns,
        List<Cell> chests,
        List<ConfiguredLocation> barrels,
        List<List<Cell>> bays) {
    static WarehouseRoom read(CourseReader reader, MapSettings settings) {
        var area = reader.box(settings, "area");
        var entrances =
                settings.distinctRows("entrances", EntryTrack.COUNT, row -> reader.gate(row, ""));
        var exits = settings.distinctRows("exits", 3, row -> reader.gate(row, ""));
        var partitions = settings.integers("partitions-x", 2);
        var spawns = reader.spawns(settings, "spawns", area);
        var chests = settings.distinctRows("chests", 2, row -> cell(row, area));
        var barrels =
                settings.distinctRows(
                        "barrels",
                        4,
                        row -> {
                            var p = reader.point(row, "");
                            if (p != null
                                    && (!BlockBox.integral(p.toVector())
                                            || area != null && !area.contains(p.toVector())))
                                row.reject();
                            return p;
                        });
        var racks = settings.distinctRows("racks", RACKS, row -> cell(row, area));
        if (!settings.valid()) return null;
        int left = partitions.getFirst(), right = partitions.getLast();
        if (left <= area.minBlockX() || left >= right || right >= area.maxBlockX())
            settings.reject("partitions-x");
        for (var exit : exits)
            if (!area.contains(exit) || exit.minBlockZ() != exits.getFirst().minBlockZ())
                settings.reject("exits");
        var room =
                new WarehouseRoom(
                        area,
                        entrances,
                        exits,
                        left,
                        right,
                        spawns,
                        chests,
                        barrels,
                        shelves(settings, area, racks));
        for (int i = 0; i < spawns.size(); i++) {
            var p = spawns.get(i).toVector();
            if (!room.contains(i, p, false)) settings.reject("spawns[" + i + "]");
        }
        return room;
    }

    private static Cell cell(MapSettings row, BlockBox area) {
        var v = row.vector("");
        if (v == null) return null;
        if (!BlockBox.integral(v) || area != null && !area.contains(v)) row.reject();
        return new Cell(v.getBlockX(), v.getBlockY(), v.getBlockZ());
    }

    /** Each bay has two faces and two tiers, all carrying the same stock. */
    private static List<List<Cell>> shelves(MapSettings settings, BlockBox area, List<Cell> racks) {
        var bays = new ArrayList<List<Cell>>();
        for (int i = 0; i < racks.size(); i++) {
            var rack = racks.get(i);
            int y = rack.y(), z = rack.z();
            if (!area.contains(rack.x() - 1, y, z - 1)
                    || !area.contains(rack.x() + 1, y + 2, z + 1))
                settings.reject("racks[" + i + "]");
            for (int j = 0; j < i; j++) {
                var other = racks.get(j);
                if (Math.abs(rack.x() - other.x()) < BAYS_PER_RACK
                        && Math.abs(y - other.y()) <= 2
                        && Math.abs(z - other.z()) <= 2) settings.reject("racks[" + i + "]");
            }
            for (int x = rack.x() - 1; x <= rack.x() + 1; x++)
                bays.add(
                        List.of(
                                new Cell(x, y, z - 1),
                                new Cell(x, y, z + 1),
                                new Cell(x, y + 2, z - 1),
                                new Cell(x, y + 2, z + 1)));
        }
        return bays;
    }

    public WarehouseRoom {
        entrances = List.copyOf(entrances);
        exits = List.copyOf(exits);
        spawns = List.copyOf(spawns);
        chests = List.copyOf(chests);
        barrels = List.copyOf(barrels);
        bays = bays.stream().map(List::copyOf).toList();
    }

    public static final int RACKS = 8;
    public static final int BAYS_PER_RACK = 3;
    public static final int SLOT_COUNT = RACKS * BAYS_PER_RACK;

    public int stockSlot(int x, int y, int z) {
        for (int i = 0; i < bays.size(); i++) {
            var bay = bays.get(i);
            if (bay.getFirst().x() != x) continue;
            for (int j = 0; j < bay.size(); j++) if (bay.get(j).at(x, y, z)) return i;
        }
        return -1;
    }

    public Material stock(int x, int y, int z, List<Material> stock) {
        int slot = stockSlot(x, y, z);
        return slot >= 0 && slot < stock.size() ? stock.get(slot) : null;
    }

    public static boolean miner(int slot) {
        return slot == 1 || slot == 2;
    }

    public Cell chest(int slot) {
        return chests.get(slot == 0 ? 0 : 1);
    }

    public boolean barrel(int x, int y, int z) {
        for (int i = 0; i < barrels.size(); i++) {
            var barrel = barrels.get(i);
            if (x == barrel.x() && y == barrel.y() && z == barrel.z()) return true;
        }
        return false;
    }

    public boolean contains(int slot, Vector position, boolean cleared) {
        int x = position.getBlockX(), y = position.getBlockY(), z = position.getBlockZ();
        if (y < area.minBlockY() || y > area.maxBlockY()) return false;
        if (z < area.minBlockZ()) {
            var gate = entrances.get(slot);
            return gate.containsColumn(x, z);
        }
        if (!area.contains(position)) return false;
        if (cleared) return true;
        if (z >= exits.getFirst().minBlockZ()) return false;
        if (slot == 0) return x <= leftPartition;
        if (slot == 3) return x >= rightPartition;
        return x >= leftPartition && x <= rightPartition;
    }
}
