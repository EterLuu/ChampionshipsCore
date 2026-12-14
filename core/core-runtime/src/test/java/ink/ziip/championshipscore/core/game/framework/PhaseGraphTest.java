package ink.ziip.championshipscore.core.game.framework;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class PhaseGraphTest {
    enum Phase {
        READY,
        PLAY
    }

    @Test
    void orderedCallbacksAndReverseCleanup() {
        var log = new ArrayList<String>();
        var graph =
                new PhaseGraph<Phase>()
                        .attach(
                                new MechanicTrait<>() {
                                    public void onAttach(PhaseGraph<Phase> owner) {
                                        log.add("attach");
                                    }

                                    public void onPhaseEnter(Phase p) {
                                        log.add("+" + p);
                                    }

                                    public void onPhaseExit(Phase p) {
                                        log.add("-" + p);
                                    }

                                    public void onReset() {
                                        log.add("reset");
                                    }

                                    public void onDispose() {
                                        log.add("dispose");
                                    }
                                })
                        .phase(
                                Phase.READY,
                                () -> log.add("enter"),
                                () -> log.add("tick"),
                                () -> log.add("exit"))
                        .phase(Phase.PLAY, () -> {}, () -> {}, () -> {});
        graph.next();
        graph.tick();
        var task = mock(BukkitTask.class);
        graph.track(task);
        graph.onCleanup(() -> log.add("first"));
        graph.onCleanup(() -> log.add("second"));
        graph.next();
        verify(task).cancel();
        graph.reset();
        graph.dispose();
        graph.dispose();
        assertEquals(
                List.of(
                        "attach", "+READY", "enter", "tick", "exit", "-READY", "second", "first",
                        "+PLAY", "-PLAY", "reset", "dispose"),
                log);
        assertThrows(IllegalStateException.class, graph::next);
    }

    @Test
    void oldCallbacksCannotSurviveARepeatedPhaseResetOrDispose() {
        var calls = new AtomicInteger();
        var graph = new PhaseGraph<Phase>().phase(Phase.PLAY, () -> {}, () -> {}, () -> {});
        graph.next();
        var first = graph.guard(calls::incrementAndGet);
        long generation = graph.generation();
        first.run();
        graph.transitionTo(Phase.PLAY);
        assertTrue(graph.generation() > generation);
        first.run();
        var second = graph.guard(calls::incrementAndGet);
        graph.reset();
        graph.next();
        second.run();
        var third = graph.guard(calls::incrementAndGet);
        var task = graph.track(mock(BukkitTask.class));
        graph.dispose();
        third.run();
        verify(task).cancel();
        assertEquals(1, calls.get());
    }

    @Test
    void invalidEdgesPreserveOwnershipAndExitFailureStillCleansUp() {
        var task = mock(BukkitTask.class);
        var graph =
                new PhaseGraph<Phase>((a, b) -> a != b)
                        .phase(
                                Phase.READY,
                                () -> {},
                                () -> {},
                                () -> {
                                    throw new IllegalStateException();
                                })
                        .phase(Phase.PLAY, () -> {}, () -> {}, () -> {});
        graph.next();
        graph.track(task);
        assertThrows(IllegalArgumentException.class, () -> graph.transitionTo(Phase.READY));
        verifyNoInteractions(task);
        assertThrows(IllegalStateException.class, graph::next);
        verify(task).cancel();
        assertNull(graph.current());
    }

    @Test
    void failedEntryRollsBackResources() {
        var graph = new PhaseGraph<Phase>();
        var task = mock(BukkitTask.class);
        graph.phase(
                Phase.READY,
                () -> {
                    graph.track(task);
                    throw new IllegalArgumentException();
                },
                () -> {},
                () -> {});
        assertThrows(IllegalArgumentException.class, graph::next);
        verify(task).cancel();
        assertNull(graph.current());
    }
}
