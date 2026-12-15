package ink.ziip.championshipscore.core.game.manager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;

import org.junit.jupiter.api.Test;

import java.util.*;

class WorldRefreshTest {
    @Test
    void mountRefreshesAllCopiesWithoutReadingConfiguration() throws Exception {
        var games = TestObjects.allocate(GameManager.class);
        var manager = mock(ArenaSlotManager.class);
        var first = mock(ArenaSlot.class);
        var second = mock(ArenaSlot.class);
        when(first.getWorldName()).thenReturn("acerace");
        when(second.getWorldName()).thenReturn("acerace");
        doReturn(List.of(first, second)).when(manager).getRuntimeInstances();
        TestObjects.set(games, "areaManagers", Map.of(GameTypeEnum.AceRace, manager));
        assertTrue(games.refreshWorld("acerace"));
        for (var area : List.of(first, second)) {
            verify(area).onWorldMounted();
            verify(area, never()).getGameConfig();
        }
    }
}
