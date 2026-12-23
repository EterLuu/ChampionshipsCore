package ink.ziip.championshipscore.games.craftingfeast.geometry;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.List;

class FeastRoutesTest {
    @Test
    void approachIsTwoBlocksBehindTheChairInEveryDirectionWhenTheNearestIsBlocked() {
        // yaw -> expected direction behind the chair
        int[][] cases = {{90, 1, 0}, {-90, -1, 0}, {0, 0, -1}, {180, 0, 1}};
        var blocked = new FeastFloor(0, 0, 40, 40, (x, z) -> false, List.of());
        var open = new FeastFloor(0, 0, 40, 40, (x, z) -> true, List.of());
        for (int[] c : cases) {
            Location seat = new Location(null, 7.5, 64.5, 30.5, c[0], 0);
            Location original = seat.clone();
            assertBehind(FeastRoutes.approach(seat, 64), c, 2);
            assertBehind(FeastRoutes.approach(seat, 64, blocked), c, 2);
            assertBehind(FeastRoutes.approach(seat, 64, open), c, 1);
            assertEquals(original, seat, "Routes must not mutate configured seats");
        }
    }

    private static void assertBehind(Location approach, int[] c, int blocks) {
        assertEquals(7.5 + c[1] * blocks, approach.getX(), 1e-9, "yaw " + c[0]);
        assertEquals(30.5 + c[2] * blocks, approach.getZ(), 1e-9, "yaw " + c[0]);
        assertEquals(64, approach.getY());
    }

    @Test
    void approachTranslatesWithTheRestaurantCopy() {
        Location seat = new Location(null, 14.5, 64.5, 14.5, 90, 0);
        assertEquals(
                FeastRoutes.approach(seat, 64).add(448, 0, 0),
                FeastRoutes.approach(seat.clone().add(448, 0, 0), 64));
    }
}
