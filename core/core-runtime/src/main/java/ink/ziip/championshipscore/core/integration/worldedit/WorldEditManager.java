package ink.ziip.championshipscore.core.integration.worldedit;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.bukkit.BukkitPlayer;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.BuiltInClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.regions.RegionSelector;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.SideEffectSet;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockTypes;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

public class WorldEditManager extends BaseManager {
    // One cache per plugin class loader so the public static rewrite API invalidates it too.
    private static final int MAX_SCHEMATICS = 48;
    private static final SideEffectSet FAST_EFFECTS =
            SideEffectSet.api()
                    .without(SideEffect.NEIGHBORS)
                    .without(SideEffect.UPDATE)
                    .without(SideEffect.VALIDATION)
                    .without(SideEffect.ENTITY_AI)
                    .without(SideEffect.EVENTS)
                    .without(SideEffect.POI_UPDATE)
                    .with(SideEffect.NETWORK)
                    .with(SideEffect.LIGHTING);
    private static final LinkedHashMap<Path, CachedSchematic> SCHEMATICS =
            new LinkedHashMap<>(MAX_SCHEMATICS, 0.75f, true);

    private record CachedSchematic(long modifiedMillis, long size, Clipboard clipboard) {}

    private final WorldEdit worldEdit;

    public WorldEditManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        worldEdit = WorldEdit.getInstance();
    }

    @Override
    public void load() {}

    @Override
    public void unload() {
        clearSchematicCache();
    }

    public static void clearSchematicCache() {
        synchronized (SCHEMATICS) {
            while (!SCHEMATICS.isEmpty())
                SCHEMATICS.pollFirstEntry().getValue().clipboard().close();
        }
    }

    public static void invalidateSchematicCache(File file) throws IOException {
        synchronized (SCHEMATICS) {
            var previous = SCHEMATICS.remove(file.getCanonicalFile().toPath());
            if (previous != null) previous.clipboard().close();
        }
    }

    /** Caller holds the cache lock through the last read, including completion of a paste. */
    private Clipboard cachedClipboard(File file) throws IOException {
        Path path = file.getCanonicalFile().toPath();
        if (!Files.isRegularFile(path)) {
            invalidateSchematicCache(file);
            throw new IOException("schematic not found: " + file.getName());
        }
        var attributes = Files.readAttributes(path, BasicFileAttributes.class);
        long modified = attributes.lastModifiedTime().toMillis();
        long size = attributes.size();
        var cached = SCHEMATICS.get(path);
        if (cached != null) {
            if (cached.modifiedMillis() == modified && cached.size() == size)
                return cached.clipboard();
            SCHEMATICS.remove(path);
            cached.clipboard().close();
        }
        Clipboard clipboard = readClipboard(path.toFile());
        SCHEMATICS.put(path, new CachedSchematic(modified, size, clipboard));
        if (SCHEMATICS.size() > MAX_SCHEMATICS)
            SCHEMATICS.pollFirstEntry().getValue().clipboard().close();
        return clipboard;
    }

    Clipboard readClipboard(File file) throws IOException {
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) throw new IOException("unknown schematic format: " + file.getName());
        try (var input = new FileInputStream(file);
                ClipboardReader reader = format.getReader(input)) {
            return reader.read();
        }
    }

    public void setPlayerSelection(Player player, Vector min, Vector max) {
        var actor = BukkitAdapter.adapt(player);
        var session = worldEdit.getSessionManager().get(actor);
        var world = actor.getWorld();
        session.setRegionSelector(
                world,
                new com.sk89q.worldedit.regions.selector.CuboidRegionSelector(
                        world,
                        BlockVector3.at(min.getBlockX(), min.getBlockY(), min.getBlockZ()),
                        BlockVector3.at(max.getBlockX(), max.getBlockY(), max.getBlockZ())));
        session.dispatchCUISelection(actor);
    }

    public Vector[] getPlayerSelection(@NotNull Player player, boolean blockVector) {
        Vector[] vectors = new Vector[2];
        BukkitPlayer bukkitPlayer = BukkitAdapter.adapt(player);
        RegionSelector selector =
                worldEdit
                        .getSessionManager()
                        .get(bukkitPlayer)
                        .getRegionSelector(bukkitPlayer.getWorld());
        BlockVector3 v1 = selector.getRegion().getMinimumPoint();
        BlockVector3 v2 = selector.getRegion().getMaximumPoint();
        if (blockVector) {
            vectors[0] = new Vector(v1.x(), v1.y(), v1.z());
            vectors[1] = new Vector(v2.x(), v2.y(), v2.z());
        } else {
            int x1 = Math.max(v1.x(), v2.x()) + 1;
            int x2 = Math.min(v1.x(), v2.x());
            int y1 = Math.max(v1.y(), v2.y()) + 1;
            int y2 = Math.min(v1.y(), v2.y());
            int z1 = Math.max(v1.z(), v2.z()) + 1;
            int z2 = Math.min(v1.z(), v2.z());
            vectors[0] = new Vector(x1, y1, z1);
            vectors[1] = new Vector(x2, y2, z2);
        }
        return vectors;
    }

    /**
     * Saves {@code player}'s current WorldEdit selection to {@code file} as a Sponge schematic,
     * capturing blocks and entities. The clipboard origin is set to the selection's minimum corner
     * so the schematic pastes back predictably via {@link #pasteSchematic}.
     *
     * @throws Exception if there is no selection or the write fails
     */
    public void saveSelectionAsSchematic(@NotNull Player player, @NotNull File file)
            throws Exception {
        saveSelectionAsSchematic(player, file, true);
    }

    /** Saves only the selected blocks and block-entity state, without copying living entities. */
    public void saveSelectionAsBlockSchematic(@NotNull Player player, @NotNull File file)
            throws Exception {
        saveSelectionAsSchematic(player, file, false);
    }

    private void saveSelectionAsSchematic(
            @NotNull Player player, @NotNull File file, boolean copyEntities) throws Exception {
        BukkitPlayer bukkitPlayer = BukkitAdapter.adapt(player);
        com.sk89q.worldedit.world.World weWorld = bukkitPlayer.getWorld();
        RegionSelector selector =
                worldEdit.getSessionManager().get(bukkitPlayer).getRegionSelector(weWorld);
        if (!selector.isDefined())
            throw new IllegalStateException(
                    MessageConfig.codeText("studio.world-edit.incomplete-selection"));
        Region region = selector.getRegion();

        try (BlockArrayClipboard clipboard = new BlockArrayClipboard(region)) {
            clipboard.setOrigin(region.getMinimumPoint());
            try (EditSession editSession = worldEdit.newEditSession(weWorld)) {
                ForwardExtentCopy copy =
                        new ForwardExtentCopy(
                                editSession, region, clipboard, region.getMinimumPoint());
                copy.setCopyingEntities(copyEntities);
                Operations.complete(copy);
            }

            writeSchematic(file, clipboard, BuiltInClipboardFormat.SPONGE_V3_SCHEMATIC);
        }
    }

    /**
     * Block dimensions {@code (width, height, length)} of the schematic in {@code file} — i.e. how
     * far it extends along +X/+Y/+Z from its minimum corner. Lets callers derive a copy's bounding
     * box from its paste origin without maintaining a separate region.
     *
     * @throws IOException if the file is missing/unreadable or the format cannot be detected
     */
    public Vector getSchematicDimensions(@NotNull File file) throws IOException {
        synchronized (SCHEMATICS) {
            BlockVector3 dimensions = cachedClipboard(file).getDimensions();
            return new Vector(dimensions.x(), dimensions.y(), dimensions.z());
        }
    }

    private static void writeSchematic(File file, Clipboard clipboard, ClipboardFormat format)
            throws IOException {
        Path parent = file.toPath().toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, file.getName() + ".", ".tmp");
        try {
            try (var output = new FileOutputStream(temporary.toFile());
                    ClipboardWriter writer = format.getWriter(output)) {
                writer.write(clipboard);
            }
            replaceSchematic(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void replaceSchematic(Path temporary, File file) throws IOException {
        synchronized (SCHEMATICS) {
            invalidateSchematicCache(file);
            try {
                Files.move(
                        temporary,
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /**
     * Reads the exact non-air block inventory stored in a schematic without pasting it into a
     * world. Material manifests use this so their contents always describe the refill source of
     * truth rather than whatever an administrator may currently be editing in the live map.
     */
    public @NotNull SchematicBlockInventory readSchematicBlockInventory(@NotNull File file)
            throws IOException {
        if (!file.isFile()) throw new IOException("schematic not found: " + file.getName());
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) throw new IOException("unknown schematic format: " + file.getName());

        try (ClipboardReader reader = format.getReader(new FileInputStream(file));
                Clipboard clipboard = reader.read()) {
            Map<String, Long> materials = new TreeMap<>();
            Map<String, Long> blockData = new TreeMap<>();
            long nonAirBlocks = 0L;
            for (BlockVector3 position : clipboard) {
                BlockState state = clipboard.getBlock(position);
                if (state.isAir()) continue;
                nonAirBlocks++;
                materials.merge(state.getBlockType().id(), 1L, Long::sum);
                blockData.merge(state.getAsString(), 1L, Long::sum);
            }
            return new SchematicBlockInventory(
                    clipboard.getVolume(),
                    nonAirBlocks,
                    Collections.unmodifiableMap(materials),
                    Collections.unmodifiableMap(blockData));
        }
    }

    public record SchematicBlockInventory(
            long volume,
            long nonAirBlocks,
            @NotNull Map<String, Long> materials,
            @NotNull Map<String, Long> blockData) {}

    /**
     * Atomically rewrites transformed block states in a schematic; unchanged files are not
     * rewritten.
     */
    public static int rewriteSchematicBlockStates(
            @NotNull File file, @NotNull UnaryOperator<String> transformer) throws IOException {
        if (!file.isFile()) throw new IOException("schematic not found: " + file.getName());
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) throw new IOException("unknown schematic format: " + file.getName());

        Clipboard clipboard;
        try (ClipboardReader reader = format.getReader(new FileInputStream(file))) {
            clipboard = reader.read();
        }
        int changed = 0;
        try {
            for (BlockVector3 position : clipboard) {
                BlockState current = clipboard.getBlock(position);
                String replacement = transformer.apply(current.getAsString());
                if (replacement.equals(current.getAsString())) continue;
                clipboard.setBlock(position, BlockState.get(replacement));
                changed++;
            }
            if (changed == 0) return 0;

            writeSchematic(file, clipboard, format);
            return changed;
        } catch (Exception exception) {
            throw exception instanceof IOException io
                    ? io
                    : new IOException("failed to rewrite schematic " + file.getName(), exception);
        } finally {
            clipboard.close();
        }
    }

    /**
     * Pastes the schematic in {@code file} into {@code world} so its minimum corner lands exactly
     * at {@code (x, y, z)} — independent of where the schematic was originally copied from. Air is
     * preserved (so the paste overwrites whatever was there). Must run on the main thread.
     *
     * @throws IOException if the file is missing/unreadable or the format cannot be detected
     */
    public void pasteSchematic(@NotNull World world, @NotNull File file, int x, int y, int z)
            throws IOException {
        pasteSchematicCopies(world, file, List.of(BlockVector3.at(x, y, z)));
    }

    public void pasteSchematicCopies(World world, File file, List<BlockVector3> targets)
            throws IOException {
        if (targets.isEmpty()) return;
        synchronized (SCHEMATICS) {
            Clipboard clipboard = cachedClipboard(file);
            BlockVector3 offset =
                    clipboard.getOrigin().subtract(clipboard.getRegion().getMinimumPoint());
            try (EditSession session = newFastEditSession(world)) {
                configureFastEditSession(session);
                for (BlockVector3 target : targets)
                    pasteClipboard(session, clipboard, target.add(offset));
            }
        }
    }

    EditSession newFastEditSession(World world) {
        // FAWE 2.16 installs queue processors at build time. Its session setter alone is a no-op.
        return worldEdit
                .newEditSessionBuilder()
                .world(BukkitAdapter.adapt(world))
                .fastMode(true)
                .setSideEffectSet(FAST_EFFECTS)
                .build();
    }

    private static void configureFastEditSession(EditSession session) {
        session.setFastMode(true);
        session.setSideEffectApplier(FAST_EFFECTS);
    }

    void pasteClipboard(EditSession session, Clipboard clipboard, BlockVector3 to) {
        // A holder owns its transform. Closing it would also close the shared clipboard.
        Operation operation =
                new ClipboardHolder(clipboard)
                        .createPaste(session)
                        .to(to)
                        .ignoreAirBlocks(false)
                        .build();
        Operations.complete(operation);
    }

    /**
     * Captures the cuboid {@code [min, min + dimensions - (1,1,1)]} in {@code world} as a Sponge v3
     * schematic whose origin is {@code min}, so pasting via {@link #pasteSchematic} reproduces the
     * source build at any target origin.
     */
    public void saveCuboidAsSchematic(
            @NotNull World world,
            @NotNull Vector min,
            @NotNull Vector dimensions,
            @NotNull File file)
            throws IOException {
        BlockVector3 lo = BlockVector3.at(min.getBlockX(), min.getBlockY(), min.getBlockZ());
        BlockVector3 hi =
                lo.add(
                        dimensions.getBlockX() - 1,
                        dimensions.getBlockY() - 1,
                        dimensions.getBlockZ() - 1);
        Region region = new CuboidRegion(lo, hi);
        try (BlockArrayClipboard clipboard = new BlockArrayClipboard(region)) {
            clipboard.setOrigin(lo);
            try (EditSession editSession = worldEdit.newEditSession(BukkitAdapter.adapt(world))) {
                ForwardExtentCopy copy = new ForwardExtentCopy(editSession, region, clipboard, lo);
                copy.setCopyingEntities(false);
                Operations.complete(copy);
            } catch (Exception exception) {
                throw new IOException("failed to capture cuboid into " + file.getName(), exception);
            }
            writeSchematic(file, clipboard, BuiltInClipboardFormat.SPONGE_V3_SCHEMATIC);
        }
    }

    /**
     * Clears an exact minimum-corner/dimensions cuboid before an adaptive layout is stamped again.
     */
    public void clearCuboid(
            @NotNull World world, @NotNull Vector origin, @NotNull Vector dimensions)
            throws Exception {
        clearCuboids(world, List.of(cuboid(origin, dimensions)));
    }

    public static CuboidRegion cuboid(Vector origin, Vector dimensions) {
        BlockVector3 min =
                BlockVector3.at(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ());
        return new CuboidRegion(
                min,
                min.add(
                        dimensions.getBlockX() - 1,
                        dimensions.getBlockY() - 1,
                        dimensions.getBlockZ() - 1));
    }

    public void clearCuboids(World world, List<CuboidRegion> regions) throws Exception {
        if (regions.isEmpty()) return;
        try (EditSession session = newFastEditSession(world)) {
            configureFastEditSession(session);
            for (var region : regions) clearRegion(session, region);
        }
    }

    void clearRegion(EditSession session, Region region) throws Exception {
        session.setBlocks(region, BlockTypes.AIR.getDefaultState());
    }
}
