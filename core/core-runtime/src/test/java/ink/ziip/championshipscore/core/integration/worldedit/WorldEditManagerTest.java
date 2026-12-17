package ink.ziip.championshipscore.core.integration.worldedit;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.SideEffectSet;

import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;

class WorldEditManagerTest {
    @TempDir Path directory;

    static class Edits extends WorldEditManager {
        int reads;
        int closes;
        Clipboard pasted;
        EditSession active;
        int sessions;
        List<BlockVector3> targets;
        List<Region> clears;

        Edits() {
            super(null);
        }

        @Override
        Clipboard readClipboard(File file) {
            int version = ++reads;
            return proxy(
                    Clipboard.class,
                    (p, method, args) ->
                            switch (method.getName()) {
                                case "getOrigin" -> BlockVector3.at(9, 8, 7);
                                case "getRegion" ->
                                        proxy(Region.class, (r, m, a) -> BlockVector3.at(4, 3, 2));
                                case "getDimensions" -> BlockVector3.at(version, 2, 3);
                                case "close" -> {
                                    closes++;
                                    yield null;
                                }
                                default -> throw new AssertionError(method);
                            });
        }

        @Override
        EditSession newFastEditSession(World world) {
            sessions++;
            return active = mock(EditSession.class);
        }

        @Override
        void pasteClipboard(EditSession session, Clipboard clipboard, BlockVector3 to) {
            assertSame(active, session);
            pasted = clipboard;
            if (targets == null) targets = new ArrayList<>();
            targets.add(to);
        }

        @Override
        void clearRegion(EditSession session, Region region) {
            assertSame(active, session);
            if (clears == null) clears = new ArrayList<>();
            clears.add(region);
        }
    }

    @Test
    void batchesUseOneFastSessionEachAndAdjustClipboardOrigin() throws Exception {
        var edits = allocate(Edits.class);
        var world = proxy(World.class, (p, m, a) -> null);
        File file = Files.createFile(directory.resolve("copies.schem")).toFile();
        var targets = List.of(BlockVector3.at(10, 0, -5), BlockVector3.at(30, 0, -5));
        edits.pasteSchematicCopies(world, file, targets);
        assertEquals(List.of(BlockVector3.at(15, 5, 0), BlockVector3.at(35, 5, 0)), edits.targets);
        assertEquals(1, edits.reads);
        assertEquals(1, edits.sessions);
        var paste = edits.active;
        verifyFast(paste);
        var size = new Vector(10, 10, 10);
        var regions =
                List.of(
                        WorldEditManager.cuboid(new Vector(10, 0, -5), size),
                        WorldEditManager.cuboid(new Vector(30, 0, -5), size));
        edits.clearCuboids(world, regions);
        assertEquals(2, edits.sessions);
        assertNotSame(paste, edits.active);
        assertEquals(regions, edits.clears);
        assertEquals(BlockVector3.at(39, 9, 4), regions.getLast().getMaximumPoint());
        verifyFast(edits.active);
    }

    private static void verifyFast(EditSession session) {
        verify(session).close();
        verify(session).setFastMode(true);
        var effects = ArgumentCaptor.forClass(SideEffectSet.class);
        verify(session).setSideEffectApplier(effects.capture());
        for (var effect :
                List.of(
                        SideEffect.NEIGHBORS,
                        SideEffect.UPDATE,
                        SideEffect.VALIDATION,
                        SideEffect.ENTITY_AI,
                        SideEffect.EVENTS,
                        SideEffect.POI_UPDATE)) assertFalse(effects.getValue().shouldApply(effect));
        assertTrue(effects.getValue().shouldApply(SideEffect.NETWORK));
        assertTrue(effects.getValue().shouldApply(SideEffect.LIGHTING));
    }

    @AfterEach
    void cleanup() {
        WorldEditManager.clearSchematicCache();
    }

    @Test
    void dimensionsAndPastesShareOneClipboardUntilFileChangesOrManagerUnloads() throws Exception {
        var edits = allocate(Edits.class);
        var file = Files.writeString(directory.resolve("map.schem"), "one");
        var alias = directory.resolve("./map.schem").toFile();
        assertEquals(new Vector(1, 2, 3), edits.getSchematicDimensions(file.toFile()));
        var world = proxy(World.class, (p, m, a) -> null);
        edits.pasteSchematic(world, alias, 0, 0, 0);
        var original = edits.pasted;
        assertNotNull(original);
        edits.pasteSchematic(world, file.toFile(), 50, 0, 0);
        assertSame(original, edits.pasted);
        assertEquals(1, edits.reads);
        assertEquals(0, edits.closes);

        var modified = FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + 2000);
        Files.setLastModifiedTime(file, modified);
        assertEquals(2, edits.getSchematicDimensions(alias).getBlockX());
        Files.writeString(file, "longer");
        Files.setLastModifiedTime(file, modified);
        assertEquals(3, edits.getSchematicDimensions(alias).getBlockX());
        var replacement = Files.writeString(directory.resolve("temp"), "edited");
        Files.setLastModifiedTime(replacement, modified);
        WorldEditManager.replaceSchematic(replacement, file.toFile());
        assertEquals(4, edits.getSchematicDimensions(alias).getBlockX());
        assertEquals(3, edits.closes);
        edits.unload();
        assertEquals(4, edits.closes);
        assertEquals(5, edits.getSchematicDimensions(alias).getBlockX());
    }

    @Test
    void leastRecentlyUsedClipboardIsClosedAndReparsed() throws Exception {
        var edits = allocate(Edits.class);
        var files = new ArrayList<File>();
        for (int i = 0; i < 49; i++)
            files.add(Files.createFile(directory.resolve(i + ".schem")).toFile());
        for (var file : files.subList(0, 48)) edits.getSchematicDimensions(file);
        edits.getSchematicDimensions(files.getFirst());
        edits.getSchematicDimensions(files.getLast());
        assertEquals(1, edits.closes);
        assertEquals(1, edits.getSchematicDimensions(files.getFirst()).getBlockX());
        assertEquals(50, edits.getSchematicDimensions(files.get(1)).getBlockX());
        assertEquals(2, edits.closes);
    }
}
