package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPairedArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class RoundClockTest {
    private final ArenaSlot<?> area;
    private final List<Runnable> ticks = new ArrayList<>();
    private final Set<Integer> cancelled = new HashSet<>();
    private boolean reject, immediate;
    private final List<Long> periods = new ArrayList<>();

    RoundClockTest() throws ReflectiveOperationException {
        area = allocate(TestPairedArena.class);
        set(area, "plugin", allocate(TestPlugin.class));
        set(area, "gameStageEnum", GameStageEnum.PROGRESS);
        set(
                area,
                "scheduler",
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runTaskTimer")) {
                                periods.add((long) a[3]);
                                if ((long) a[3] == 20L) assertEquals(20L, a[2]);
                            } else assertEquals("runTaskLater", m.getName());
                            if (reject) throw new IllegalStateException("rejected");
                            int index = ticks.size();
                            ticks.add((Runnable) a[1]);
                            if (immediate) ticks.get(index).run();
                            return proxy(
                                    BukkitTask.class,
                                    (task, method, args) -> {
                                        assertEquals("cancel", method.getName());
                                        assertTrue(cancelled.add(index));
                                        return null;
                                    });
                        }));
    }

    @Test
    void elapsedClockSkipsStalledTicksWithoutDoubleCountingOrWaitingForTheTickBudget() {
        var elapsed = new java.util.concurrent.atomic.AtomicLong();
        var calls = new ArrayList<Integer>();
        assertTrue(area.roundClock().start(10, elapsed::get, calls::add, () -> calls.add(-1)));
        elapsed.set(19);
        ticks.getFirst().run();
        elapsed.set(141);
        ticks.getFirst().run();
        elapsed.set(200);
        ticks.getFirst().run();
        ticks.getFirst().run();
        assertEquals(List.of(10, 3, 0, -1), calls);
        assertEquals(Set.of(0), cancelled);
    }

    @Test
    void queuedGameTasksCannotOutliveAdmissionOrConsumeNewTasks() throws Exception {
        var count = new AtomicInteger();
        area.roundTasks().repeat(GameStageEnum.PROGRESS, 1, 1, count::incrementAndGet);
        area.roundTasks().later(GameStageEnum.PROGRESS, 2, () -> fail("cancelled delay"));
        ticks.getFirst().run();
        area.invalidateParticipantCallbacks();
        assertEquals(Set.of(0, 1), cancelled);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.prepareRunMode(GameRunMode.TEST);
        set(area, "gameStageEnum", GameStageEnum.PROGRESS);
        area.roundTasks().later(GameStageEnum.PROGRESS, 2, count::incrementAndGet);
        ticks.forEach(Runnable::run);
        ticks.forEach(Runnable::run);
        assertEquals(2, count.get());
    }

    @Test
    void taskCancelsItselfDuringRegistrationAndFailureDoesNotRepeat() {
        immediate = true;
        area.roundTasks()
                .repeat(GameStageEnum.PROGRESS, 0, 1, area::invalidateParticipantCallbacks);
        assertEquals(Set.of(0), cancelled);
        immediate = false;
        area.roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        1,
                        1,
                        () -> {
                            throw new IllegalArgumentException();
                        });
        assertThrows(IllegalArgumentException.class, ticks.getLast()::run);
        ticks.getLast().run();
        assertEquals(Set.of(0, 1), cancelled);
    }

    @Test
    void changesRetirePreparationAndCancelledHandlesCannotClearReplacementTasks() throws Exception {
        set(area, "gameStageEnum", GameStageEnum.PREPARATION);
        var tasks = area.roundTasks();
        var progress = new AtomicInteger();
        tasks.repeat(GameStageEnum.PROGRESS, 1, 5, () -> fail("wrong phase"));
        tasks.repeat(
                GameStageEnum.PREPARATION, 1, 2, () -> area.transitionTo(GameStageEnum.COUNTDOWN));
        assertEquals(1, ticks.size());
        ticks.getFirst().run();
        var kickoff = tasks.later(GameStageEnum.COUNTDOWN, 40, () -> fail("cancelled kickoff"));
        kickoff.cancel();
        kickoff.cancel();
        area.transitionTo(GameStageEnum.PROGRESS);
        tasks.repeat(GameStageEnum.PROGRESS, 5, 5, progress::incrementAndGet);
        ticks.forEach(Runnable::run);
        assertEquals(List.of(2L, 5L), periods);
        assertEquals(Set.of(0, 1), cancelled);
        assertEquals(1, progress.get());
        area.transitionTo(GameStageEnum.STOPPING);
        area.transitionTo(GameStageEnum.COUNTDOWN);
        area.transitionTo(GameStageEnum.PROGRESS);
        ticks.forEach(Runnable::run);
        assertEquals(1, progress.get());
        assertEquals(Set.of(0, 1, 2), cancelled);
    }

    @Test
    void schedulerRejectionAndInvalidIntervalsLeaveNoPendingWork() {
        assertThrows(
                IllegalArgumentException.class,
                () -> area.roundTasks().repeat(GameStageEnum.PROGRESS, 1L, 0L, () -> fail()));
        reject = true;
        assertThrows(
                IllegalStateException.class,
                () -> area.roundTasks().later(GameStageEnum.PROGRESS, 1L, () -> fail()));
        reject = false;
        area.invalidateParticipantCallbacks();
        assertTrue(cancelled.isEmpty());
        assertTrue(ticks.isEmpty());
    }

    @Test
    void fullSecondsAndExactlyOneEndpointEvenForQueuedTicks() {
        var shown = new ArrayList<Integer>();
        var ends = new AtomicInteger();
        assertTrue(
                area.roundClock()
                        .start(
                                2,
                                seconds -> {
                                    assertEquals(seconds, area.getTimer());
                                    shown.add(seconds);
                                },
                                ends::incrementAndGet));
        assertEquals(List.of(2), shown);
        for (int i = 0; i < 4; i++) ticks.getFirst().run();
        assertEquals(List.of(2, 1, 0), shown);
        assertEquals(1, ends.get());
        assertEquals(Set.of(0), cancelled);
    }

    @Test
    void zeroDurationEndsImmediatelyWithoutArmingATask() {
        for (int duration : List.of(0, -2)) {
            var calls = new ArrayList<Integer>();
            assertFalse(area.roundClock().start(duration, calls::add, () -> calls.add(-1)));
            assertEquals(List.of(0, -1), calls);
        }
        assertTrue(ticks.isEmpty());
    }

    @Test
    void replacingClockDuringLastDisplayCannotEndOrCancelItsReplacement() {
        var clock = area.roundClock();
        clock.start(
                1,
                n -> {
                    if (n == 0) clock.start(9, t -> {}, () -> fail("replacement ended"));
                },
                () -> fail("stale end"));
        ticks.getFirst().run();
        ticks.getFirst().run();
        assertEquals(9, area.getTimer());
        ticks.getLast().run();
        assertEquals(8, area.getTimer());
        assertEquals(Set.of(0), cancelled);
    }

    @Test
    void phaseChangeCancelsSelectionBeforeTheNextCountdown() throws Exception {
        set(area, "gameStageEnum", GameStageEnum.PREPARATION);
        area.roundClock().start(20, n -> {}, () -> fail("stale preparation"));
        area.transitionTo(GameStageEnum.COUNTDOWN);
        assertEquals(Set.of(0), cancelled);
        area.transitionTo(GameStageEnum.PROGRESS);
        area.roundClock().start(120, n -> {}, () -> fail("stale progress"));
        ticks.getFirst().run();
        assertEquals(120, area.getTimer());
        area.transitionTo(GameStageEnum.END);
        ticks.getLast().run();
        assertEquals(120, area.getTimer());
        assertEquals(Set.of(0, 1), cancelled);
    }

    @Test
    void aRetiredRunCannotStartOrMutateANewClock() throws Exception {
        var old = area.roundClock();
        old.start(1, n -> {}, () -> fail("stale end"));
        area.invalidateParticipantCallbacks();
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.prepareRunMode(GameRunMode.TEST);
        set(area, "gameStageEnum", GameStageEnum.PROGRESS);
        var live = area.roundClock();
        live.start(12, n -> {}, () -> fail("stale callback"));
        ticks.getFirst().run();
        assertFalse(old.start(10, n -> fail(), () -> fail()));
        assertEquals(12, area.getTimer());
        assertEquals(Set.of(0), cancelled);
        live.reset();
        assertEquals(0, area.getTimer());
    }

    @Test
    void cancellingInitialDisplayAndSchedulerRejectionLeaveNoLiveTask() {
        var clock = area.roundClock();
        assertFalse(clock.start(2, n -> clock.cancel(), () -> fail()));
        reject = true;
        assertThrows(IllegalStateException.class, () -> clock.start(3, n -> {}, () -> fail()));
        assertTrue(ticks.isEmpty());
        reject = false;
        immediate = true;
        var ends = new AtomicInteger();
        assertFalse(clock.start(1, n -> {}, ends::incrementAndGet));
        assertEquals(1, ends.get());
        assertEquals(Set.of(0), cancelled);
    }

    @Test
    void failedDisplayRetiresItsTaskBeforeRethrowing() {
        var clock = area.roundClock();
        clock.start(
                2,
                n -> {
                    if (n == 1) throw new IllegalArgumentException("display");
                },
                () -> fail());
        assertThrows(IllegalArgumentException.class, ticks.getFirst()::run);
        ticks.getFirst().run();
        assertEquals(1, area.getTimer());
        assertEquals(Set.of(0), cancelled);
    }
}
