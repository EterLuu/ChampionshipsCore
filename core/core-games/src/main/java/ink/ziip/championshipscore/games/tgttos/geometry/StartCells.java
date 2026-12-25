package ink.ziip.championshipscore.games.tgttos.geometry;

import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

import java.util.*;

/** The configured Y is the supporting block, never a hint to search lower floors. */
public record StartCells(List<Cell> safe, int total, Cell firstUnsafe) {
    public record Cell(int x, int y, int z) {
        public Location location(World world, TGTTOSConfig config) {
            return new Location(
                    world,
                    x + .5,
                    y + 1,
                    z + .5,
                    config.getPlayerSpawnYaw() == null ? 0 : config.getPlayerSpawnYaw(),
                    config.getPlayerSpawnPitch() == null ? 0 : config.getPlayerSpawnPitch());
        }

        public boolean valid(World world) {
            if (y < world.getMinHeight() || y + 2 >= world.getMaxHeight()) return false;
            Block floor = world.getBlockAt(x, y, z);
            if (floor.isPassable()
                    || SpawnScatterUtil.unsafe(floor)
                    || !clear(world.getBlockAt(x, y + 1, z))
                    || !clear(world.getBlockAt(x, y + 2, z))) return false;
            // Voxel shapes are local to the block. Require support under the player's footprint.
            return floor.getCollisionShape().getBoundingBoxes().stream()
                    .anyMatch(
                            b ->
                                    b.getMaxY() > 0
                                            && b.getMaxY() <= 1
                                            && b.getMinX() <= .2
                                            && b.getMaxX() >= .8
                                            && b.getMinZ() <= .2
                                            && b.getMaxZ() >= .8);
        }

        private static boolean clear(Block b) {
            return b.isPassable() && !SpawnScatterUtil.unsafe(b);
        }
    }

    public static StartCells scan(World world, Vector a, Vector b) {
        if (world == null || a == null || b == null || a.getBlockY() != b.getBlockY())
            return new StartCells(List.of(), 0, null);
        int x0 = Math.min(a.getBlockX(), b.getBlockX()),
                z0 = Math.min(a.getBlockZ(), b.getBlockZ());
        long width = Math.abs((long) a.getBlockX() - b.getBlockX()) + 1;
        long depth = Math.abs((long) a.getBlockZ() - b.getBlockZ()) + 1;
        if (width > 65536 || depth > 65536 || width * depth > 65536)
            throw new IllegalArgumentException("player-spawn-area-pos1/2 > 65536");
        List<Cell> cells = new ArrayList<>();
        Cell first = null;
        for (int dx = 0; dx < width; dx++)
            for (int dz = 0; dz < depth; dz++) {
                Cell cell = new Cell(x0 + dx, a.getBlockY(), z0 + dz);
                if (cell.valid(world)) cells.add(cell);
                else if (first == null) first = cell;
            }
        return new StartCells(List.copyOf(cells), (int) (width * depth), first);
    }

    public Map<UUID, Cell> assign(Collection<UUID> roster, Random random) {
        return assign(roster, random, false);
    }

    public Map<UUID, Cell> assign(Collection<UUID> roster, Random random, boolean override) {
        if (!override && !safe.isEmpty() && safe.size() < roster.size())
            throw new IllegalStateException(
                    "TGTTOS safe start capacity " + safe.size() + " below roster " + roster.size());
        if (safe.isEmpty()) throw new IllegalStateException("No safe TGTTOS start cells");
        var shuffled = new ArrayList<>(safe);
        Collections.shuffle(shuffled, random);
        Map<UUID, Cell> assigned = new HashMap<>();
        for (UUID id : roster)
            assigned.putIfAbsent(id, shuffled.get(assigned.size() % shuffled.size()));
        return assigned;
    }
}
