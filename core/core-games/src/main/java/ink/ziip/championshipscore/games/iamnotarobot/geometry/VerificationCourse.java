package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** All points are in the source world. A lane adds only its runtime translation. */
@Getter
@Accessors(fluent = true)
public final class VerificationCourse {
    public static final int MAX_LANES = 16;
    private final BlockBox bounds;
    private final RowArenaGrid grid;
    private final List<EntryTrack> tracks;
    private final WarehouseRoom warehouse;
    private final SliderRoom slider;
    private final JointPlaza joint;
    private final ParkGarden park;
    private final SprintStadium sprint;

    @Getter(AccessLevel.NONE)
    private final Map<Room, List<BlockBox>> gates;

    VerificationCourse(
            BlockBox bounds,
            RowArenaGrid grid,
            List<EntryTrack> tracks,
            WarehouseRoom warehouse,
            SliderRoom slider,
            JointPlaza joint,
            ParkGarden park,
            SprintStadium sprint) {
        this.bounds = bounds;
        this.grid = grid;
        this.tracks = List.copyOf(tracks);
        this.warehouse = warehouse;
        this.slider = slider;
        this.joint = joint;
        this.park = park;
        this.sprint = sprint;
        var passage = new ArrayList<>(warehouse.exits());
        passage.add(slider.entrance());
        gates =
                Map.of(
                        Room.ENTRY,
                        warehouse.entrances(),
                        Room.WAREHOUSE,
                        List.copyOf(passage),
                        Room.SLIDER,
                        List.of(slider.exit()),
                        Room.JOINT,
                        List.of(joint.exit()),
                        Room.PARK,
                        List.of(park.exit()));
    }

    void checkConnections(MapSettings course) {
        for (int i = 0; i < tracks.size(); i++) {
            var area = tracks.get(i).area();
            var gate = warehouse.entrances().get(i);
            if (area.maxBlockZ() + 1 != gate.minBlockZ()
                    || gate.maxBlockZ() + 1 != warehouse.area().minBlockZ()
                    || area.minBlockX() > gate.maxBlockX()
                    || area.maxBlockX() < gate.minBlockX()) {
                course.reject("entry.tracks[" + i + "].area");
                course.reject("warehouse.entrances[" + i + "]");
            }
        }
        if (warehouse.area().maxBlockZ() + 1 != slider.area().minBlockZ()) {
            course.reject("warehouse.area");
            course.reject("slider.area");
        }
        if (slider.exit().maxBlockZ() + 1 != joint.entrance().minBlockZ()) {
            course.reject("slider.exit");
            course.reject("joint.entrance");
        }
        if (joint.exit().maxBlockZ() + 1 != park.area().minBlockZ()) {
            course.reject("joint.exit");
            course.reject("park.area");
        }
        if (park.exit().maxBlockZ() + 1 != sprint.area().minBlockZ()) {
            course.reject("park.exit");
            course.reject("sprint.area");
        }
    }

    public enum Room {
        ENTRY,
        WAREHOUSE,
        SLIDER,
        JOINT,
        PARK,
        SPRINT;

        public Room previous() {
            return switch (this) {
                case ENTRY -> throw new IllegalStateException("No room before entry");
                case WAREHOUSE -> ENTRY;
                case SLIDER -> WAREHOUSE;
                case JOINT -> SLIDER;
                case PARK -> JOINT;
                case SPRINT -> PARK;
            };
        }
    }

    private int insideZ(Room room, int slot) {
        return switch (room) {
            case ENTRY -> tracks.get(slot).area().minBlockZ();
            case WAREHOUSE -> warehouse.area().minBlockZ();
            case SLIDER -> slider.entrance().maxBlockZ() + 1;
            case JOINT -> joint.entrance().minBlockZ();
            case PARK -> park.area().minBlockZ();
            case SPRINT -> sprint.area().minBlockZ();
        };
    }

    private boolean contains(Room room, int slot, Vector p, boolean cleared) {
        return switch (room) {
            case ENTRY -> tracks.get(slot).area().contains(p);
            case WAREHOUSE -> warehouse.contains(slot, p, cleared);
            case SLIDER -> slider.contains(p, cleared);
            case JOINT -> joint.contains(p, cleared);
            case PARK -> park.area().contains(p) || cleared && park.exit().contains(p);
            case SPRINT -> sprint.area().contains(p);
        };
    }

    public boolean entered(Room room, int slot, Vector position, double minZ) {
        return minZ >= insideZ(room, slot) && contains(room, slot, position, false);
    }

    public boolean allows(Room room, int slot, Vector position, boolean begun) {
        if (contains(room, slot, position, false)
                && (!begun || position.getZ() >= insideZ(room, slot))) return true;
        if (begun || room == Room.ENTRY) return false;
        Room previous = room.previous();
        return position.getZ() >= insideZ(previous, slot)
                && contains(previous, slot, position, true);
    }

    public ConfiguredLocation restoreSpawn(Room room, int slot) {
        return switch (room) {
            case ENTRY -> throw new IllegalStateException("Use the personal entry checkpoint");
            case WAREHOUSE -> warehouse.spawns().get(slot);
            case SLIDER -> slider.spawns().get(slot);
            case JOINT -> joint.spawns().get(slot);
            case PARK -> park.spawns().get(slot);
            case SPRINT -> sprint.spawns().get(slot);
        };
    }

    public boolean gateOccupied(Room cleared, BoundingBox box) {
        var doors = gates.get(cleared);
        if (doors == null) return false;
        for (int i = 0; i < doors.size(); i++) if (doors.get(i).overlaps(box)) return true;
        return false;
    }

    public void setStartGate(World world, Vector delta, boolean open) {
        for (var track : tracks) setGateBlocks(world, delta, track.startGate(), open);
    }

    public void setGate(World world, Vector delta, Room cleared, boolean open) {
        if (cleared == Room.SPRINT) throw new IllegalArgumentException("No gate after sprint");
        for (var gate : gates.get(cleared)) setGateBlocks(world, delta, gate, open);
    }

    private static void setGateBlocks(World world, Vector delta, BlockBox gate, boolean open) {
        Material material = open ? Material.AIR : Material.RED_STAINED_GLASS;
        for (int x = gate.minBlockX(); x <= gate.maxBlockX(); x++)
            for (int y = gate.minBlockY(); y <= gate.maxBlockY(); y++)
                for (int z = gate.minBlockZ(); z <= gate.maxBlockZ(); z++)
                    world.getBlockAt(
                                    delta.getBlockX() + x,
                                    delta.getBlockY() + y,
                                    delta.getBlockZ() + z)
                            .setType(material, false);
    }
}
