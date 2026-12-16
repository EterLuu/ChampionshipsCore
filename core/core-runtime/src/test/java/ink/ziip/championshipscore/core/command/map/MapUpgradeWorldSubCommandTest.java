package ink.ziip.championshipscore.core.command.map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

class MapUpgradeWorldSubCommandTest {
    @Test
    void consolePlayerAndCompletion() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var id = new MapTemplateId(GameTypeEnum.SkyWars, "island");
        var store = plugin.getWorldManager().templates();
        when(store.listTemplates(id.game())).thenReturn(List.of(id));
        when(store.hasPublishedRevision(id)).thenReturn(true);
        var command = new MapUpgradeWorldSubCommand(plugin);
        var player = mock(Player.class);
        var console = mock(ConsoleCommandSender.class);
        var game = id.game().commandName();
        var editor = plugin.getPrepareSessionManager();
        command.onCommand(console, null, "", new String[] {"--all", "--dry-run"});
        verify(editor).upgradeWorlds(console, List.of(id), true);
        command.onCommand(player, null, "", new String[] {game, id.map()});
        verify(editor).upgradeWorlds(player, List.of(id), false);
        command.onCommand(console, null, "", new String[] {game, id.map(), "--dry-run"});
        verify(editor, times(2)).upgradeWorlds(console, List.of(id), true);
        assertEquals(
                List.of("--all"), command.onTabComplete(console, null, "", new String[] {"--"}));
        assertEquals(
                List.of("island"),
                command.onTabComplete(player, null, "", new String[] {game, "is"}));
        assertEquals(
                List.of("--dry-run"),
                command.onTabComplete(console, null, "", new String[] {"--all", ""}));
        assertEquals(
                List.of("--dry-run"),
                command.onTabComplete(player, null, "", new String[] {game, "island", "--d"}));
    }
}
