package ink.ziip.championshipscore.games.prepare;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class FrostHunterPrepareFlowTest {
    @Test
    void bothGateListsAreOptionalAndIndependentlyEditableWithWorldEdit() throws Exception {
        MessageConfigurations.defaults();
        var session = mock(PrepareSession.class, RETURNS_DEEP_STUBS);
        var target = mock(SetupTarget.class);
        var player = mock(Player.class);
        when(session.getTarget()).thenReturn(target);
        var map = new FrostHunterConfig(session.getPlugin(), "arena");
        when(target.config()).thenReturn(map);
        var steps = new FrostHunterPrepareFlow().buildSteps(target);
        assertEquals(
                List.of(
                        "area_pos",
                        "boundary_center",
                        "spectator_spawn",
                        "team_spawn_points",
                        "outer_gates",
                        "inner_gates"),
                steps.stream().map(PrepareStep::key).toList());
        var outer = steps.get(4);
        var center = steps.get(5);
        assertTrue(outer.requiresWorldEdit());
        assertTrue(center.requiresWorldEdit());
        assertTrue(outer.isSet(session));
        assertTrue(center.isSet(session));
        var first = new Vector[] {new Vector(1, 64, 2), new Vector(3, 66, 4)};
        var second = new Vector[] {new Vector(8, 67, 9), new Vector(10, 69, 10)};
        when(session.getPlugin().getWorldEditManager().getPlayerSelection(player, true))
                .thenThrow(new IllegalStateException())
                .thenReturn(first)
                .thenReturn(second);
        outer.listAdd(session, player);
        assertEquals(0, outer.listCount(session));
        verify(session, never()).markDirty();
        outer.listAdd(session, player);
        outer.listAdd(session, player);
        center.listAdd(session, player);
        assertEquals(2, outer.listEntries(session).size());
        assertEquals(1, center.listCount(session));
        outer.listSetOrder(session, player, 1, 1);
        assertEquals(
                new BlockBox(first[0], first[1]),
                map.templateGates(FrostHunterConfig.GateList.OUTER).getLast());
        outer.listEdit(session, player, 1);
        outer.listRemove(session, player, 0);
        assertEquals(
                List.of(new BlockBox(second[0], second[1])),
                map.templateGates(FrostHunterConfig.GateList.OUTER));
        center.listClear(session, player);
        assertEquals(0, center.listCount(session));
        assertTrue(center.isSet(session));
        assertEquals(1, outer.listCount(session));
        verify(session, times(7)).markDirty();
    }
}
