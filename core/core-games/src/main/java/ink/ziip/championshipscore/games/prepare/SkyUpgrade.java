package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.games.prepare.CapacityMap.require;

import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockTypes;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.*;

/** Measured area1/rev_1 geometry. No rectangular cut may include the two-chest inner islands. */
final class SkyUpgrade {
    private SkyUpgrade() {}

    record Point(int x, int y, int z) {
        Block block(World world) {
            return world.getBlockAt(x, y, z);
        }

        BlockVector3 vector() {
            return BlockVector3.at(x, y, z);
        }

        Point plus(int dx, int dy, int dz) {
            return new Point(x + dx, y + dy, z + dz);
        }

        Point rotate() {
            return new Point(-z, y, x);
        }

        boolean resource() {
            return y >= 98
                    && y <= 130
                    && Math.abs(x) >= 37
                    && Math.abs(x) <= 59
                    && Math.abs(z) >= 37
                    && Math.abs(z) <= 59
                    && Math.abs(x) + Math.abs(z) >= 89;
        }

        Point inward() {
            return plus(-Integer.signum(x) * 10, 9, -Integer.signum(z) * 10);
        }

        ConfiguredLocation spawn() {
            return new ConfiguredLocation(
                    null, x + .5, y, z + .5, (float) Math.toDegrees(Math.atan2(x, -z)), 0);
        }
    }

    private static final Point MASTER = new Point(75, 121, 29);
    private static final Point FIRST = new Point(57, 121, 57);
    private static final List<Point> EXISTING =
            List.of(
                    new Point(82, 124, 0),
                    MASTER,
                    new Point(29, 121, 75),
                    new Point(0, 124, 81),
                    new Point(-29, 121, 76),
                    new Point(-75, 121, 29),
                    new Point(-82, 124, 0),
                    new Point(-75, 121, -29),
                    new Point(-29, 121, -75),
                    new Point(0, 124, -82),
                    new Point(29, 121, -75),
                    new Point(75, 121, -29));

    static List<Point> spawns() {
        var points = new ArrayList<>(EXISTING);
        Point p = FIRST;
        for (int i = 0; i < 4; i++, p = p.rotate()) points.add(p);
        points.sort(Comparator.comparingDouble(a -> Math.atan2(a.z, a.x)));
        return points;
    }

    static void build(World world, SkyIslandConfig config) throws IOException {
        require(
                config.templateTeamSpawnPoints().size() == 12 && config.getBoundaryRadius() == 90,
                "Wrong SkyWars source");
        var expected = loot(world);
        require(expected.size() == 144, "Expected 144 original chests");
        var before = new HashMap<>(expected);
        var moved = new HashMap<Point, BaseBlock>();
        var placed = new HashMap<Point, Material>();
        var region = new CuboidRegion(BlockVector3.at(72, 103, 25), BlockVector3.at(80, 123, 35));
        try (var clipboard = new BlockArrayClipboard(region);
                var edit = WorldEdit.getInstance().newEditSession(BukkitAdapter.adapt(world))) {
            clipboard.setOrigin(MASTER.vector());
            for (int x = -59; x <= 59; x++)
                for (int z = -59; z <= 59; z++) {
                    if (!new Point(x, 98, z).resource()) continue;
                    for (int y = 98; y <= 130; y++) {
                        var p = new Point(x, y, z);
                        var block = p.block(world);
                        if (block.isEmpty()) continue;
                        moved.put(p, edit.getFullBlock(p.vector()));
                        require(
                                placed.put(p.inward(), block.getType()) == null,
                                "Resource overlap");
                    }
                }
            require(
                    moved.size() == 8952
                            && moved.keySet().stream().filter(before::containsKey).count() == 16,
                    "Unexpected resource footprint");
            for (Point p : moved.keySet()) expected.remove(p);
            for (Point p : moved.keySet())
                if (before.containsKey(p)) expected.put(p.inward(), before.get(p));

            for (var v : region) {
                var p = new Point(v.x(), v.y(), v.z());
                var block = p.block(world);
                if (block.isEmpty()) continue;
                clipboard.setBlock(v, edit.getFullBlock(v));
                var dest = FIRST.plus(29 - p.z, p.y - 121, p.x - 75);
                for (int i = 0; i < 4; i++, dest = dest.rotate()) {
                    require(
                            insideEdge(dest.x, dest.z) && placed.put(dest, block.getType()) == null,
                            "Spawn island overlap or boundary");
                    if (before.containsKey(p)) expected.put(dest, before.get(p));
                }
            }
            require(
                    placed.size() == 8952 + 422 * 4 && expected.size() == 160,
                    "Wrong island master");
            for (var p : placed.keySet())
                if (!moved.containsKey(p) && !p.block(world).isEmpty())
                    throw new IOException("Occupied destination " + p);

            for (var p : moved.keySet())
                edit.setBlock(p.vector(), BlockTypes.AIR.getDefaultState());
            for (var entry : moved.entrySet())
                edit.setBlock(entry.getKey().inward().vector(), entry.getValue());
            var anchor = FIRST;
            for (int i = 0; i < 4; i++, anchor = anchor.rotate()) {
                var holder = new ClipboardHolder(clipboard);
                holder.setTransform(
                        new AffineTransform().rotateY(Math.floorMod(-90 * (i + 1), 360)));
                Operations.complete(
                        holder.createPaste(edit)
                                .to(anchor.vector())
                                .ignoreAirBlocks(true)
                                .copyEntities(false)
                                .build());
            }
        } catch (WorldEditException failure) {
            throw new IOException("SkyWars paste failed", failure);
        }
        for (var p : moved.keySet())
            if (!placed.containsKey(p) && !p.block(world).isEmpty())
                throw new IOException("Uncleared resource " + p);
        for (var e : placed.entrySet())
            if (e.getKey().block(world).getType() != e.getValue())
                throw new IOException("Incorrect paste " + e.getKey());
        roundOuterCorners(world);
        for (Point center : spawns()) cage(world, center, true);
        require(expected.equals(loot(world)), "Chest contents or coordinates changed");
        config.setGlassCage(true);
        config.setTeamSpawnPoints(spawns().stream().map(Point::spawn).toList());
        require(config.markPrepareWorldBuilt(), "Cannot save SkyWars configuration");
    }

