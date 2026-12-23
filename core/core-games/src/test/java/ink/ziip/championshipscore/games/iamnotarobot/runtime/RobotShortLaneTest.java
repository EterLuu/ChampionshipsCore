package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.*;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class RobotShortLaneTest {
    @Test
    void onlyAssignedTracksGateAllFiveRoomsAndEveryMissingClueIsDelivered() {
        for (int size = 1; size <= 4; size++) {
            var slots = RobotSession.assignedSlots(size);
            assertTrue(Arrays.stream(slots).anyMatch(WarehouseRoom::miner));
            var members = java.util.stream.Stream.generate(UUID::randomUUID).limit(size).toList();
            var run = new VerificationRun(size);
            var assignment = new SliderAssignment();
            var warehouse = mock(Warehouse.class);
            var lane =
                    new RobotSession.Lane(
                            null,
                            null,
                            null,
                            members,
                            slots,
                            null,
                            warehouse,
                            0,
                            null,
                            List.of(),
                            assignment,
                            run,
                            null);
            for (var id : members) assertTrue(run.arrive(lane.slotOf(id), 20));
            assertTrue(run.begin());
            var area = mock(RobotSession.class);
            var miner = mock(Player.class);
            when(area.admitted(miner)).thenReturn(true);
            when(warehouse.consoleClue(0)).thenReturn(Component.text("left"));
            when(warehouse.consoleClue(3)).thenReturn(Component.text("right"));
            new RobotSampling(area).sendUnoccupiedConsoleClues(lane, List.of(miner));
            verify(miner, times(size == 1 ? 1 : 0)).sendMessage(Component.text("left"));
            verify(miner, times(size == 4 ? 0 : 1)).sendMessage(Component.text("right"));
            assertTrue(run.completeWarehouse(40));
            assertTrue(run.begin());
            for (var id : members) {
                assertNotNull(assignment.claim(id));
                for (int i = 0; i < 10 && !run.sliderDone(id); i++) run.passSlider(id);
                assertTrue(run.sliderDone(id));
            }
            if (size % 2 == 1)
                assertNull(
                        assignment.owner(
                                SliderAssignment.partner(assignment.track(members.getLast()))));
            assertTrue(run.completeSlider(60));
            assertTrue(run.begin());
            assertTrue(run.completeJoint(80));
            assertTrue(run.begin());
            assertTrue(run.crossFinish(true, 100));
            assertTrue(run.finished());
            assertTrue(run.points(List.of(run)) > 0);
        }
    }
}
