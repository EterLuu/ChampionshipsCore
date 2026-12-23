package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.gameMode;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFixture;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.game.spectate.SpectatorRouting;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MatchDriver;
import ink.ziip.championshipscore.support.TestPairedArena;
import ink.ziip.championshipscore.support.TestPlugin;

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
    private TestPlugin plugin;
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
        plugin = allocate(TestPlugin.class);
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

    @Test
    void remoteSeatSurvivesArenaResetAndRequiresExactGameScheduleAndPredecessor() {
        var schedule = UUID.randomUUID();
        var predecessor = UUID.randomUUID();
        var previous = remote(GameTypeEnum.Bingo, schedule, predecessor);
        var id = hold(previous);
        when(previous.getExecutionContext())
                .thenReturn(GameExecutionContext.forRunMode(GameRunMode.GAME));
        var next = remote(GameTypeEnum.Bingo, schedule, UUID.randomUUID());
        routes.focusOn(next);
        assertTrue(routes.held(id, previous));
        assertTrue(routes.adoptRemote(next, UUID.randomUUID()).isEmpty());
        assertTrue(
                routes.adoptRemote(
                                remote(GameTypeEnum.Bingo, UUID.randomUUID(), UUID.randomUUID()),
                                predecessor)
                        .isEmpty());
        assertTrue(
                routes.adoptRemote(
                                remote(GameTypeEnum.SkyWars, schedule, UUID.randomUUID()),
                                predecessor)
                        .isEmpty());
        assertEquals(Set.of(id), routes.adoptRemote(next, predecessor));
        assertSame(next, routes.area(id));
        assertTrue(routes.adoptRemote(next, predecessor).isEmpty());
    }

    private ArenaSlot<?> remote(GameTypeEnum game, UUID schedule, UUID match) {
        var area = mock(ArenaSlot.class);
        var driver = mock(MatchDriver.Remote.class);
        when(driver.matchId()).thenReturn(match);
        when(area.remoteDriver()).thenReturn(driver);
        when(area.isRemoteExecution()).thenReturn(true);
        when(area.isFormalEventRun()).thenReturn(true);
        when(area.getRunMode()).thenReturn(GameRunMode.EVENT);
        when(area.getExecutionContext())
                .thenReturn(GameExecutionContext.formalRun(schedule, UUID.randomUUID(), 1));
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PREPARATION);
        when(area.getGameTypeEnum()).thenReturn(game);
        return area;
    }

    private UUID hold(ArenaSlot<?> area) {
        UUID id = UUID.randomUUID();
        fixture.put(id, area);
        routes.hold(area);
        return id;
    }

    private ArenaSlot<?> area(GameTypeEnum game, GameStageEnum stage, GameRunMode mode)
            throws Exception {
        var area = allocate(TestPairedArena.class);
        set(area, "gameTypeEnum", game);
        set(area, "gameStageEnum", stage);
        gameMode(area, mode);
        set(area, "plugin", plugin);
        return area;
    }

    @Test
    void byeWaitsForFirstCourtThenReturnsToRosterEvenWhenOffline() throws Exception {
        var game = GameTypeEnum.BattleBox;
        var previous = area(game, GameStageEnum.WAITING, GameRunMode.EVENT);
        var first = area(game, GameStageEnum.LOADING, GameRunMode.EVENT);
        var other = area(game, GameStageEnum.PREPARATION, GameRunMode.EVENT);
        var id = UUID.randomUUID();
        var ids = List.of(id);
        var presence = manager.presence();
        presence.claim(previous, ids, true);
        presence.release(previous, ids, true, Map.of());
        routes.watchBye(first, ids);
        assertTrue(routes.held(id, first));
        routes.focusOn(other);
        assertTrue(routes.held(id, first));
        set(first, "gameStageEnum", GameStageEnum.PREPARATION);
        routes.focusOn(first);
        assertEquals(Set.of(id), routes.viewers(first));
        assertTrue(presence.isExcludedFromGameplay(id));
        routes.hold(first);
        manager.removeSpectator(id);
        presence.claim(other, ids, false);
        routes.releaseEvent(game);
        assertTrue(presence.isAliveCompetitor(id));
        assertFalse(presence.isSpectating(id));
        assertNull(routes.area(id));
    }
}
