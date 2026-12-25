package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.games.prepare.CapacityMap.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class CapacityMapTest {
    @Test
    void tiersAreDisjointAndMatchMeasuredCapacity() {
        assertEquals(List.of(MANOR), select("tier1"));
        assertEquals(List.of(COD, INDUSTRY, BADLANDS, CLIFF), select("tgttos-tier2a"));
        assertEquals(6, select("tier2").size());
        assertEquals(List.of(TSF1, SKYWARS_16), select("tier3"));
        assertEquals(9, select("all").size());
        assertFalse(SkyUpgrade.insideEdge(80, -33));
        assertTrue(SkyUpgrade.insideEdge(79, 33));
        assertEquals(List.of(), select("area1"));
        assertEquals(
                List.of(80, 66, 66, 66, 70, 64),
                List.of(COD, INDUSTRY, BADLANDS, CLIFF, BOAT, TSF1).stream()
                        .map(CapacityMap::cells)
                        .toList());
        assertEquals(5, MANOR.revision());
        assertEquals("area1", SKYWARS_16.source().map());
        assertEquals("area2_16teams", SKYWARS_16.id().map());
    }

    @Test
    void innerLootStaysPutAndAllResourceChestsTranslateTogether() {
        assertFalse(new SkyUpgrade.Point(41, 113, 37).resource());
        for (var chest :
                List.of(
                        new SkyUpgrade.Point(57, 116, 57),
                        new SkyUpgrade.Point(47, 118, 53),
                        new SkyUpgrade.Point(53, 118, 47),
                        new SkyUpgrade.Point(51, 125, 51))) {
            for (int i = 0; i < 4; i++, chest = chest.rotate()) {
                assertTrue(chest.resource());
                assertEquals(chest.rotate().inward(), chest.inward().rotate());
                assertEquals(chest.y() + 9, chest.inward().y());
            }
        }
        assertEquals(
                new SkyUpgrade.Point(-41, 134, 41), new SkyUpgrade.Point(-51, 125, 51).inward());
    }

    @Test
    void cagesHaveNineLandingCellsAndThreeHollowWallLayers() {
        var spawns = SkyUpgrade.spawns();
        assertEquals(16, new HashSet<>(spawns).size());
        int glass = 0;
        for (int x = -5; x <= 5; x++)
            for (int z = -5; z <= 5; z++)
                for (int y = -5; y <= 5; y++) if (SkyUpgrade.glass(x, y, z)) glass++;
        assertEquals(57, glass);
        for (var point : spawns) {
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) {
                    assertTrue(SkyUpgrade.glass(x, -1, z));
                    assertFalse(SkyUpgrade.glass(x, 0, z));
                }
            var angle = Math.toRadians(point.spawn().yaw());
            assertEquals(0, point.x() * Math.cos(angle) + point.z() * Math.sin(angle), .0001);
            for (var other : spawns)
                if (!other.equals(point))
                    assertTrue(Math.hypot(point.x() - other.x(), point.z() - other.z()) >= 29);
        }
    }
}
