package ink.ziip.championshipscore.games.bingo.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.bingo.gui.BingoCardMapRenderer;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class BingoCardViewsTest {
    @Test
    void separateProjectionsForgetAndReleaseTogether() {
        var ids = new ArrayList<Integer>();
        var views =
                new BingoCardViews(
                        (viewer, id, scale, icons, patch) -> {
                            assertEquals(16384, patch.pixels().length);
                            ids.add(id);
                        });
        var viewer = mock(Player.class);
        var uuid = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(uuid);
        var a = views.allocate(mock(BingoCardMapRenderer.class));
        var b = views.allocate(mock(BingoCardMapRenderer.class));
        assertNotEquals(a.id(), b.id());
        a.push(viewer);
        b.push(viewer);
        a.push(viewer);
        views.forget(uuid);
        a.push(viewer);
        views.release();
        views.release();
        b.push(viewer);
        assertEquals(List.of(a.id(), b.id(), a.id()), ids);
    }
}
