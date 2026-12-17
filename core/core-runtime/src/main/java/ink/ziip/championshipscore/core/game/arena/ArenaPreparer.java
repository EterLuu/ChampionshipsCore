package ink.ziip.championshipscore.core.game.arena;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared "stamp out N copies" step behind the per-game {@code prepare} flow. Pastes a single arena
 * schematic at every {@link ArenaGrid#origin(int)} for copies {@code 0..count-1}. Pairs with the
 * editable world. The final publish action persists template-backed maps once after validation.
 */
public final class ArenaPreparer {
    private ArenaPreparer() {}

    /**
     * Pastes {@code count} copies of {@code schematic} into {@code world} along {@code grid}. Main
     * thread.
     */
    public static void stampCopies(
            RuntimePlugin plugin, World world, File schematic, ArenaGrid grid, int count)
            throws IOException {
        stampCopies(plugin, world, schematic, grid, count, 0);
    }

    /** Keeps copy 0 as the hand-built source and pastes only copies {@code 1..count-1}. */
    public static void stampAdditionalCopies(
            RuntimePlugin plugin, World world, File schematic, ArenaGrid grid, int count)
            throws IOException {
        stampCopies(plugin, world, schematic, grid, count, 1);
    }

    /**
     * Restores one map's stamped copies without unloading its physical world. This is the runtime
     * reset path for shared-world maps: entities inside the map copies are removed first, then the
     * authoritative schematic (including air and captured decorative entities) is pasted back into
     * every copy.
     */
    public static void restoreCopies(
            RuntimePlugin plugin, World world, File schematic, ArenaGrid grid, int count)
            throws IOException {
        Vector size = plugin.getWorldEditManager().getSchematicDimensions(schematic);
        validateNonOverlappingCopies(grid, count, size);
        for (BoundingBox box : copyBoxes(grid, count, size)) {
            world.getNearbyEntities(box, entity -> !(entity instanceof Player))
                    .forEach(entity -> entity.remove());
        }
        pasteCopies(plugin, world, schematic, grid, count, 0);
    }

    private static void stampCopies(
            RuntimePlugin plugin,
            World world,
            File schematic,
            ArenaGrid grid,
            int count,
            int firstCopy)
            throws IOException {
        Vector size = plugin.getWorldEditManager().getSchematicDimensions(schematic);
        validateNonOverlappingCopies(grid, count, size);
        pasteCopies(plugin, world, schematic, grid, count, firstCopy);
    }

    private static void pasteCopies(
            RuntimePlugin plugin,
            World world,
            File schematic,
            ArenaGrid grid,
            int count,
            int firstCopy)
            throws IOException {
        var edits = plugin.getWorldEditManager();
        // Preserve per-copy hooks in custom managers.
        var targets = new ArrayList<BlockVector3>();
        for (int i = firstCopy; i < count; i++) {
            Vector origin = grid.origin(i);
            if (edits.getClass() == WorldEditManager.class)
                targets.add(
                        BlockVector3.at(
                                origin.getBlockX(), origin.getBlockY(), origin.getBlockZ()));
            else
                edits.pasteSchematic(
                        world,
                        schematic,
                        origin.getBlockX(),
                        origin.getBlockY(),
                        origin.getBlockZ());
        }
        if (!targets.isEmpty()) edits.pasteSchematicCopies(world, schematic, targets);
    }

    /** Refuses an invalid grid before the first block is changed. */
    public static void validateNonOverlappingCopies(ArenaGrid grid, int count, Vector size) {
        List<BoundingBox> boxes = copyBoxes(grid, count, size);
        for (int left = 0; left < boxes.size(); left++) {
            for (int right = left + 1; right < boxes.size(); right++) {
                if (boxes.get(left).overlaps(boxes.get(right))) {
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "studio.layout.overlapping-copies", left, right));
                }
            }
        }
    }

    /** Removes copies from a previously persisted layout before a changed layout is stamped. */
    public static void clearCopies(
            RuntimePlugin plugin, World world, ArenaGrid grid, int count, Vector size) {
        clearCopies(plugin, world, grid, count, size, 0);
    }

    /** Removes only generated copies, preserving copy 0 as the hand-built source. */
    public static void clearAdditionalCopies(
            RuntimePlugin plugin, World world, ArenaGrid grid, int count, Vector size) {
        clearCopies(plugin, world, grid, count, size, 1);
    }

    private static void clearCopies(
            RuntimePlugin plugin,
            World world,
            ArenaGrid grid,
            int count,
            Vector size,
            int firstCopy) {
        if (count <= firstCopy || size == null) return;
        try {
            var edits = plugin.getWorldEditManager();
            boolean batch = edits.getClass() == WorldEditManager.class;
            if (batch) {
                var regions = new ArrayList<CuboidRegion>();
                for (int i = firstCopy; i < count; i++)
                    regions.add(WorldEditManager.cuboid(grid.origin(i), size));
                edits.clearCuboids(world, regions);
            }
            for (int i = firstCopy; i < count; i++) {
                Vector origin = grid.origin(i);
                if (!batch) edits.clearCuboid(world, origin, size);
                BoundingBox box = BoundingBox.of(origin, origin.clone().add(size));
                world.getNearbyEntities(box, entity -> !(entity instanceof Player))
                        .forEach(entity -> entity.remove());
            }
        } catch (Exception exception) {
            throw new IllegalStateException("could not clear previous arena copies", exception);
        }
    }

    /**
     * One tight bounding box per copy: copy {@code i} spans {@code [origin(i), origin(i)+size]},
     * where {@code size} is the schematic's block dimensions ({@code
     * WorldEditManager#getSchematicDimensions}). Unlike a single enclosing box this excludes the
     * empty gaps between copies, so each sub-arena gets its own boundary (a player is in-bounds
     * only inside some copy); boundary checks use these boxes rather than the configured {@code
     * area-pos}. Empty for {@code count < 1}.
     */
    public static List<BoundingBox> copyBoxes(ArenaGrid grid, int count, Vector size) {
        List<BoundingBox> boxes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Vector min = grid.origin(i);
            boxes.add(BoundingBox.of(min, min.clone().add(size)));
        }
        return boxes;
    }
}
