package ink.ziip.championshipscore.worker.preparation;

import static org.mockito.Mockito.*;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.Set;

class WorkerRecipeBookTest {
    @Test
    void restoreOnlyTheDeltaOfTheRetiringConnection() {
        var book = new WorkerRecipeBook();
        var first = mock(Player.class);
        var second = mock(Player.class);
        var known = NamespacedKey.minecraft("stick");
        var loan = NamespacedKey.minecraft("torch");
        var keys = Set.of(known, loan);
        when(first.getDiscoveredRecipes()).thenReturn(Set.of(known));
        when(second.getDiscoveredRecipes()).thenReturn(Set.of());
        book.enter(first, keys);
        book.enter(first, keys);
        book.enter(second, keys);
        book.leave(first);
        book.leave(first);
        verify(first).discoverRecipes(Set.of(loan));
        verify(first).undiscoverRecipes(Set.of(loan));
        verify(second, never()).undiscoverRecipes(anyCollection());
        book.leave(second);
        verify(second).undiscoverRecipes(keys);
    }
}
