package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.*;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class RobotShortLaneTest {
    @Test
    void temporaryMinerReturnsToConsoleWhenMinerRejoins() {
        var reader = UUID.randomUUID();
        var miner = UUID.randomUUID();
        var roles = new WarehouseRoles();
        var slots = Map.of(reader, 0, miner, 1);
        assertTrue(roles.update(List.of(reader), slots::get));
        assertTrue(WarehouseRoom.miner(roles.slot(reader, 0)));
        assertFalse(roles.update(List.of(reader), slots::get));
        assertTrue(roles.update(List.of(reader, miner), slots::get));
        assertEquals(0, roles.slot(reader, 0));
        assertTrue(roles.update(List.of(miner), slots::get));
        assertEquals(1, roles.slot(miner, 1));
    }

    @Test
    void sharedCoordinatesSelectActorsWarehouseAndMissingReaderSendsClue() throws Exception {
        var area = mock(RobotSession.class, CALLS_REAL_METHODS);
        var miner = mock(Player.class);
        var id = UUID.randomUUID();
        when(miner.getUniqueId()).thenReturn(id);
        var inventory = mock(org.bukkit.inventory.Inventory.class);
        var lanes = new ArrayList<RobotSession.Lane>();
        var location = new org.bukkit.Location(null, 1, 1, 12);
        for (var owner : List.of(UUID.randomUUID(), id)) {
            var warehouse =
                    spy(new Warehouse(null, new Vector(), CourseFixture.course(), null, null));
            doReturn(location).when(warehouse).location(inventory);
            lanes.add(
                    new RobotSession.Lane(
                            null,
                            null,
                            List.of(UUID.randomUUID(), owner),
                            new int[] {0, 1},
                            null,
                            warehouse,
                            0,
                            null,
                            List.of(),
                            null,
                            null,
                            null,
                            null));
        }
        ink.ziip.championshipscore.support.TestObjects.set(area, "lanes", lanes);
        var own = lanes.getLast();
        assertSame(own, area.containerLane(miner, inventory));
        doReturn(true).when(area).admitted(miner);
        doReturn(false).when(area).activeInWorld(any());
        doReturn(Component.text("left")).when(own.warehouse()).consoleClue(0);
        doReturn(Component.text("right")).when(own.warehouse()).consoleClue(3);
        new RobotSampling(area).sendUnoccupiedConsoleClues(own, List.of(miner));
        verify(miner).sendMessage(Component.text("left"));
    }

    @Test
    void onlyAssignedTracksGateAllSixRoomsAndEveryMissingClueIsDelivered() {
        for (int size = 1; size <= 4; size++) {
            var slots = RobotSession.assignedSlots(size);
            assertTrue(Arrays.stream(slots).anyMatch(WarehouseRoom::miner));
            var members = java.util.stream.Stream.generate(UUID::randomUUID).limit(size).toList();
            var run = new VerificationRun(size);
            var assignment = new SliderAssignment();
            var warehouse =
                    spy(new Warehouse(null, new Vector(), CourseFixture.course(), null, null));
            var lane =
                    new RobotSession.Lane(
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
                            null,
                            null);
            for (var id : members) assertTrue(run.arrive(lane.slotOf(id), 20));
            assertTrue(run.begin());
            var area = mock(RobotSession.class);
            var miner = mock(Player.class);
            when(area.admitted(miner)).thenReturn(true);
            when(area.activeInWorld(any())).thenReturn(true);
            doReturn(Component.text("left")).when(warehouse).consoleClue(0);
            doReturn(Component.text("right")).when(warehouse).consoleClue(3);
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
                assertNull(assignment.owner(assignment.track(members.getLast()).partner()));
            assertTrue(run.completeSlider(60));
            assertTrue(run.begin());
            assertTrue(run.completeJoint(80));
            assertTrue(run.begin());
            assertTrue(run.completePark(90));
            assertTrue(run.begin());
            assertTrue(run.crossFinish(true, 100));
            assertTrue(run.finished());
            assertTrue(run.points(List.of(run)) > 0);
        }
    }
}
