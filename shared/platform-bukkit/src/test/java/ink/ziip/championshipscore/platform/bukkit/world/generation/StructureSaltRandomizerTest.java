package ink.ziip.championshipscore.platform.bukkit.world.generation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class StructureSaltRandomizerTest {
    @Test
    void saltsAreStableAcrossMountsAndScopedToEachDimension(@TempDir Path root) throws IOException {
        var defaults = Map.of("structure:one", 10);
        var sequence = new AtomicInteger(10);
        var first =
                StructureSaltRandomizer.salts(
                        root.resolve("g1"), defaults, sequence::getAndIncrement);
        assertEquals(Map.of("structure:one", 11), first);
        var second =
                StructureSaltRandomizer.salts(
                        root.resolve("g1_nether"), defaults, sequence::getAndIncrement);
        assertNotEquals(first, second);
        assertEquals(
                first,
                StructureSaltRandomizer.salts(
                        root.resolve("g1"), defaults, () -> fail("Unexpected reroll")));
        assertThrows(
                IOException.class,
                () ->
                        StructureSaltRandomizer.salts(
                                root.resolve("g1"), Map.of("new", 10), sequence::getAndIncrement));
    }

    @Test
    void invalidSaltCannotSilentlyChangeThePlacement(@TempDir Path root) throws IOException {
        var saved = root.resolve(".cc-structure-salt");
        for (String bad : new String[] {"-1", "garbage", "9"}) {
            Files.writeString(saved, "structure=" + bad);
            assertThrows(
                    IOException.class,
                    () -> StructureSaltRandomizer.salts(root, Map.of("structure", 9), () -> 10));
        }
    }

    @Test
    void missingWorldInitIsNeverTreatedAsProtected() {
        var randomizer = new StructureSaltRandomizer(mock(Plugin.class));
        randomizer.arm("g1");
        assertThrows(IllegalStateException.class, () -> randomizer.arm("g1"));
        assertThrows(IllegalStateException.class, () -> randomizer.verify("g1"));
        randomizer.disarm("g1");
        randomizer.arm("g1");
    }
}
