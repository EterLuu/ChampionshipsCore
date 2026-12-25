package ink.ziip.championshipscore.games.dodgebolt.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class DodgeboltTransitionTest {
    private final List<Runnable> tasks = new ArrayList<>();

    @Test
    void onlyNewestRoundTransitionCanRun() throws Exception {
        var area = stoppingArea();
        schedule(area, () -> fail("obsolete restart"), 20L);
        AtomicInteger current = new AtomicInteger();
        schedule(area, current::incrementAndGet, 60L);
        tasks.forEach(Runnable::run);
        assertEquals(1, current.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"end", "dispose", "new-run"})
    void endedDisposedOrReusedArenaRejectsQueuedRestartAndChampionTasks(String state)
            throws Exception {
        var area = stoppingArea();
        schedule(area, () -> fail(state), 20L);
        switch (state) {
            case "end" -> InstanceFixture.stage(area.slot(), GameStageEnum.END);
            case "dispose" -> set(area.slot(), "disposed", true);
            case "new-run" -> set(area.slot(), "startGeneration", 1L);
        }
        tasks.getFirst().run();
    }

    private DodgeboltSession stoppingArea() throws Exception {
        var area = InstanceFixture.isolated(DodgeboltSession.class);
        InstanceFixture.stage(area.slot(), GameStageEnum.STOPPING);
        set(
                area.slot(),
                "scheduler",
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            tasks.add((Runnable) a[1]);
                            return proxy(BukkitTask.class, (t, n, b) -> null);
                        }));
        return area;
    }

    private static void schedule(DodgeboltSession area, Runnable transition, long delay)
            throws Exception {
        var method =
                DodgeboltSession.class.getDeclaredMethod(
                        "scheduleRoundTransition", Runnable.class, long.class);
        method.setAccessible(true);
        method.invoke(area, transition, delay);
    }

    @Test
    void stoppingRestartVoidsClincherOnlyOnce() throws Exception {
        var area = stoppingArea();
        set(area, "rightWins", 3);
        set(area, "leftWins", 2);
        set(area, "champion", allocate(ink.ziip.championshipscore.api.team.ChampionshipTeam.class));
        set(
                area,
                "roundPoint",
                ink.ziip.championshipscore.games.dodgebolt.model.DodgeboltSide.RIGHT);
        set(area, "platform", org.mockito.Mockito.mock(DodgeboltPlatform.class));
        set(area, "celebration", new DodgeboltCelebration());
        set(area, "flights", new HashMap<>());
        set(area, "stowedTokens", new HashMap<>());
        set(area, "droppedTokens", new HashMap<>());
        set(area, "seats", DodgeboltRoster.empty());
        set(
                area,
                "audience",
                org.mockito.Mockito.mock(
                        ink.ziip.championshipscore.core.game.instance.GameAudience.class));
        assertTrue(area.restartCurrentRound());
        assertTrue(area.restartCurrentRound());
        assertEquals(2, area.getRightWins());
        assertEquals(2, area.getLeftWins());
        assertNull(area.getChampion());
    }

    @Test
    void replayFencesOlderArrowEvenWithSameRoundNumber() throws Exception {
        var arrows = new DodgeboltArrows(stoppingArea());
        var token = arrows.issue();
        assertTrue(arrows.current(token));
        arrows.beginRound();
        assertFalse(arrows.current(token));
        assertTrue(arrows.current(arrows.issue()));
    }
}
