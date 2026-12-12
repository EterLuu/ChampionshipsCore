package ink.ziip.championshipscore.api.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.gameMode;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spectate.SpectatorFixture;
import ink.ziip.championshipscore.api.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.api.game.spectate.SpectatorRouting;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.util.*;

class GameManagerSpectatorFocusTest {
    private ChampionshipsCore plugin;
    private GameManager manager;
    private SpectatorRouting routes;
    private SpectatorFixture fixture;
    private Object originalServer;

    @BeforeEach
    void setUp() throws Exception {
        var serverField = field(Bukkit.class, "server");
        originalServer = serverField.get(null);
        Server server =
                (Server)
                        Proxy.newProxyInstance(
                                Server.class.getClassLoader(),
                                new Class<?>[] {Server.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "getPlayer" -> null;
                                            case "isPrimaryThread" -> true;
                                            default -> throw new AssertionError(method.getName());
                                        });
        serverField.set(null, server);
        plugin = allocate(ChampionshipsCore.class);
        manager = allocate(GameManager.class);
        set(manager, "plugin", plugin);
        set(manager, "areaManagers", new HashMap<>());
        var spectators = new SpectatorManager(plugin, manager);
        set(manager, "spectatorManager", spectators);
        set(plugin, "gameManager", manager);
        set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
        routes = spectators.routes();
        fixture = new SpectatorFixture(spectators);
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, originalServer);
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void parallelPreparationsKeepTheActiveFocus(GameTypeEnum game) throws Exception {
        for (var stage :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            fixture.clear();
            var current = area(game, stage, GameRunMode.EVENT);
            routes.focusOn(current);
            for (int copy = 0; copy < 9; copy++) {
                var spectator = hold(current);
                routes.focusOn(area(game, GameStageEnum.PREPARATION, GameRunMode.EVENT));
                assertSame(current, manager.getPlayerSpectatorStatus(spectator));
                assertFalse(routes.held(spectator, current));
            }
        }
    }

    @Test
    void firstPreparationAdoptsOfflineRoundSpectatorsOnlyOnce() throws Exception {
        var old = area(GameTypeEnum.LaserBox, GameStageEnum.WAITING, GameRunMode.EVENT);
        var first = area(GameTypeEnum.LaserBox, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        var second = area(GameTypeEnum.LaserBox, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        UUID spectator = hold(old);
        routes.focusOn(first);
        routes.focusOn(second);

        assertEquals(Set.of(spectator), first.getSpectatorUniqueIds());
        assertTrue(old.getSpectatorUniqueIds().isEmpty());
        assertTrue(second.getSpectatorUniqueIds().isEmpty());
        assertFalse(routes.held(spectator, first));
        routes.clear(spectator, old);
        assertSame(first, manager.getPlayerSpectatorStatus(spectator));
    }

    @ParameterizedTest
    @EnumSource(
            value = GameRunMode.class,
            names = {"GAME", "DAILY", "TEST_EVENT"})
    void reusedInstanceCannotShowOrReleaseSpectatorsWaitingForAnEvent(GameRunMode reuse)
            throws Exception {
        var arena = area(GameTypeEnum.SkyWars, GameStageEnum.END, GameRunMode.EVENT);
        UUID waiting = hold(arena);
        gameMode(arena, reuse);
        UUID other = UUID.randomUUID();
        fixture.put(other, arena);
        assertEquals(Set.of(other), arena.getSpectatorUniqueIds());
        assertNull(manager.getSpectatorManager().areaOf(waiting));
        arena.releaseAllSpectators();
        assertTrue(routes.held(waiting, arena));
        assertNull(manager.getPlayerSpectatorStatus(other));
        routes.releaseEvent(GameTypeEnum.SkyWars);
        assertNull(manager.getPlayerSpectatorStatus(waiting));
    }

    @Test
    void endedFocusAndDifferentEventsCanSelectANewFocusButStandaloneGamesCannot() throws Exception {
        var ended = area(GameTypeEnum.LaserBox, GameStageEnum.END, GameRunMode.EVENT);
        var next = area(GameTypeEnum.LaserBox, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        routes.focusOn(ended);
        var viewer = hold(ended);
        routes.focusOn(next);
        assertSame(next, manager.getPlayerSpectatorStatus(viewer));

        var other = area(GameTypeEnum.BattleBox, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        routes.focusOn(other);
        for (var mode : List.of(GameRunMode.GAME, GameRunMode.TEST_EVENT)) {
            var waiting = hold(other);
            routes.focusOn(area(GameTypeEnum.LaserBox, GameStageEnum.PREPARATION, mode));
            assertTrue(routes.held(waiting, other));
            routes.focusOn(
                    area(GameTypeEnum.BattleBox, GameStageEnum.PREPARATION, GameRunMode.EVENT));
            assertFalse(routes.held(waiting, other));
            assertSame(other, manager.getPlayerSpectatorStatus(waiting));
        }
    }

    @Test
    void startingFormalGameDoesNotInspectOrEnrollTheOnlineLobby() throws Exception {
        var area = area(GameTypeEnum.CraftingFeast, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        routes.focusOn(area);
        assertTrue(area.getSpectatorUniqueIds().isEmpty());
    }

    private UUID hold(BaseGameInstance area) {
        UUID id = UUID.randomUUID();
        fixture.put(id, area);
        routes.hold(area);
        return id;
    }

    private BaseGameInstance area(GameTypeEnum game, GameStageEnum stage, GameRunMode mode)
            throws Exception {
        var area = allocate(LaserBoxArea.class);
        set(area, "gameTypeEnum", game);
        set(area, "gameStageEnum", stage);
        gameMode(area, mode);
        set(area, "plugin", plugin);
        return area;
    }
}
