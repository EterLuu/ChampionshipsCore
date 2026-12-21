package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.admin.world.WorldBorderSubCommand;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class WorldBorderCommandTest {
    @Test
    void failedUpdatesDoNotChangeTheLiveOrSavedProfile(@TempDir Path dir) throws Exception {
        var config = new GamesConfig(mock(RuntimePlugin.class));
        config.configurationPath = dir.resolve("games.yml");
        config.loadFromConfiguration(PluginLayoutMigrator.bundled("games.yml"));
        var initial = config.snapshot();
        config.updateWorldOptions(GameTypeEnum.MineHunt, List.of(8200, 3100, 4400, 512, 160, 80));
        var saved = Files.readString(config.configurationPath);
        assertEquals(
                new WorldBorderSpec(8200, 3100, 4400, 512, 160, 80),
                config.snapshot().mineHunt().borders());
        assertEquals(6000, initial.mineHunt().borders().overworldDiameter());
        var next = config.snapshot();
        for (var invalid :
                List.of(
                        List.of(400),
                        List.of(8200, 3100, 200),
                        List.of(8200, 3100, 4400, 4101),
                        List.of(9000, -1)))
            assertThrows(
                    IllegalArgumentException.class,
                    () -> config.updateWorldOptions(GameTypeEnum.MineHunt, invalid));
        assertSame(next, config.snapshot());
        assertEquals(saved, Files.readString(config.configurationPath));
        config.updateWorldOptions(GameTypeEnum.Bingo, List.of(7500, 2400));

        assertEquals(
                new WorldBorderSpec(7500, 2400, 16000, 384, 192, 0),
                config.snapshot().bingo().borders());
        assertEquals(next.mineHunt(), config.snapshot().mineHunt());
        var disk =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        config.configurationPath.toFile());
        assertEquals(config.snapshot(), GamesConfig.parse(disk));
        disk.set("games.MineHunt.rules.hunter-freeze-seconds", 42);
        disk.save(config.configurationPath.toFile());
        config.updateWorldOptions(GameTypeEnum.MineHunt, List.of(8600));
        assertEquals(
                30, config.getConfiguration().getInt("games.MineHunt.rules.hunter-freeze-seconds"));
        disk.load(config.configurationPath.toFile());
        assertEquals(42, disk.getInt("games.MineHunt.rules.hunter-freeze-seconds"));
        assertEquals(8600, disk.getInt("games.MineHunt.world.overworld.border"));
    }

    @Test
    void tabHintsAndLiveRefreshAreScopedToTheChosenGame() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var config = plugin.getConfigurationManager().getGamesConfig();
        when(config.snapshot()).thenReturn(GamesConfig.defaults());
        var command = new WorldBorderSubCommand(plugin);
        var sender = mock(CommandSender.class);
        var root = mock(Command.class);
        assertEquals(
                List.of("minehunt"),
                command.onTabComplete(sender, root, "cc", new String[] {"mi"}));
        assertEquals(
                List.of("6000"),
                command.onTabComplete(sender, root, "cc", new String[] {"minehunt", ""}));
        assertEquals(
                List.of("192"),
                command.onTabComplete(
                        sender,
                        root,
                        "cc",
                        new String[] {"bingo", "8000", "2000", "4000", "384", ""}));
        command.onCommand(sender, root, "cc", new String[] {"minehunt", "oops"});
        verify(config, never()).updateWorldOptions(any(), any());
        command.onCommand(sender, root, "cc", new String[] {"minehunt", "7200", "2200"});
        verify(config).updateWorldOptions(GameTypeEnum.MineHunt, List.of(7200, 2200));
        command.onCommand(sender, root, "cc", new String[] {"bingo", "9400"});
        verify(config).updateWorldOptions(GameTypeEnum.Bingo, List.of(9400));
        verify(plugin.getGameManager().getAreaManager(GameTypeEnum.Bingo))
                .refreshMapInstances("bingo");
        verify(plugin.getGameManager().getAreaManager(GameTypeEnum.MineHunt))
                .refreshMapInstances("minehunt");
    }
}
