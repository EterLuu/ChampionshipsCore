package ink.ziip.championshipscore.games.riptiderush.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.template.GridCellBinding;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideHitwCatalog;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroductionLesson.Stage;
import ink.ziip.championshipscore.games.riptiderush.support.RiptideTestFixtures;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

class RiptideIntroductionLessonTest {
    @Test
    void completeJourneyMovesOneBlockAtATimeAndLeavesTimeToReadTheFinish() {
        int previous = 0;
        for (int tick = 0; tick < RiptideIntroductionLesson.DURATION_TICKS; tick++) {
            int step = RiptideIntroductionLesson.stepAt(tick);
            assertTrue(step >= previous && step <= previous + 1, "tick " + tick);
            previous = step;
        }
        assertEquals(140, previous);
        assertTrue(Stage.FINISH.start() <= 1720, "at least four seconds for the final explanation");
        assertEquals(4, RiptideIntroductionLesson.departureCountdown(0));
        for (int tick = 0; tick < 80; tick++)
            assertEquals(0, RiptideIntroductionLesson.stepAt(tick));
    }

    @Test
    void stoppedLessonsFinishAllRealMechanicTicksAndWaitBeforeMovingAgain() {
        var colors =
                new RiptideColorFloorRun(
                        7,
                        9,
                        RiptideIntroductionLesson.COLOR_ROUNDS,
                        new Random(1),
                        RiptideColorFloorRun.Theme.TERRACOTTA);
        int elapsed = 0, rounds = 0;
        do {
            elapsed++;
            if (colors.tick()) {
                rounds++;
                if (!colors.advance()) break;
            }
        } while (elapsed < 1800);
        assertEquals(7, rounds);
        assertEquals(
                elapsed + RiptideDeparture.WAIT_TICKS,
                Stage.TRANSFER.start() - Stage.COLOR.start());
        for (int tick = Stage.COLOR.start(); tick < Stage.TRANSFER.start(); tick++)
            assertEquals(64, RiptideIntroductionLesson.stepAt(tick));
        for (int tick = Stage.DODGE.start(); tick < Stage.SPEED.start(); tick++)
            assertEquals(96, RiptideIntroductionLesson.stepAt(tick));
        assertEquals(
                RiptideDodgeRun.DURATION_TICKS + RiptideDeparture.WAIT_TICKS,
                Stage.SPEED.start() - Stage.DODGE.start());
        assertTrue(Stage.DODGE.start() - Stage.TRANSFER.start() > 100, "travel between stops");
    }

    @Test
    void teachingSpeedsMatchAllFormalBands() throws Exception {
        var config = RiptideTestFixtures.config();
        for (int step = 0; step <= 140; step++)
            assertEquals(
                    config.speedAtProgress(step / 140D),
                    RiptideIntroductionLesson.speedAt(step),
                    1e-8);
    }

    @Test
    void wallsComeFromTheRealPoolAndClearBeforeTheMathPreview() {
        var plan = RiptideIntroductionLesson.plan();
        for (var wall :
                plan.levels().stream().filter(l -> l.type() == RiptideLevelType.PASS).toList()) {
            assertTrue(RiptideHitwCatalog.isOriginal(wall.template()));
            assertTrue(
                    RiptideHitwCatalog.passages(wall.template(), false).stream()
                            .anyMatch(p -> p.sill() == 0 && !p.crouch()));
            assertTrue(wall.step() + 4 < RiptideIntroductionLesson.stepAt(Stage.MATH.start()));
        }
        var math = plan.levels().get(2);
        assertEquals(RiptideLevelType.MATH, math.type());
        assertTrue(math.step() - plan.levels().get(1).step() > 4 * 2.95 + 4);
        assertTrue(math.step() + 4 < RiptideIntroductionLesson.COLOR_STEP);
        assertEquals(RiptideIntroductionLesson.COLOR_STEP, plan.levels().get(3).step() - 5);
        assertEquals(RiptideIntroductionLesson.DODGE_STEP, plan.levels().get(4).step() - 5);
        assertTrue(
                plan.levels().get(5).step() - 4
                        > RiptideIntroductionLesson.stepAt(Stage.RHYTHM.start()));
    }

    @Test
    void embeddedLessonTranslatesInclusiveBoundsAndChunkTickets(@TempDir Path folder)
            throws Exception {
        var file =
                Files.writeString(
                        folder.resolve("map.yml"),
                        """
                        dont-edit-this: {version: 2}
                        enabled: true
                        spawn: {x: 0.5, y: 70, z: 0.5, yaw: 0, pitch: 0}
                        bounds:
                          min: {x: -16, y: 65, z: -8}
                          max: {x: 15, y: 80, z: 159}
                        """);
        var world = mock(World.class);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getName()).thenReturn("run_riptiderush_test");
        when(world.getChunkAtAsync(anyInt(), anyInt(), eq(true)))
                .thenReturn(new CompletableFuture<>());
        var plugin = mock(RuntimePlugin.class);
        var cell = new GridCellBinding(MapTemplateId.RIPTIDE_INTRODUCTION, 4096, -512, 1);
        var config = new RiptideIntroductionConfig(plugin, file, world);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(world.getName())).thenReturn(world);
            try (var lesson = new RiptideIntroductionSession(plugin, config, world, cell)) {
                assertEquals(4096.5, lesson.spawn().getX());
                assertTrue(lesson.contains(lesson.spectatorSpawn()));
                assertTrue(lesson.contains(new Location(world, 4080, 65, -520)));
                assertTrue(lesson.contains(new Location(world, 4111.99, 80.99, -352.01)));
                assertFalse(lesson.contains(new Location(world, 4112, 70, -512)));
                assertFalse(lesson.contains(new Location(world, 4096, 81, -512)));
                assertFalse(lesson.contains(new Location(world, 4096, 70, -352)));
                assertFalse(lesson.contains(new Location(world, 0.5, 70, 0.5)));
                assertFalse(lesson.contains(new Location(null, 4096, 70, -512)));
                verify(world, times(22)).getChunkAtAsync(anyInt(), anyInt(), eq(true));
                verify(world).getChunkAtAsync(255, -33, true);
                verify(world).getChunkAtAsync(256, -23, true);
            }
        }
    }
}
