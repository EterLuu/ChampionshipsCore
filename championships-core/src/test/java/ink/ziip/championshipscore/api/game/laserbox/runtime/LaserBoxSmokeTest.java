package ink.ziip.championshipscore.api.game.laserbox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class LaserBoxSmokeTest {
    private final LaserBoxSmoke smoke = new LaserBoxSmoke();
    private Material material = Material.AIR;
    private int restores;
    private final BlockData original = proxy(BlockData.class, (p, m, a) -> p);
    private final Block cell =
            proxy(
                    Block.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "hashCode" -> 1;
                                case "getBlockData" -> original;
                                case "getType" -> material;
                                case "setType" -> {
                                    material = (Material) a[0];
                                    yield null;
                                }
                                case "setBlockData" -> {
                                    assertSame(original, a[0]);
                                    restores++;
                                    material = Material.AIR;
                                    yield null;
                                }
                                default -> throw new AssertionError(m.getName());
                            });

    @Test
    void overlappingCloudsRestoreExactlyOnce() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        smoke.occupy(cell, first);
        smoke.occupy(cell, second);
        smoke.release(cell, first);
        assertEquals(Material.POWDER_SNOW, material);
        smoke.release(cell, second);
        smoke.release(cell, second);
        assertEquals(Material.AIR, material);
        assertEquals(1, restores);
    }

    @Test
    void externalEditsArePreserved() {
        var key = UUID.randomUUID();
        smoke.occupy(cell, key);
        material = Material.STONE;
        smoke.release(cell, key);
        assertEquals(Material.STONE, material);
        assertEquals(0, restores);
    }
}
