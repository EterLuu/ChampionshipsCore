package ink.ziip.championshipscore.core.integration.worldedit;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.math.BlockVector3;

import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;

class WorldEditManagerTest {
    @TempDir Path directory;

    static class Edits extends WorldEditManager {
        int reads;
        int closes;
        Clipboard pasted;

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
                                case "getDimensions" -> BlockVector3.at(version, 2, 3);
                                case "close" -> {
                                    closes++;
                                    yield null;
                                }
                                default -> throw new AssertionError(method);
                            });
        }

        @Override
        void pasteClipboard(World world, Clipboard clipboard, int x, int y, int z) {
            pasted = clipboard;
        }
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
        for (int i = 0; i < 9; i++)
            files.add(Files.createFile(directory.resolve(i + ".schem")).toFile());
        for (var file : files.subList(0, 8)) edits.getSchematicDimensions(file);
        edits.getSchematicDimensions(files.getFirst());
        edits.getSchematicDimensions(files.getLast());
        assertEquals(1, edits.closes);
        assertEquals(1, edits.getSchematicDimensions(files.getFirst()).getBlockX());
        assertEquals(10, edits.getSchematicDimensions(files.get(1)).getBlockX());
        assertEquals(2, edits.closes);
    }
}
