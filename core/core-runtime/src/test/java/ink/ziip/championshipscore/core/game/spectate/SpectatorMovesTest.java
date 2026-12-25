package ink.ziip.championshipscore.core.game.spectate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;

class SpectatorMovesTest {
    @Test
    void listenerCanSupersedeCancelledMoveWithoutLosingNewAdmission() {
        var moves = new SpectatorMoves();
        var plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
        when(plugin.isEnabled()).thenReturn(true);
        var tasks = new ArrayDeque<Runnable>();
        var scheduler = plugin.getServer().getScheduler();
        doAnswer(
                        call -> {
                            tasks.add(call.getArgument(1));
                            return null;
                        })
                .when(scheduler)
                .runTask(eq(plugin), any(Runnable.class));
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var world = mock(World.class);
        when(player.getWorld()).thenReturn(world);
        var chunk = mock(Chunk.class);
        when(world.getChunkAtAsync(any(Location.class)))
                .thenReturn(CompletableFuture.completedFuture(chunk));
        var first = new Location(world, 1, 0, 0);
        var next = new Location(world, 2, 0, 0);
        var results = new ArrayList<Boolean>();
        when(player.teleport(first))
                .thenAnswer(
                        ignored -> {
                            moves.start(
                                    plugin,
                                    player,
                                    next,
                                    () -> true,
                                    () -> true,
                                    () -> true,
                                    results::add);
                            return false;
                        });
        when(player.teleport(next)).thenReturn(true);
        moves.start(plugin, player, first, () -> true, () -> true, () -> true, results::add);
        tasks.remove().run();
        assertTrue(results.isEmpty());
        var retired = mock(Player.class);
        when(retired.getUniqueId()).thenReturn(id);
        assertTrue(moves.replaced(retired));
        assertFalse(moves.replaced(player));
        tasks.remove().run();
        assertEquals(List.of(true), results);
        assertFalse(moves.containsKey(id));
    }
}
