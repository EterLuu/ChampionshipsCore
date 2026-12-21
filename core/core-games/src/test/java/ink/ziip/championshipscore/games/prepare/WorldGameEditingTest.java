package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.bingo.BingoManager;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;

class WorldGameEditingTest {
    @TempDir Path root;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(WorldExecutionMode.class)
    void presetsCannotBeEditedAsMaps(WorldExecutionMode mode) throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", root.toFile());
        var manager = new BingoManager(plugin);
        set(manager, "configuredExecutionMode", mode);
        assertFalse(manager.canEditMap("bingo"));
        assertFalse(manager.canRenameArea("bingo"));
        assertFalse(manager.deleteArea("bingo"));
        assertFalse(manager.addArea("custom", ""));
        assertFalse(Files.exists(root.resolve("games")));
    }
}
