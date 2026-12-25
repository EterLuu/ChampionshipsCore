package ink.ziip.championshipscore.core.game.spatial;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.*;
import java.util.function.Predicate;

/** Reserves safe locations for the entire roster before any player moves. */
public final class SpawnScatterUtil {
    public enum Mode {
        COMPACT,
        DISTINCT_FLOOR
    }

    public static final double SPACING = .625;

    private record Floor(World world, int x, int y, int z) {}

    private SpawnScatterUtil() {}

    public static Map<UUID, Location> compact(
            Location anchor, Collection<UUID> roster, long seed, Predicate<Location> inside) {
        return allocate(List.of(anchor), roster, seed, Mode.COMPACT, inside);
    }

    public static Map<UUID, Location> allocate(
            List<Location> anchors,
            Collection<UUID> roster,
            long seed,
            Mode mode,
            Predicate<Location> inside) {
        var ids = new ArrayList<>(roster.stream().distinct().sorted().toList());
        Collections.shuffle(ids, new Random(seed));
        var result = new LinkedHashMap<UUID, Location>();
        if (ids.isEmpty()) return result;
        var reserved = new HashSet<Floor>();
        boolean distinct = mode == Mode.DISTINCT_FLOOR;
        int side = (int) Math.ceil(Math.sqrt(ids.size()));
        double shift = !distinct && side % 2 == 0 ? .5 : 0;
        // Interleave anchors at each radius so every configured start is used first.
        for (int radius = 0; radius <= (distinct ? 8 : 10); radius++) {
            int min = shift == 0 ? -radius : -radius - 1;
            for (int z = min; z <= radius; z++)
                for (int x = min; x <= radius; x++) {
                    if (x != min && x != radius && z != min && z != radius) continue;
                    for (Location anchor : anchors) {
                        Location candidate =
                                distinct
                                        ? TeleportPositions.centerOnBlock(anchor).add(x, 0, z)
                                        : anchor.clone()
                                                .add(
                                                        (x + shift) * SPACING,
                                                        0,
                                                        (z + shift) * SPACING);
                        var at = supported(candidate, inside);
                        if (at == null) continue;
                        if (distinct && Math.abs(at.getY() - anchor.getY()) >= 1) continue;
                        if (distinct
                                && !reserved.add(
                                        new Floor(
                                                at.getWorld(),
                                                at.getBlockX(),
                                                (int) Math.floor(at.getY() - 1e-6),
                                                at.getBlockZ()))) continue;
                        if (!distinct
                                && anchors.size() > 1
                                && result.values().stream().anyMatch(other -> overlaps(other, at)))
                            continue;
                        result.put(ids.get(result.size()), at);
                        if (result.size() == ids.size()) return result;
                    }
                }
        }
        throw new IllegalStateException(
                "Only "
                        + result.size()
                        + " safe "
                        + mode
                        + " positions for "
                        + ids.size()
                        + " players");
    }

    private static boolean overlaps(Location a, Location b) {
        return a.getWorld() == b.getWorld()
                && Math.abs(a.getX() - b.getX()) < .601
                && Math.abs(a.getZ() - b.getZ()) < .601
                && Math.abs(a.getY() - b.getY()) < 1.8;
    }

    /** Never search down through a hole into a lower layer. Check the whole player footprint. */
    public static Location supported(Location candidate, Predicate<Location> inside) {
        World world = candidate.getWorld();
        if (world == null) return null;
        int x = candidate.getBlockX(), z = candidate.getBlockZ();
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return null;
        for (int y = candidate.getBlockY(); y >= candidate.getBlockY() - 2; y--) {
            if (y < world.getMinHeight() || y + 2 >= world.getMaxHeight()) continue;
            Block floor = world.getBlockAt(x, y, z);
            if (!floor.isSolid() || unsafe(floor)) continue;
            var box = floor.getBoundingBox();
            double top = box.getMaxY();
            if (top <= y
                    || top > y + 1
                    || Math.abs(top - candidate.getY()) > 1.0
                    || candidate.getX() < box.getMinX()
                    || candidate.getX() > box.getMaxX()
                    || candidate.getZ() < box.getMinZ()
                    || candidate.getZ() > box.getMaxZ()) continue;
            var at = candidate.clone();
            at.setY(top);
            if (!inside.test(at)) continue;
            if (clear(at, y)) return at;
        }
        return null;
    }

    private static boolean clear(Location at, int floor) {
        World world = at.getWorld();
        for (int x = (int) Math.floor(at.getX() - .3); x <= Math.floor(at.getX() + .3); x++)
            for (int z = (int) Math.floor(at.getZ() - .3); z <= Math.floor(at.getZ() + .3); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
                var base = world.getBlockAt(x, floor, z);
                if (!base.isSolid() || unsafe(base)) return false;
                var box = base.getBoundingBox();
                if (box.getMaxY() != at.getY()
                        || box.getMinX() > Math.max(x, at.getX() - .3)
                        || box.getMaxX() < Math.min(x + 1, at.getX() + .3)
                        || box.getMinZ() > Math.max(z, at.getZ() - .3)
                        || box.getMaxZ() < Math.min(z + 1, at.getZ() + .3)) return false;
                for (int y = floor + 1; y <= floor + 2; y++) {
                    var block = world.getBlockAt(x, y, z);
                    if (!block.isPassable() || unsafe(block)) return false;
                }
            }
        return true;
    }

    public static boolean unsafe(Block b) {
        return b.isLiquid()
                || switch (b.getType()) {
                    case FIRE,
                            SOUL_FIRE,
                            CAMPFIRE,
                            SOUL_CAMPFIRE,
                            MAGMA_BLOCK,
                            CACTUS,
                            POWDER_SNOW,
                            SWEET_BERRY_BUSH,
                            WITHER_ROSE,
                            POINTED_DRIPSTONE,
                            NETHER_PORTAL,
                            END_PORTAL,
                            END_GATEWAY,
                            COBWEB ->
                            true;
                    default -> false;
                };
    }
}
