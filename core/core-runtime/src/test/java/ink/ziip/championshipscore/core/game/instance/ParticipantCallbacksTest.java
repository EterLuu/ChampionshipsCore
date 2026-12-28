package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class ParticipantCallbacksTest {
    @Test
    void admissionReleasesOfflineSpectatorEvenWhenQuitAlreadyDetachedTheSession() throws Exception {
        try (var f = new Fixture()) {
            var presence = f.plugin.getGameManager().presence();
            presence.sideline(f.id, f.area, SidelineReason.ELIMINATED);
            f.current = null;
            assertTrue(
                    presence.presenceOf(f.id).role()
                            == ink.ziip.championshipscore.core.game.presence.ActorPresence.Role
                                    .COMPETITOR_SPECTATING);
            f.area.recovery().resumeForAdmission();
            assertFalse(
                    presence.presenceOf(f.id).role()
                            == ink.ziip.championshipscore.core.game.presence.ActorPresence.Role
                                    .COMPETITOR_SPECTATING);
        }
    }

    @Test
    void validActionRunsOnlyOnce() throws Exception {
        try (var f = new Fixture()) {
            AtomicInteger calls = new AtomicInteger();
            f.area.scheduleGameplayAction(f.player, calls::incrementAndGet, 1);
            f.queue.getFirst().run();
            f.queue.getFirst().run();
            assertEquals(1, calls.get());
        }
    }

    @Test
    void originalConnectionRunAndArenaMustStillOwnThePlayer() throws Exception {
        for (String invalid :
                List.of(
                        "disconnect",
                        "reconnect",
                        "other-area",
                        "new-run",
                        "unload",
                        "dispose",
                        "end",
                        "waiting")) {
            try (var f = new Fixture()) {
                f.area.scheduleParticipantRecovery(f.player, () -> fail(invalid), 1);
                switch (invalid) {
                    case "disconnect" -> f.current = null;
                    case "reconnect" -> f.current = proxy(Player.class, (p, m, a) -> null);
                    case "other-area" -> f.owners.clear();
                    case "new-run" -> set(f.area, "startGeneration", 1L);
                    case "unload" -> set(f.plugin, "loaded", false);
                    case "dispose" -> set(f.area, "disposed", true);
                    case "end" -> set(f.area, "gameStageEnum", GameStageEnum.END);
                    case "waiting" -> set(f.area, "gameStageEnum", GameStageEnum.WAITING);
                }
                f.queue.getFirst().run();
            }
        }
    }

    @Test
    void spectatorCanRecoverButCannotExecuteDelayedGameplay() throws Exception {
        try (var f = new Fixture()) {
            AtomicInteger recoveries = new AtomicInteger();
            f.area.scheduleGameplayAction(f.player, () -> fail("spectator gameplay"), 1);
            f.area.scheduleParticipantRecovery(f.player, recoveries::incrementAndGet, 1);
            f.mode = GameMode.SPECTATOR;
            f.queue.forEach(Runnable::run);
            assertEquals(1, recoveries.get());
        }
    }

    @Test
    void cancelledCallbackCannotConsumeANewRequest() throws Exception {
        try (var f = new Fixture()) {
            f.area.scheduleParticipantRecovery(f.player, () -> fail("cancelled"), 1);
            var callbacks =
                    (ParticipantCallbacks)
                            field(SlotLifecycle.class, "participantCallbacks").get(f.area);
            callbacks.cancel();
            assertEquals(1, f.cancelled);
            AtomicInteger calls = new AtomicInteger();
            f.area.scheduleParticipantRecovery(f.player, calls::incrementAndGet, 1);
            f.queue.forEach(Runnable::run);
            assertEquals(1, calls.get());
        }
    }

    static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final TestArena area = allocate(TestArena.class);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final ParticipantFixture owners;
        final UUID id = UUID.randomUUID();
        final List<Runnable> queue = new ArrayList<>();
        final Player player;
        Player current;
        GameMode mode = GameMode.ADVENTURE;
        int cancelled;

        Fixture() throws Exception {
            player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" -> mode;
                                        default -> throw new AssertionError(m.getName());
                                    });
            current = player;
            field(Bukkit.class, "server")
                    .set(
                            null,
                            proxy(
                                    Server.class,
                                    (p, m, a) -> {
                                        if (m.getName().equals("getPlayer")) return current;
                                        throw new AssertionError(m.getName());
                                    }));
            var manager = allocate(GameManager.class);
            owners = new ParticipantFixture(manager);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            set(plugin, "loaded", true);
            set(plugin, "gameManager", manager);
            set(area, "plugin", plugin);
            set(area, "gameStageEnum", GameStageEnum.PROGRESS);
            set(area, "gameConfig", org.mockito.Mockito.mock(BaseGameConfig.class));
            var session =
                    new MultiTeamMatchSession<>(
                            InstanceFixture.request(area, List.of(), List.of(id)));
            set(area, "activeSession", session);
            owners.claim(area, id);
            set(
                    area,
                    "scheduler",
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                assertEquals("runTaskLater", m.getName());
                                queue.add((Runnable) a[1]);
                                return proxy(
                                        BukkitTask.class,
                                        (t, method, args) ->
                                                switch (method.getName()) {
                                                    case "hashCode" -> System.identityHashCode(t);
                                                    case "equals" -> t == args[0];
                                                    case "cancel" -> {
                                                        cancelled++;
                                                        yield null;
                                                    }
                                                    default ->
                                                            throw new AssertionError(
                                                                    method.getName());
                                                });
                            }));
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }
}
