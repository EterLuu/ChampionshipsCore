package ink.ziip.championshipscore.api.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.api.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

class GameManagerRoundTransitionTest {
    @Test
    void endingScheduleReleasesOfflineRoundHoldsWithoutTouchingOtherGames() throws Exception {

        var manager = allocate(GameManager.class);
        var plugin = allocate(ChampionshipsCore.class);
        set(
                ChampionshipsCore.class,
                plugin,
                "visibilityManager",
                new PlayerVisibilityManager(plugin));
        var spectators = new SpectatorManager(plugin, manager);
        set(GameManager.class, manager, "spectatorManager", spectators);
        set(SpectatorManager.class, spectators, "loaded", true);
        var registry = new ParticipantRegistry();
        set(GameManager.class, manager, "participants", registry);
        var riptide = allocate(RiptideRushArea.class);
        var other = allocate(RiptideRushArea.class);
        set(BaseGameInstance.class, riptide, "gameTypeEnum", GameTypeEnum.RiptideRush);
        set(BaseGameInstance.class, other, "gameTypeEnum", GameTypeEnum.TNTRun);
        UUID participant = UUID.randomUUID(),
                otherParticipant = UUID.randomUUID(),
                testId = UUID.randomUUID();
        for (var area : List.of(riptide, other)) {
            ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.EVENT);
            registry.release(
                    registry.claim(
                            area,
                            List.of(),
                            List.of(area == riptide ? participant : otherParticipant),
                            false),
                    ParticipantRegistry.Exit.NEXT_ROUND);
        }
        ink.ziip.championshipscore.support.TestObjects.gameMode(riptide, GameRunMode.TEST_EVENT);
        registry.release(
                registry.claim(riptide, List.of(), List.of(testId), false),
                ParticipantRegistry.Exit.NEXT_ROUND);
        var sessionType =
                Arrays.stream(SpectatorManager.class.getDeclaredClasses())
                        .filter(c -> c.getSimpleName().equals("SpectatorSession"))
                        .findFirst()
                        .orElseThrow();
        var sessionConstructor =
                sessionType.getDeclaredConstructor(
                        UUID.class, BaseGameInstance.class, boolean.class);
        sessionConstructor.setAccessible(true);
        Map<UUID, Object> sessions = new HashMap<>();
        sessions.put(participant, sessionConstructor.newInstance(participant, riptide, false));
        sessions.put(
                otherParticipant, sessionConstructor.newInstance(otherParticipant, other, false));
        set(SpectatorManager.class, spectators, "sessions", sessions);
        manager.presence().participantSpectating(participant, riptide, true);
        manager.presence().participantSpectating(otherParticipant, other, true);
        Map<UUID, Boolean> originalPhysics = new HashMap<>(Map.of(participant, false));
        set(SpectatorManager.class, spectators, "participantNoPhysics", originalPhysics);
        var serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object previous = serverField.get(null);
        try {
            serverField.set(
                    null,
                    Proxy.newProxyInstance(
                            Server.class.getClassLoader(),
                            new Class<?>[] {Server.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("getPlayer")) return null;
                                throw new UnsupportedOperationException(method.getName());
                            }));
            assertTrue(manager.isWaitingForNextRound(participant));
            assertSame(riptide, manager.getNextRoundHoldArea(participant));
            assertTrue(spectators.isGameSpectator(participant));
            manager.releaseRoundTransitionHolds(GameTypeEnum.RiptideRush);
            assertFalse(manager.isWaitingForNextRound(participant));
            assertFalse(spectators.isGameSpectator(participant));
            assertTrue(spectators.isGameSpectator(otherParticipant));
            assertTrue(originalPhysics.isEmpty());
            assertTrue(manager.isWaitingForNextRound(otherParticipant));
            assertTrue(manager.isWaitingForNextRound(testId));
            assertDoesNotThrow(() -> manager.releaseRoundTransitionHolds(GameTypeEnum.RiptideRush));
        } finally {
            serverField.set(null, previous);
        }
    }

    private static void set(Class<?> type, Object target, String name, Object value)
            throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
