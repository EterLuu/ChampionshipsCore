package ink.ziip.championshipscore.core.command.map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MapPreparation;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class MapCommandTest {
    private final Player player = mock(Player.class);
    private final RuntimePlugin plugin = mock(RuntimePlugin.class);

    @SuppressWarnings("unchecked")
    private final MapPreparation<RuntimePlugin, SetupTarget> editor = mock(MapPreparation.class);

    private MapMainCommand command;

    @BeforeEach
    void setup() {
        when(plugin.getPrepareSessionManager()).thenReturn(editor);
        when(editor.supports(any())).thenReturn(true);
        when(player.hasPermission(BaseMainCommand.ADMIN_PERMISSION)).thenReturn(true);
        command = new MapMainCommand(plugin, new BaseMainCommand(plugin, "blueprint"));
    }

    private void run(String... args) {
        assertTrue(command.onCommand(player, null, "map", args));
    }

    private List<String> tab(String... args) {
        return command.onTabComplete(player, null, "map", args);
    }

    @Test
    void overviewAndDirectSelectionReachStudioIncludingDisabledGames() throws Exception {
        run();
        verify(editor).openStudio(player);
        assertEquals(21, tab("edit", "").size());
        assertEquals(21, tab("create", "").size());
        run("edit", "bingo");
        run("edit", "bingo", "demo");
        verify(editor).openAreaListGui(player, GameTypeEnum.Bingo);
        verify(editor).enterSession(player, GameTypeEnum.Bingo, "demo");
        assertTrue(
                tab("").containsAll(
                                List.of(
                                        "edit",
                                        "create",
                                        "draft",
                                        "save",
                                        "exit",
                                        "discard",
                                        "tool",
                                        "publish",
                                        "rollback",
                                        "import",
                                        "rename",
                                        "blueprint")));
    }

    @Test
    void creationAndPublishModesHaveUnambiguousArguments() {
        run("create", "riptide", "first");
        run("create", "riptide", "second", "--clone", "first");
        run("create", "riptide", "third", "--from-world", "offline");
        verify(editor).createMap(player, GameTypeEnum.RiptideRush, "first", null, null);
        verify(editor).createMap(player, GameTypeEnum.RiptideRush, "second", "first", null);
        verify(editor).createMap(player, GameTypeEnum.RiptideRush, "third", null, "offline");
        assertTrue(
                tab("create", "riptide", "demo", "--")
                        .containsAll(List.of("--clone", "--from-world")));
        assertTrue(tab("create", "bingo", "demo", "--").isEmpty());
        run("publish");
        run("publish", "--stay");
        verify(editor).saveEditor(player, true, false);
        verify(editor).saveEditor(player, true, true);
        assertEquals(List.of("--stay"), tab("publish", "--s"));
    }

    @Test
    void draftAliasesAndExistingManagementRoutes() {
        run("save");
        run("draft", "save");
        run("exit");
        run("tool");
        run("discard");
        verify(editor, times(2)).saveEditor(player, false);
        verify(editor).exitSession(player);
        verify(editor).giveTools(player);
        verify(editor).discardEditor(player);
        run("discard", "laserbox", "venue");
        run("draft", "discard", "laserbox", "venue");
        verify(editor, times(2)).discardDraft(player, GameTypeEnum.LaserBox, "venue");
        run("rollback", "laserbox", "venue");
        run("import", "laserbox", "venue", "offline");
        verify(editor).rollback(player, GameTypeEnum.LaserBox, "venue");
        verify(editor).importWorld(player, GameTypeEnum.LaserBox, "venue", "offline");
    }

    @Test
    void disabledBingoNamesComeFromAreaFilesWithoutLoadingTheManager(@TempDir Path root)
            throws Exception {
        var games = mock(GameManager.class);
        when(plugin.getGameManager()).thenReturn(games);
        when(plugin.paths()).thenReturn(new PluginPaths(root));
        Files.writeString(
                Files.createDirectories(plugin.paths().bingoAreasDir()).resolve("sample.yml"),
                "name: sample");
        assertEquals(List.of("sample"), tab("edit", "bingo", "sam"));
        verify(games, never()).loadGameForEditing(any());
    }
}
