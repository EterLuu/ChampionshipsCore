package ink.ziip.championshipscore.core.command.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class AdminMapInstallSubCommandTest {
    @Test
    void parsesOnlyTemplateMapsAndDistinctFlags() {
        var id = new MapTemplateId(GameTypeEnum.IAmNotARobot, "Arena");
        assertEquals(
                new MapInstallRequest(id, "build_2-a", false, false),
                AdminMapInstallSubCommand.parse(
                        new String[] {"iamnotarobot", "Arena", "build_2-a"}));
        assertEquals(
                new MapInstallRequest(id, "build", true, true),
                AdminMapInstallSubCommand.parse(
                        new String[] {
                            "IAmNotARobot", "Arena", "build", "--replace-draft", "--publish"
                        }));
        assertEquals(
                new MapInstallRequest(MapTemplateId.RIPTIDE_INTRODUCTION, "lesson", true, false),
                AdminMapInstallSubCommand.parse(
                        new String[] {"riptide", "_introduction", "lesson", "--publish"}));
        for (String input :
                List.of(
                        "bingo a build",
                        "unknown a build",
                        "laserbox a",
                        "laserbox ../b build",
                        "laserbox _aux build",
                        "laserbox a --publish",
                        "laserbox a build --unknown",
                        "laserbox a build --publish --publish",
                        "laserbox a build --replace-draft --publish extra"))
            assertNull(AdminMapInstallSubCommand.parse(input.split(" ")), input);
        for (String name :
                List.of(
                        "",
                        ".",
                        "..",
                        ".hidden",
                        "../a",
                        "a/b",
                        "a\\b",
                        "/tmp",
                        "C:folder",
                        "a b",
                        "-flags")) assertFalse(MapInstallRequest.validFolder(name), name);
    }

    @Test
    void onlyAdminConsoleCanRunOrComplete(@TempDir Path root) throws Exception {
        AdminMessages.COMMAND_USAGE = "%usage%";
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var editor = plugin.getPrepareSessionManager();
        var command = new AdminMapInstallSubCommand(plugin);
        var console = mock(ConsoleCommandSender.class);
        var player = mock(Player.class);
        when(player.hasPermission("cc.admin")).thenReturn(true);
        var args = new String[] {"skywars", "island", "build", "--publish"};
        command.onCommand(player, null, "", args);
        command.onCommand(console, null, "", args);
        verify(editor, never()).installMap(any(), any());
        assertTrue(command.onTabComplete(player, null, "", args).isEmpty());
        when(console.hasPermission("cc.admin")).thenReturn(true);
        command.onCommand(console, null, "", args);
        verify(editor).installMap(console, AdminMapInstallSubCommand.parse(args));

        var paths = PluginPaths.of(root);
        when(plugin.paths()).thenReturn(paths);
        Path folder =
                Files.createDirectories(paths.incomingDir().resolve("build/world")).getParent();
        Files.createFile(folder.resolve("map.yml"));
        Files.createSymbolicLink(paths.incomingDir().resolve("link"), folder);
        Files.createFile(
                Files.createDirectory(paths.incomingDir().resolve("config")).resolve("map.yml"));
        assertEquals(
                List.of("build"),
                command
                        .onTabComplete(console, null, "", new String[] {"skywars", "island", ""})
                        .stream()
                        .sorted()
                        .toList());
        assertEquals(
                List.of("--replace-draft"),
                command.onTabComplete(
                        console,
                        null,
                        "",
                        new String[] {"skywars", "island", "build", "--publish", ""}));
    }
}
