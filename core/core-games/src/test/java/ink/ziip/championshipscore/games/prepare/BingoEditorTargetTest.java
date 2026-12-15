package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.games.bingo.BingoManager;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.prepare.bingo.BingoPrepareFlow;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionMode;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.logging.Logger;

class BingoEditorTargetTest {
    @TempDir Path root;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(BingoExecutionMode.class)
    void registrationIsEditableWithoutMountedWorldAndPublishesInPlace(BingoExecutionMode mode)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", root.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var server = mock(org.bukkit.Server.class);
        when(server.getScheduler()).thenReturn(mock(org.bukkit.scheduler.BukkitScheduler.class));
        set(plugin, "server", server);
        var manager = new BingoManager(plugin);
        set(manager, "configuredExecutionMode", mode);
        var games = mock(GameManager.class);
        set(plugin, "gameManager", games);
        doReturn(manager).when(games).getAreaManager(GameTypeEnum.Bingo);
        assertTrue(manager.addArea("lobby", ""));
        var live = (BingoConfig) manager.getMapConfig("lobby");
        assertSame(live, manager.getSetupTarget(GameTypeEnum.Bingo, "lobby").config());
        assertEquals(mode == BingoExecutionMode.REMOTE, manager.getArea("lobby") == null);
        Path file = live.configFile();
        var original = Files.readString(file);
        var flow = new BingoPrepareFlow();
        Path working;
        try (var target = BingoEditorTarget.open(plugin, live)) {
            working = target.config().configFile();
            assertTrue(working.startsWith(plugin.paths().stateDir()));
            assertNotSame(live, target.config());
            var session = new PrepareSession(plugin, GameTypeEnum.Bingo, "lobby", target, flow);
            var player =
                    proxy(
                            Player.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getLocation"))
                                    return new Location(
                                            proxy(World.class, (w, method, args) -> "lobby"),
                                            1.25,
                                            65,
                                            -3.5,
                                            37,
                                            19);
                                throw new AssertionError(m);
                            });
            assertTrue(session.correctWorld(player));
            assertTrue(flow.validate(session).isEmpty());
            assertTrue(flow.publish(session).join());
            assertNull(target.config().getSpectatorSpawnPoint());
            assertEquals(1, target.persist(true));
            assertTrue(live.isPrepareReady());
            assertNotEquals(original, Files.readString(file));
            var published = Files.readString(file);
            session.step("spectator_spawn").capture(session, player);
            assertEquals(published, Files.readString(file));
            assertEquals(1, target.persist(false));
            assertTrue(live.isPrepareDirty());
            assertEquals(2, target.persist(true));
            assertTrue(live.isPrepareReady());
            assertTrue(live.getPreparePublishedAt() > 0);
            assertEquals(1.25, live.getSpectatorSpawnPoint().getX());
            assertEquals(37, live.getSpectatorSpawnPoint().getYaw());
            var saved = TemplateEditorTarget.read(file);
            assertFalse(saved.contains("world-name"));
            assertFalse(saved.contains("spawns.spectator.world"));
            assertFalse(saved.contains("spawns.spectator.world_key"));
            target.config().setScatterRadius(81);
        }
        assertFalse(Files.exists(working));
        assertNotEquals(81, live.getScatterRadius());
        assertNull(plugin.getWorldManager());
    }
}
