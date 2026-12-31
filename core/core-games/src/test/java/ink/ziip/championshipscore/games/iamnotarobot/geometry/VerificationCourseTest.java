package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.Map;

class VerificationCourseTest {
    private final VerificationCourse course = CourseFixture.course();

    @Test
    void entryRequiresBothTheRoomFootprintAndTheEntireBoxBeyondTheGate() {
        for (var entry :
                Map.of(
                                Room.WAREHOUSE,
                                -4,
                                Room.SLIDER,
                                20,
                                Room.JOINT,
                                39,
                                Room.PARK,
                                83,
                                Room.SPRINT,
                                142)
                        .entrySet()) {
            Room room = entry.getKey();
            int z = entry.getValue();
            for (int slot = 0; slot < EntryTrack.COUNT; slot++) {
                double x =
                        room == Room.WAREHOUSE ? course.tracks().get(slot).finishSpawn().x() : 9.5;
                Vector feet = new Vector(x, 1, z + .3);
                assertFalse(course.entered(room, slot, feet, z - .001));
                assertTrue(course.entered(room, slot, feet, z));
                assertFalse(course.entered(room, slot, new Vector(x + 100, 1, z + .3), z));
                Vector restore = course.restoreSpawn(room, slot).toVector();
                assertTrue(course.entered(room, slot, restore, restore.getZ() - .3));
                assertTrue(course.allows(room, slot, restore, true));
            }
        }
    }

    @Test
    void onlyTheCurrentRoomAndItsOpenApproachAreAccessible() {
        var route =
                java.util.List.of(
                        course.tracks().get(1).finishSpawn().toVector(),
                        course.restoreSpawn(Room.WAREHOUSE, 1).toVector(),
                        course.restoreSpawn(Room.SLIDER, 1).toVector(),
                        course.restoreSpawn(Room.JOINT, 1).toVector(),
                        course.restoreSpawn(Room.PARK, 1).toVector(),
                        course.restoreSpawn(Room.SPRINT, 1).toVector());
        for (Room room : Room.values()) {
            for (int i = 0; i < route.size(); i++) {
                var position = route.get(i);
                assertEquals(i == room.ordinal(), course.allows(room, 1, position, true));
                assertEquals(
                        i == room.ordinal() || i == room.ordinal() - 1,
                        course.allows(room, 1, position, false));
            }
        }
        var corridor = new Vector(9.5, 1, 16.5);
        assertTrue(course.allows(Room.SLIDER, 1, corridor, false));
        assertFalse(course.allows(Room.SLIDER, 1, corridor, true));
        assertFalse(course.allows(Room.JOINT, 1, corridor, false));
    }

    @Test
    void collisionChecksCoverEveryClosingDoorAndAllowTouchingOutsideFaces() {
        for (int x : new int[] {-6, 4, 14, 24}) {
            assertTrue(course.gateOccupied(Room.ENTRY, new BoundingBox(x, 3, -6, x + 1, 4, -5)));
            assertTrue(course.gateOccupied(Room.ENTRY, new BoundingBox(x, 1, -4.01, x + 1, 2, -3)));
            assertFalse(course.gateOccupied(Room.ENTRY, new BoundingBox(x, 1, -4, x + 1, 2, -3)));
        }
        for (int x : new int[] {-7, 7, 11, 25})
            assertTrue(
                    course.gateOccupied(Room.WAREHOUSE, new BoundingBox(x, 1, 14, x + 1, 2, 15)));
        for (var entry :
                Map.of(Room.WAREHOUSE, 19, Room.SLIDER, 38, Room.JOINT, 82, Room.PARK, 141)
                        .entrySet()) {
            int z = entry.getValue();
            for (int x = 7; x <= 11; x++)
                for (int y = 1; y <= 4; y++)
                    assertTrue(
                            course.gateOccupied(
                                    entry.getKey(), new BoundingBox(x, y, z, x + 1, y + 1, z + 1)));
            assertFalse(
                    course.gateOccupied(entry.getKey(), new BoundingBox(12, 1, z, 13, 2, z + 1)));
            assertFalse(course.gateOccupied(entry.getKey(), new BoundingBox(8, 5, z, 9, 6, z + 1)));
            assertFalse(
                    course.gateOccupied(entry.getKey(), new BoundingBox(8, 1, z + 1, 9, 2, z + 2)));
        }
    }
}
