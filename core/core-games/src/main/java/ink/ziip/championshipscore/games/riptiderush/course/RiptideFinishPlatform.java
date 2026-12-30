package ink.ziip.championshipscore.games.riptiderush.course;

import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.BuiltInClipboardFormat;
import com.sk89q.worldedit.extent.transform.BlockTransformExtent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.game.config.MapSettings;

import org.bukkit.util.Vector;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;

/** Immutable map snapshots: a finish-relative building and the start-relative scenery it owns. */
public final class RiptideFinishPlatform {
    private final String building;
    private final String background;
    private final BlockBox buildingBounds;
    private final BlockBox backgroundBounds;

    private RiptideFinishPlatform(
            String building,
            String background,
            BlockBox buildingBounds,
            BlockBox backgroundBounds) {
        this.building = building;
        this.background = background;
        this.buildingBounds = buildingBounds;
        this.backgroundBounds = backgroundBounds;
    }

    public static RiptideFinishPlatform read(
            MapSettings settings, Integer minimum, Integer maximum, int halfRaftLength) {
        var key = "course.finish-platform";
        boolean movable = minimum != null && maximum != null && !minimum.equals(maximum);
        if (!movable && !settings.has(key)) return null;
        var section = settings.section(key);
        String building = section.has("building") ? section.text("building") : "";
        String background = section.has("background") ? section.text("background") : "";
        if (!movable && "".equals(building) && "".equals(background)) return null;
        var structure = section.read("building", raw -> snapshotBounds(building));
        var scenery = section.read("background", raw -> snapshotBounds(background));
        if (structure == null || scenery == null) return null;
        if (structure.min().getBlockZ() <= halfRaftLength || structure.max().getBlockZ() > 128)
            section.reject("building");
        if (minimum != null && maximum != null && !covers(scenery, structure, minimum, maximum))
            section.reject("background");
        return new RiptideFinishPlatform(building, background, structure, scenery);
    }

    private static BlockBox snapshotBounds(String encoded) {
        try (var clipboard = read(encoded)) {
            return bounds(clipboard);
        }
    }

    static boolean covers(BlockBox scenery, BlockBox structure, int minimum, int maximum) {
        return scenery.contains(structure.translated(new Vector(0, 0, minimum)))
                && scenery.contains(structure.translated(new Vector(0, 0, maximum)));
    }

    public BlockBox backgroundBounds(RiptideCourseGeometry geometry) {
        return geometry.worldBounds(backgroundBounds);
    }

    public Session open(RiptideCourseGeometry g) {
        return new Session(g);
    }

    /**
     * One cancellable generation owns these decoded snapshots; no previous-world state survives.
     */
    public final class Session implements AutoCloseable {
        private final RiptideCourseGeometry geometry;
        private final Clipboard scenery;
        private final Clipboard platform;
        private int forward = backgroundBounds.min().getBlockZ();
        private int buildingForward = buildingBounds.min().getBlockZ();

        private Session(RiptideCourseGeometry geometry) {
            this.geometry = geometry;
            scenery = read(background);
            try {
                platform = read(building);
            } catch (RuntimeException failure) {
                scenery.close();
                throw failure;
            }
        }

        public boolean restoring() {
            return forward <= backgroundBounds.max().getBlockZ();
        }

        /** Bounded slices also restore air, water and full block-entity data from the map. */
        public void restoreNext() {
            if (!restoring()) return;
            writeSlice(scenery, backgroundBounds, forward, 0);
            forward++;
        }

        public boolean placing() {
            return buildingForward <= buildingBounds.max().getBlockZ();
        }

        public void placeNext() {
            if (!placing()) return;
            writeSlice(platform, buildingBounds, buildingForward, geometry.totalSteps());
            buildingForward++;
        }

        public void place() {
            while (placing()) placeNext();
        }

        private void writeSlice(Clipboard source, BlockBox range, int z, int offset) {
            var transform =
                    new AffineTransform()
                            .rotateY(
                                    Math.toDegrees(Math.atan2(geometry.stepX(), geometry.stepZ())));
            var oriented = new BlockTransformExtent(source, transform);
            try (var edit =
                    WorldEdit.getInstance()
                            .newEditSession(BukkitAdapter.adapt(geometry.centerAt(0).getWorld()))) {
                var min = range.min();
                var max = range.max();
                for (int x = min.getBlockX(); x <= max.getBlockX(); x++)
                    for (int y = min.getBlockY(); y <= max.getBlockY(); y++)
                        edit.setBlock(
                                BlockVector3.at(
                                        geometry.blockX(z + offset, x),
                                        geometry.floorY() + y,
                                        geometry.blockZ(z + offset, x)),
                                oriented.getFullBlock(BlockVector3.at(x, y, z)));
            } catch (com.sk89q.worldedit.WorldEditException failure) {
                throw new IllegalStateException("Unable to place finish platform scenery", failure);
            }
        }

        @Override
        public void close() {
            platform.close();
            scenery.close();
        }
    }

    static BlockBox bounds(Clipboard clipboard) {
        if (!clipboard.getOrigin().equals(BlockVector3.ZERO))
            throw new IllegalArgumentException("Finish platform schematic origin must be zero");
        var min = clipboard.getMinimumPoint();
        var max = clipboard.getMaximumPoint();
        var box =
                new BlockBox(
                        new Vector(min.x(), min.y(), min.z()),
                        new Vector(max.x(), max.y(), max.z()));
        var size = box.size();
        if (min.x() < -64
                || max.x() > 64
                || min.y() < -32
                || max.y() > 64
                || min.z() < 0
                || max.z() > 4224
                || size.getX() * size.getY() * size.getZ() > 1_000_000)
            throw new IllegalArgumentException("Invalid finish platform bounds");
        return box;
    }

    private static Clipboard read(String encoded) {
        if (encoded == null || encoded.isBlank() || encoded.length() > 4_000_000)
            throw new IllegalArgumentException("Invalid finish platform schematic");
        try (var reader =
                BuiltInClipboardFormat.SPONGE_V3_SCHEMATIC.getReader(
                        new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            return reader.read();
        } catch (IOException failure) {
            throw new IllegalArgumentException("Unreadable finish platform schematic", failure);
        }
    }
}
