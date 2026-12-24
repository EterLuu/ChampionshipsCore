package ink.ziip.championshipscore.support;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/** Resident world with one full, horizontal support layer for gameplay spawn tests. */
public final class SpawnTestWorld {
    private SpawnTestWorld() {}

    public static World flat(String name, int floor) {
        return TestObjects.proxy(
                World.class,
                (world, m, a) ->
                        switch (m.getName()) {
                            case "getName", "toString" -> name;
                            case "getMinHeight" -> -64;
                            case "getMaxHeight" -> 320;
                            case "isChunkLoaded" -> true;
                            case "equals" -> world == a[0];
                            case "hashCode" -> System.identityHashCode(world);
                            case "getBlockAt" -> block((int) a[0], (int) a[1], (int) a[2], floor);
                            default -> throw new AssertionError(m);
                        });
    }

    private static Block block(int x, int y, int z, int floor) {
        return TestObjects.proxy(
                Block.class,
                (b, m, a) ->
                        switch (m.getName()) {
                            case "getType" -> y == floor ? Material.STONE : Material.AIR;
                            case "isSolid" -> y == floor;
                            case "isPassable" -> y != floor;
                            case "isLiquid" -> false;
                            case "getBoundingBox" -> new BoundingBox(x, y, z, x + 1, y + 1, z + 1);
                            default -> throw new AssertionError(m);
                        });
    }
}
