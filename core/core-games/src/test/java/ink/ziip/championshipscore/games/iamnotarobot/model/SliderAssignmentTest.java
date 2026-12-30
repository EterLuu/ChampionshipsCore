package ink.ziip.championshipscore.games.iamnotarobot.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

class SliderAssignmentTest {
    @Test
    void initialRosterAndLateArrivalsKeepTheirClaimsAcrossReconnects() {
        var assignment = new SliderAssignment();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var late = UUID.randomUUID();
        var last = UUID.randomUUID();
        assertEquals(
                List.of(SliderStationId.A, SliderStationId.C),
                List.of(first, second).stream().map(assignment::claim).toList());
        assertNull(assignment.owner(SliderStationId.B));
        assertNull(assignment.track(late));
        assertEquals(SliderStationId.B, assignment.claim(late));
        assertEquals(SliderStationId.A, assignment.claim(first));
        assertEquals(SliderStationId.D, assignment.claim(last));
        assertNull(assignment.claim(UUID.randomUUID()));
        for (var member : List.of(first, second, late, last))
            assertEquals(member, assignment.owner(assignment.track(member)));
    }

    @Test
    void partnersFaceEachOtherAcrossTheHall() {
        assertEquals(
                List.of(SliderStationId.C, SliderStationId.D, SliderStationId.A, SliderStationId.B),
                List.of(SliderStationId.values()).stream().map(SliderStationId::partner).toList());
    }
}
