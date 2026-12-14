package ink.ziip.championshipscore.core.world.blueprint;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.blueprint.BinaryBlueprintCodec.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;

class BinaryBlueprintCodecTest {
    @Test
    void signedCoordinatesPaletteAndLargeYaml() throws IOException {
        var blocks = new ArrayList<Block>();
        var yaml = new StringBuilder("blocks:\n");
        for (int i = 0; i < 6500; i++) {
            String data =
                    i % 7 == 0
                            ? "minecraft:oak_stairs[facing=east,half=bottom]"
                            : "minecraft:polished_andesite";
            var block = new Block(i % 65 - 32, i / 65, -4, data);
            blocks.add(block);
            yaml.append("  - ")
                    .append(block.dx())
                    .append(",")
                    .append(block.dy())
                    .append(",-4=")
                    .append(data)
                    .append("\n");
        }
        blocks.add(new Block(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, "minecraft:stone"));
        var source = new Blueprint("Raft 🎯", 3, blocks);
        byte[] bytes = BinaryBlueprintCodec.encode(source);
        assertEquals(source, BinaryBlueprintCodec.decode(bytes));
        assertTrue(bytes.length * 10 < yaml.length(), bytes.length + " bytes");
        assertThrows(
                IOException.class,
                () -> BinaryBlueprintCodec.decode(Arrays.copyOf(bytes, bytes.length - 2)));
        bytes[0] = 0;
        assertThrows(IOException.class, () -> BinaryBlueprintCodec.decode(bytes));
    }

    @Test
    void publishCompleteBundleOrNothing(@TempDir Path root) throws IOException {
        var source = Files.createDirectory(root.resolve("source"));
        Files.writeString(source.resolve("level.dat"), "level");
        var target = root.resolve("release.ccmap");
        var payload = new Blueprint("deck", 2, List.of(new Block(0, 1, 0, "minecraft:oak_planks")));
        assertThrows(
                IOException.class,
                () ->
                        MapArtifactBundle.publish(
                                target,
                                source,
                                "game",
                                "map",
                                "arena",
                                "NORMAL",
                                Map.of("../unsafe", payload)));
        assertFalse(Files.exists(target));
        var bundle =
                MapArtifactBundle.publish(
                        target, source, "game", "map", "arena", "NORMAL", Map.of("deck", payload));
        assertEquals(bundle, MapArtifactBundle.open(target));
        assertEquals(payload, BinaryBlueprintCodec.read(target.resolve("deck.ccbp")));
        assertEquals("level", Files.readString(bundle.template().resolve("level.dat")));
        assertThrows(
                FileAlreadyExistsException.class,
                () ->
                        MapArtifactBundle.publish(
                                target, source, "game", "map", "arena", "NORMAL", Map.of()));
    }
}
