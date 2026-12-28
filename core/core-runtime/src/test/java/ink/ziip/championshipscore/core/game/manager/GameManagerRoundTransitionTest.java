package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

class GameManagerRoundTransitionTest {
    @Test
    void endingScheduleReleasesOfflineRoundHoldsWithoutTouchingOtherGames() throws Exception {

        var manager = allocate(GameManager.class);
        var plugin = allocate(TestPlugin.class);
        ink.ziip.championshipscore.support.TestObjects.set(
                plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
        var spectators = new SpectatorManager(plugin, manager);
        set(GameManager.class, manager, "spectatorManager", spectators);
        set(SpectatorManager.class, spectators, "loaded", true);
        var registry = new ParticipantRegistry();
        set(GameManager.class, manager, "participants", registry);
        var riptide = allocate(TestArena.class);
        var other = allocate(TestArena.class);
        set(
                ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class,
                riptide,
                "gameTypeEnum",
                GameTypeEnum.RiptideRush);
        set(
                ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class,
                other,
                "gameTypeEnum",
                GameTypeEnum.TNTRun);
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
                        UUID.class,
                        ink.ziip.championshipscore.core.game.slot.ArenaSlot.class,
                        boolean.class);
        sessionConstructor.setAccessible(true);
        Map<UUID, Object> sessions = new HashMap<>();
        sessions.put(participant, sessionConstructor.newInstance(participant, riptide, false));
        sessions.put(
                otherParticipant, sessionConstructor.newInstance(otherParticipant, other, false));
        set(SpectatorManager.class, spectators, "sessions", sessions);
        manager.presence().sideline(participant, riptide, SidelineReason.ELIMINATED);
        manager.presence().sideline(otherParticipant, other, SidelineReason.ELIMINATED);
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
