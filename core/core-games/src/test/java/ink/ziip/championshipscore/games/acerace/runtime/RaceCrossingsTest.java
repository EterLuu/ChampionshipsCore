package ink.ziip.championshipscore.games.acerace.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.games.acerace.model.*;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class RaceCrossingsTest {
    private AceRaceProgressPoint gate(int z) {
        return new AceRaceProgressPoint(
                z, new Vector(-10, 0, z), new Vector(10, 0, z), 0, AceRaceEquipment.NONE);
    }

    private Location at(int z) {
        return new Location(null, 0, 1, z);
    }

    @Test
    void reverseStepCannotTakeSecondGateOrEarlierFinish() {
        var course = new AceRaceCourse(List.of(gate(4), gate(6)), List.of());
        var gates = new ArrayList<Integer>();
        assertFalse(
                RaceCrossings.consume(
                        course, at(10), at(0), 0, .8, 0, new HashSet<>(), gates::add, i -> fail()));
        assertEquals(List.of(0), gates);
        gates.clear();
        assertFalse(
                RaceCrossings.consume(
                        course, at(0), at(10), 0, .5, 0, new HashSet<>(), gates::add, i -> fail()));
        assertEquals(List.of(0, 1), gates);
    }

    @Test
    void onlyPostStartMarkersCanRepairGates() {
        var course =
                new AceRaceCourse(
                        List.of(gate(2), gate(8)),
                        List.of(
                                new AceRaceCourse.RespawnMarker(
                                        new AceRaceRespawnPoint(at(3)), 0, 0),
                                new AceRaceCourse.RespawnMarker(
                                        new AceRaceRespawnPoint(at(7)), 1, 0)));
        var gates = new ArrayList<Integer>();
        var captured = new HashSet<Integer>();
        assertFalse(
                RaceCrossings.consume(
                        course, at(0), at(10), -1, .9, 0, captured, i -> fail(), i -> fail()));
        assertTrue(
                RaceCrossings.consume(
                        course, at(0), at(10), .5, .9, 0, captured, gates::add, i -> {}));
        assertEquals(Set.of(1), captured);
        assertEquals(List.of(0, 1), gates);
    }
}
