package ink.ziip.championshipscore.worker.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

class WorkerPlayCommandTest {
    private final WorkerMatchRegistry registry = mock(WorkerMatchRegistry.class);
    private final WorkerPlayCommand controls = new WorkerPlayCommand(registry);
    private final Command cc = mock(Command.class);
    private final Player player = mock(Player.class);

    private List<String> suggest(CommandSender sender, String... args) {
        return controls.onTabComplete(sender, cc, "cc", args);
    }

    @Test
    void playerSuggestionsMatchPrefixesAndNeverFallBackToNames() {
        assertEquals(List.of("play", "spectate"), suggest(player, ""));
        assertEquals(List.of("spectate"), suggest(player, "Sp"));
        assertEquals(List.of("leave"), suggest(player, "SPECTATE", "Le"));
        assertEquals(List.of("leave"), suggest(player, "play", ""));
        assertTrue(suggest(player, "play", "x").isEmpty());
        assertTrue(suggest(player, "play", "leave", "").isEmpty());
        assertTrue(suggest(player, "unknown", "").isEmpty());
        assertTrue(suggest(player, "game", "stop", "").isEmpty());
        assertTrue(suggest(player, "world", "").isEmpty());
        verifyNoInteractions(registry);
    }

    @Test
    void adminsCanCompleteEitherStopFormAndWorldReload() {
        when(player.hasPermission("cc.admin")).thenReturn(true);
        assertEquals(List.of("play", "spectate", "game", "world"), suggest(player, ""));
        var console = mock(CommandSender.class);
        when(console.hasPermission("cc.admin")).thenReturn(true);
        assertEquals(List.of("game", "world"), suggest(console, ""));
        assertTrue(suggest(console, "spectate", "").isEmpty());
        assertEquals(List.of("reload"), suggest(console, "world", "r"));
        assertEquals(List.of("stop"), suggest(console, "game", "s"));
        assertEquals(
                List.of("bingo", "minehunt", "--confirm"), suggest(console, "game", "stop", ""));
        assertEquals(List.of("minehunt"), suggest(console, "game", "stop", "M"));
        assertEquals(List.of("--confirm"), suggest(console, "game", "stop", "bingo", "--c"));
        assertTrue(suggest(console, "game", "stop", "other", "").isEmpty());
        assertTrue(suggest(console, "game", "stop", "--confirm", "").isEmpty());
        verifyNoInteractions(registry);
    }
}
