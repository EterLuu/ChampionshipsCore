package ink.ziip.championshipscore;

import static org.junit.jupiter.api.Assertions.*;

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
