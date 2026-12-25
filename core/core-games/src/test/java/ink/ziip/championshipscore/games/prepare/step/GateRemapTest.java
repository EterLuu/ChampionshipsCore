package ink.ziip.championshipscore.games.prepare.step;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class GateRemapTest {
    @Test
    void explicitBindingsFollowGateIdentityThroughMoveRemoveAndClear() {
        var config = mock(AceRaceConfig.class);
        var bindings = new ArrayList<>(List.of(-2, -1, 0, 1, 2));
        when(config.ensureRespawnProgressPoints()).thenReturn(bindings);
        var start = List.of("a", "b", "c");
        var moved = List.of("c", "a", "b");
        var remaining = List.of("c", "b");
        AceRaceProgressPointListStep.remap(config, start, moved);
        assertEquals(List.of(-2, -1, 1, 2, 0), bindings);
        AceRaceProgressPointListStep.remap(config, moved, remaining);
        assertEquals(List.of(-2, -1, -2, 1, 0), bindings);
        AceRaceProgressPointListStep.remap(config, remaining, List.of());
        assertEquals(List.of(-2, -1, -2, -2, -2), bindings);
    }
}
