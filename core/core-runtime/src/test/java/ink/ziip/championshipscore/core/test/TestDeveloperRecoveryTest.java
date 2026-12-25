package ink.ziip.championshipscore.core.test;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.UUID;

class TestDeveloperRecoveryTest {
    @Test
    void restoreConsumesSnapshotAndCannotOverwriteAnotherOwner() throws Exception {
        for (String owner : java.util.List.of("idle", "game", "editor")) {
            var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
            var manager = allocate(TestSessionManager.class);
            var states = mock(TestDeveloperStateStore.class);
            set(manager, "plugin", plugin);
            set(manager, "developerStates", states);
            var player = mock(Player.class);
            var id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(states.contains(id)).thenReturn(true, false);
            when(plugin.getGameManager().presence().isOccupied(id))
                    .thenReturn(owner.equals("game"));
            when(plugin.getPrepareSessionManager().isEditing(id))
                    .thenReturn(owner.equals("editor"));
            var scheduler = plugin.getServer().getScheduler();
            var tasks = new ArrayDeque<Runnable>();
            doAnswer(
                            call -> {
                                tasks.add(call.getArgument(1));
                                return null;
                            })
                    .when(scheduler)
                    .runTaskLater(eq(plugin), any(Runnable.class), anyLong());
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
                manager.recoverDeveloperStateOnJoin(player);
                tasks.remove().run();
                assertTrue(tasks.isEmpty());
                verify(states, times(owner.equals("idle") ? 1 : 0)).restoreIfOnline(id);
            }
        }
    }
}
