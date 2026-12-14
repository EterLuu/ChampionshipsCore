package ink.ziip.championshipscore;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.studio.StudioSessionManager;
import ink.ziip.championshipscore.core.listener.ListenerManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoManager;
import ink.ziip.championshipscore.support.TestObjects;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class LifecycleGraphTest {
    private final List<String> calls = new ArrayList<>();
    private final LifecycleGraph graph =
            new LifecycleGraph((stage, error) -> calls.add("failed " + stage));

    private static class Storage {}

    private static class Remote {}

    private static class Sessions {}

    private static class Games {}

    private void service(Class<?> key, Class<?>... dependencies) {
        graph.register(
                key,
                () -> calls.add("start " + key.getSimpleName()),
                () -> calls.add("stop " + key.getSimpleName()),
                dependencies);
    }

    @Test
    void listenerRootReachesEveryRuntimeManagerInDependencyOrder() throws Exception {
        // Plan the real graph without opening database connections or installing Bukkit listeners.
        var services = new CoreServices(TestObjects.allocate(ChampionshipsCore.class));
        var runtime = (LifecycleGraph) TestObjects.field(CoreServices.class, "graph").get(services);
        runtime.register(ConfigurationManager.class, () -> {}, () -> {});
        for (var key : List.of(DatabaseManager.class, GlowingEntities.class))
            runtime.register(key, () -> {}, () -> {}, ConfigurationManager.class);
        var managers = new ArrayList<Class<?>>();
        for (var field : CoreServices.class.getDeclaredFields()) {
            if (!BaseManager.class.isAssignableFrom(field.getType())) continue;
            TestObjects.set(services, field.getName(), TestObjects.allocate(field.getType()));
            managers.add(field.getType());
        }
        services.registerRuntime();
        var order = runtime.activationOrder(ListenerManager.class);
        managers.removeAll(order);
        assertTrue(managers.isEmpty(), managers::toString);
        assertEquals(ListenerManager.class, order.getLast());
        assertTrue(order.indexOf(RedisManager.class) < order.indexOf(RemoteBingoManager.class));
        assertTrue(
                order.indexOf(RemoteBingoManager.class) < order.indexOf(TestSessionManager.class));
        assertTrue(order.indexOf(TestSessionManager.class) < order.indexOf(GameManager.class));
        assertTrue(order.indexOf(GameManager.class) < order.indexOf(StudioSessionManager.class));
    }

    @Test
    void startsSharedDependenciesOnceAndReversesActualActivationOrder() {
        service(Games.class, Sessions.class, Storage.class);
        service(Remote.class, Storage.class);
        service(Sessions.class, Remote.class);
        service(Storage.class);
        graph.beforeShutdown(() -> calls.add("withdraw"));
        graph.beforeShutdown(() -> calls.add("close menus"));
        graph.start(Storage.class);
        assertEquals(List.of("start Storage"), calls);
        graph.start(Games.class);
        graph.start(Remote.class);
        graph.close();
        graph.close();
        assertEquals(
                List.of(
                        "start Storage",
                        "start Remote",
                        "start Sessions",
                        "start Games",
                        "withdraw",
                        "close menus",
                        "stop Games",
                        "stop Sessions",
                        "stop Remote",
                        "stop Storage"),
                calls);
        assertThrows(IllegalStateException.class, () -> graph.start(Storage.class));
    }

    @Test
    void closesOnlyAttemptedServicesAndContinuesAfterCleanupFailure() {
        service(Storage.class);
        graph.register(
                Remote.class,
                () -> {
                    throw new IllegalArgumentException();
                },
                () -> {
                    throw new IllegalStateException();
                },
                Storage.class);
        service(Sessions.class, Remote.class);
        graph.beforeShutdown(
                () -> {
                    throw new IllegalStateException();
                });
        assertThrows(IllegalArgumentException.class, () -> graph.start(Sessions.class));
        graph.close();
        assertEquals(
                List.of("start Storage", "failed pre-shutdown", "failed Remote", "stop Storage"),
                calls);
    }

    @Test
    void rejectsCyclesMissingAndDuplicateNodesBeforeActivation() {
        service(Storage.class);
        service(Remote.class, Storage.class, Games.class);
        assertThrows(IllegalStateException.class, () -> graph.start(Remote.class));
        assertThrows(IllegalStateException.class, () -> service(Remote.class));
        service(Games.class, Remote.class);
        assertThrows(IllegalStateException.class, () -> graph.start(Games.class));
        graph.close();
        assertTrue(calls.isEmpty());
    }
}