    static boolean insideEdge(int x, int z) {
        return Math.hypot(Math.abs(x) + .5, Math.abs(z) + .5) <= 87;
    }

    // At each off-axis island the outer corners of two bare turf columns exceed R=87.
    // Remove whole columns down to air after capturing the original island master.
    private static void roundOuterCorners(World world) {
        for (int sx : List.of(-1, 1))
            for (int sz : List.of(-1, 1)) {
                for (Point base :
                        List.of(
                                new Point(80, 117, 33),
                                new Point(79, 116, 35),
                                new Point(33, 117, 80),
                                new Point(35, 116, 79))) {
                    var p = new Point(base.x * sx, base.y, base.z * sz);
                    require(
                            !insideEdge(p.x, p.z)
                                    && p.plus(0, -1, 0).block(world).isEmpty()
                                    && new Point(p.x, 119, p.z).block(world).isEmpty(),
                            "Unexpected turf at " + p);
                    for (int y = p.y; y <= 118; y++) {
                        var block = world.getBlockAt(p.x, y, p.z);
                        require(
                                block.getType()
                                        == (y == 118 ? Material.GRASS_BLOCK : Material.DIRT),
                                "Changed turf at " + p);
                        block.setType(Material.AIR, false);
                    }
                }
            }
    }

    private static Map<Point, List<ItemStack>> loot(World world) {
        Map<Point, List<ItemStack>> result = new HashMap<>();
        for (int cx = -8; cx <= 7; cx++)
            for (int cz = -7; cz <= 6; cz++) {
                for (var tile : world.getChunkAt(cx, cz).getTileEntities()) {
                    if (!(tile instanceof Chest chest)) continue;
                    var p = new Point(chest.getX(), chest.getY(), chest.getZ());
                    require(
                            chest.getType() == Material.CHEST
                                    && ((org.bukkit.block.data.type.Chest) chest.getBlockData())
                                                    .getType()
                                            == org.bukkit.block.data.type.Chest.Type.SINGLE
                                    && p.plus(0, 1, 0).block(world).isEmpty(),
                            "Obstructed or merged chest " + p);
                    var items =
                            Arrays.stream(chest.getSnapshotInventory().getContents())
                                    .map(item -> item == null ? null : item.clone())
                                    .toList();
                    require(items.stream().anyMatch(Objects::nonNull), "Empty chest " + p);
                    result.put(p, items);
                }
            }
        return result;
    }

    static boolean glass(int dx, int dy, int dz) {
        int radius = Math.max(Math.abs(dx), Math.abs(dz));
        return dy == -1 && radius <= 1 || dy >= 0 && dy <= 2 && radius == 2;
    }

    private static void cage(World world, Point center, boolean build) {
        int count = 0;
        for (int dx = -5; dx <= 5; dx++)
            for (int dz = -5; dz <= 5; dz++)
                for (int dy = -5; dy <= 5; dy++) {
                    var p = center.plus(dx, dy, dz);
                    var block = p.block(world);
                    boolean desired = glass(dx, dy, dz);
                    if (block.getType() == Material.GLASS) {
                        count++;
                        if (build && !desired) block.setType(Material.AIR, false);
                    }
                    if (build && desired) {
                        // Three canopy leaves at the south-west cage's outside corner.
                        if (!block.isEmpty()
                                && block.getType() != Material.GLASS
                                && !(p.x == -27
                                        && p.z == 78
                                        && (block.getType() == Material.AZALEA_LEAVES
                                                || block.getType()
                                                        == Material.FLOWERING_AZALEA_LEAVES)))
                            throw new IllegalStateException("Occupied glass cage " + p);
                        block.setType(Material.GLASS, false);
                    }
                    if ((block.getType() == Material.GLASS) != desired)
                        throw new IllegalStateException("Cage mismatch " + p);
                    if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                        if (dy == -4 && !block.isSolid())
                            throw new IllegalStateException("Missing landing " + p);
                        if (dy >= -3 && dy <= 2 && dy != -1 && !block.isEmpty())
                            throw new IllegalStateException("Unsafe drop " + p);
                    }
                }
        require(count == (build ? 13 : 57), "Unexpected glass at " + center);
    }

    static String verify(World world, SkyIslandConfig config) {
        var chests = loot(world);
        require(
                config.isGlassCage()
                        && config.formalCapacity(16).maxTeams() == 16
                        && chests.size() == 160,
                "SkyWars capacity or loot");
        for (Point center : spawns()) {
            cage(world, center, false);
            require(
                    config.templateTeamSpawnPoints().stream()
                            .anyMatch(p -> p.toVector().equals(center.spawn().toVector())),
                    "Missing spawn " + center);
            var island =
                    chests.entrySet().stream()
                            .filter(
                                    e ->
                                            Math.abs(e.getKey().x - center.x) <= 4
                                                    && Math.abs(e.getKey().z - center.z) <= 4)
                            .toList();
            require(
                    island.size() == 4
                            && island.stream()
                                    .allMatch(
                                            e ->
                                                    e.getValue().stream()
                                                                    .filter(Objects::nonNull)
                                                                    .count()
                                                            == 3),
                    "Invalid island loot " + center);
        }
        return "islands=16 glass=912 chests=64+96";
    }
}
