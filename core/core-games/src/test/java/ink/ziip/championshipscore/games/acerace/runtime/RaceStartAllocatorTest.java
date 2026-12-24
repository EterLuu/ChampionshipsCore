package ink.ziip.championshipscore.games.acerace.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.acerace.model.AceRaceLine;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class RaceStartAllocatorTest {
    @Test
    void sixtyFourStartTogetherInAllDirectionsEvenOnNarrowTracks() throws Exception {
        try (var f = new PartitionedGridFixture(16, "all")) {
            for (int yaw : List.of(0, 90, 180, 270))
                for (int width : List.of(5, 41)) {
                    boolean alongX = yaw % 180 == 0;
                    var line =
                            new AceRaceLine(
                                    new Vector(),
                                    new Vector(alongX ? width - 1 : 0, 69, alongX ? 0 : width - 1));
                    var start = new Location(f.world, 0, 70, 0, yaw, 0);
                    var seats = RaceStartAllocator.allocate(start, line, f.players, 4, p -> true);
                    assertEquals(
                            seats,
                            RaceStartAllocator.allocate(
                                    start, line, f.players.reversed(), 4, p -> true));
                    var staging = new HashSet<Location>();
                    var launch = new HashSet<Location>();
                    for (var seat : seats.values()) {
                        assertTrue(staging.add(seat.staging()));
                        launch.add(seat.launch());
                        assertNotSame(seat.staging(), seat.launch());
                        assertEquals(
                                -.31,
                                seat.launch()
                                        .toVector()
                                        .subtract(line.center())
                                        .dot(start.getDirection()),
                                1e-6);
                        assertTrue(
                                seat.staging()
                                                .toVector()
                                                .subtract(line.center())
                                                .dot(start.getDirection())
                                        < 0);
                    }
                    assertEquals(64, staging.size());
                    assertEquals(width == 5 ? 8 : 64, launch.size());
                    if (width == 5) {
                        assertEquals(8, staging.stream().map(Location::getX).distinct().count());
                        assertEquals(8, staging.stream().map(Location::getZ).distinct().count());
                    }
                }
        }
    }
}
