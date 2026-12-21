package ink.ziip.championshipscore.games.frostbiteconquest.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestWorks;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

class PolarbreakerHarborTest {
    private static final int X_OFFSET = -PolarbreakerHarbor.SCENIC_MIN_X;
    private static final int Z_OFFSET = -PolarbreakerHarbor.SCENIC_MIN_Z;
    private static final int WIDTH =
            PolarbreakerHarbor.SCENIC_MAX_X - PolarbreakerHarbor.SCENIC_MIN_X + 1;
    private static final int DEPTH =
            PolarbreakerHarbor.SCENIC_MAX_Z - PolarbreakerHarbor.SCENIC_MIN_Z + 1;
    private static final int MIN_Y = PolarbreakerHarbor.BASE_Y;
    private static final int MAX_Y = 132;
    private static final int HEIGHT = MAX_Y - MIN_Y + 1;

    @Test
    void enforcesSingleLayerWalkabilityRichPaletteSymmetryAndEquidistantRollouts() {
        short[] grid = new short[WIDTH * DEPTH * HEIGHT];
        Set<Material> palette = EnumSet.noneOf(Material.class);

        PolarbreakerHarbor.generate(
                (x, y, z, mat) -> {
                    if (x < PolarbreakerHarbor.SCENIC_MIN_X
                            || x > PolarbreakerHarbor.SCENIC_MAX_X
                            || z < PolarbreakerHarbor.SCENIC_MIN_Z
                            || z > PolarbreakerHarbor.SCENIC_MAX_Z
                            || y < MIN_Y
                            || y > MAX_Y) {
                        return;
                    }
                    palette.add(mat);
                    int idx = ((x + X_OFFSET) * DEPTH + (z + Z_OFFSET)) * HEIGHT + (y - MIN_Y);
                    grid[idx] = (short) (mat.ordinal() + 1);
                });

        assertEquals(ConquestConfig.SPAWN_COUNT, PolarbreakerHarbor.SPAWNS.size());
        assertEquals(ConquestConfig.OBJECTIVE_COUNT, PolarbreakerHarbor.OBJECTIVES.size());
        assertEquals(32, PolarbreakerHarbor.REGULAR_SUPPLIES.size());
        assertEquals(8, PolarbreakerHarbor.TACTICAL_SUPPLIES.size());
        assertTrue(
                palette.size() >= 85,
                "Expected rich multi-district palette (>=85 materials), got " + palette.size());

        // 1. Audit EVERY playable (X, Z) column: ZERO Y-axis walkable layer stacking!
        int walkableColumns = 0;
        for (int x = PolarbreakerHarbor.MIN_X; x <= PolarbreakerHarbor.MAX_X; x++) {
            for (int z = PolarbreakerHarbor.MIN_Z; z <= PolarbreakerHarbor.MAX_Z; z++) {
                int layersInColumn = 0;
                int firstY = -1;
                int secondY = -1;
                for (int y = MIN_Y + 1; y <= MAX_Y - 1; y++) {
                    Material below = blockAt(grid, x, y - 1, z);
                    Material feet = blockAt(grid, x, y, z);
                    Material head = blockAt(grid, x, y + 1, z);
                    if (isWalkableFloor(below)
                            && isPassableHeadroom(feet)
                            && isPassableHeadroom(head)) {
                        layersInColumn++;
                        if (firstY < 0) firstY = y;
                        else secondY = y;
                    }
                }
                assertTrue(
                        layersInColumn <= 1,
                        "Y-axis walkable layer stacking detected at ("
                                + x
                                + ", "
                                + z
                                + "): y1="
                                + firstY
                                + ", y2="
                                + secondY);
                if (layersInColumn == 1) walkableColumns++;
            }
        }
        assertTrue(
                walkableColumns >= 80_000,
                "Expected >= 80,000 single-layer walkable columns, got " + walkableColumns);

        // 2. Verify West <-> East Half-Harbor walkable height symmetry across X = 0.
        for (int x = 4; x <= PolarbreakerHarbor.MAX_X - 4; x++) {
            for (int z = PolarbreakerHarbor.MIN_Z + 4; z <= PolarbreakerHarbor.MAX_Z - 4; z++) {
                assertEquals(
                        walkableHeight(grid, -x, z),
                        walkableHeight(grid, x, z),
                        "Asymmetric walkability between (-"
                                + x
                                + ","
                                + z
                                + ") and ("
                                + x
                                + ","
                                + z
                                + ")");
            }
        }

        // 3. Verify rollout fairness: all 4 spawns in each sector are within <= 8m delta of the P1a
        // target!
        for (int sector = 0; sector < 4; sector++) {
            var p1Target = PolarbreakerHarbor.OBJECTIVES.get(sector * 3 + 2);
            double minDist = Double.POSITIVE_INFINITY;
            double maxDist = 0.0;
            for (int slot = 0; slot < 4; slot++) {
                var sp = PolarbreakerHarbor.SPAWNS.get(sector * 4 + slot);
                double d = Math.hypot(sp.x() - p1Target.x(), sp.z() - p1Target.z());
                minDist = Math.min(minDist, d);
                maxDist = Math.max(maxDist, d);
            }
            assertTrue(
                    maxDist - minDist <= 8.0,
                    "Unequal rollout distance in sector "
                            + sector
                            + ": "
                            + minDist
                            + " vs "
                            + maxDist);
        }

        // 4. Verify all 16 spawns, 14 objectives (plus clear beacon sky!), 32 regular pads, 8
        // tactical pads.
        for (var sp : PolarbreakerHarbor.SPAWNS) {
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    assertEquals(
                            PolarbreakerHarbor.SPAWN_TERRACE_Y + 1,
                            walkableHeight(grid, sp.x() + dx, sp.z() + dz),
                            "Blocked spawn pad near " + sp);
                }
            }
        }

        for (var obj : PolarbreakerHarbor.OBJECTIVES) {
            assertEquals(
                    PolarbreakerHarbor.HARBOR_FLOOR_Y + 1,
                    walkableHeight(grid, obj.x(), obj.z()),
                    "Blocked objective center " + obj);
            for (int y = PolarbreakerHarbor.HARBOR_FLOOR_Y + 1; y <= MAX_Y; y++) {
                assertEquals(
                        Material.AIR,
                        blockAt(grid, obj.x(), y, obj.z()),
                        "Beacon sky obstructed above objective " + obj + " at y=" + y);
            }
        }

        for (var pad : PolarbreakerHarbor.REGULAR_SUPPLIES) {
            int expectedFeet = PolarbreakerHarbor.surfaceHeightAt(pad.x(), pad.z()) + 1;
            assertEquals(
                    expectedFeet,
                    walkableHeight(grid, pad.x(), pad.z()),
                    "Blocked regular supply pad " + pad);
        }

        for (var pad : PolarbreakerHarbor.TACTICAL_SUPPLIES) {
            int expectedFeet = PolarbreakerHarbor.surfaceHeightAt(pad.x(), pad.z()) + 1;
            assertEquals(
                    expectedFeet,
                    walkableHeight(grid, pad.x(), pad.z()),
                    "Blocked tactical supply pad " + pad);
        }

        // 5. Verify all 4 Canal Drawbridges and 8 Boarding Gangways have open planar centers at
        // Y=69.
        for (var bridge : ConquestWorks.HARBOR_CANAL_BRIDGES) {
            int midX = (bridge.minX() + bridge.maxX()) / 2;
            for (int z = bridge.minZ(); z <= bridge.maxZ(); z++) {
                assertEquals(
                        PolarbreakerHarbor.HARBOR_FLOOR_Y + 1,
                        walkableHeight(grid, midX, z),
                        "Canal drawbridge blocked at (" + midX + "," + z + ")");
            }
        }
        for (var gangway : ConquestWorks.HARBOR_DECK_GANGWAYS) {
            int midX = (gangway.minX() + gangway.maxX()) / 2;
            for (int z = gangway.minZ(); z <= gangway.maxZ(); z++) {
                assertEquals(
                        PolarbreakerHarbor.HARBOR_FLOOR_Y + 1,
                        walkableHeight(grid, midX, z),
                        "Boarding gangway blocked at (" + midX + "," + z + ")");
            }
        }
    }

    private static Material blockAt(short[] grid, int x, int y, int z) {
        int idx = ((x + X_OFFSET) * DEPTH + (z + Z_OFFSET)) * HEIGHT + (y - MIN_Y);
        short v = grid[idx];
        return v == 0 ? Material.AIR : Material.values()[v - 1];
    }

    private static int walkableHeight(short[] grid, int x, int z) {
        for (int y = MIN_Y + 1; y <= MAX_Y - 1; y++) {
            if (isWalkableFloor(blockAt(grid, x, y - 1, z))
                    && isPassableHeadroom(blockAt(grid, x, y, z))
                    && isPassableHeadroom(blockAt(grid, x, y + 1, z))) {
                return y;
            }
        }
        return -1;
    }

    private static boolean isWalkableFloor(Material mat) {
        return mat != Material.AIR && mat != Material.WATER && mat != Material.BARRIER;
    }

    private static boolean isPassableHeadroom(Material mat) {
        return mat == Material.AIR;
    }
}
