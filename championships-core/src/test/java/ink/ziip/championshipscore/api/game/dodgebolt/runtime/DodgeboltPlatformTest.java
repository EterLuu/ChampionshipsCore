package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.dodgebolt.runtime.DodgeboltPlatform.Column;

import org.junit.jupiter.api.Test;

import java.util.*;

class DodgeboltPlatformTest {
    @Test
    void successiveLayersAreComputedFromRemainingColumns() {
        var columns = new HashSet<Column>();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) columns.add(new Column(x, z));
        var outer = DodgeboltPlatform.findBoundary(columns);
        assertEquals(16, outer.size());
        columns.removeAll(outer);
        columns.removeAll(DodgeboltPlatform.findBoundary(columns));
        assertEquals(Set.of(new Column(0, 0)), columns);
    }
}
