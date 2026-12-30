package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestMapConfig;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

class GamePreparationTest {
    @TempDir Path directory;

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void everyGameUsesTheSameFiveSecondEndpoint(GameTypeEnum game) throws Exception {
        try (var f = new Fixture(directory)) {
            set(f.area, "gameTypeEnum", game);
            AtomicInteger starts = new AtomicInteger();
            f.countdown(
                    5,
                    true,
                    () -> {
                        assertEquals(GameStageEnum.PROGRESS, f.area.getGameStageEnum());
                        starts.incrementAndGet();
                    });
            var task = f.last();
            assertEquals(0, task.delay);
            assertEquals(20, task.period);
            f.ticks(task, 5);
            assertEquals(0, starts.get());
            assertFalse(f.area.currentRun().hasStarted());
            assertEquals(List.of("5", "4", "3", "2", "1"), f.area.titles);
            task.tick.run();
            task.tick.run();
            assertEquals(1, starts.get());
            assertTrue(f.area.currentRun().hasStarted());
            assertEquals(1, f.area.startAnnouncements);
            assertEquals(List.of(3, 2, 1, 0), f.area.notes);
            assertTrue(task.cancelled);
        }
    }

    @Test
    void skippedIntroductionProtectsCagesUntilTheFiveTitles() throws Exception {
        try (var f = new Fixture(directory)) {
            f.configurePacing();
            var blocks = org.mockito.Mockito.mock(CountdownBlockDisappearance.class);
            set(f.area, "countdownBlockDisappearance", blocks);
            AtomicInteger starts = new AtomicInteger();
            f.area.startGameIntroduction(() -> f.countdown(5, true, starts::incrementAndGet));
            var task = f.last();
            f.ticks(task, 12);
            assertEquals(12, f.area.bars.size());
            assertEquals("17/17", f.area.bars.getFirst());
            assertEquals("6/17", f.area.bars.getLast());
            assertTrue(f.area.titles.isEmpty());
            assertTrue(f.area.notes.isEmpty());
            org.mockito.Mockito.verifyNoInteractions(blocks);
            task.tick.run();
            org.mockito.Mockito.verify(blocks).start(5);
            f.ticks(task, 4);
            assertEquals(List.of("5", "4", "3", "2", "1"), f.area.titles);
            assertEquals(List.of(3, 2, 1), f.area.notes);
            assertEquals(0, starts.get());
            task.tick.run();
            assertEquals(1, starts.get());
            org.mockito.Mockito.verifyNoMoreInteractions(blocks);
        }
    }

    @Test
    void actualIntroductionOrDedicatedPreparationDoesNotStackAnotherBuffer() throws Exception {
        for (boolean introduction : List.of(true, false)) {
            try (var f = new Fixture(directory)) {
                f.configurePacing();
                Runnable countdown = () -> f.countdown(5, true, () -> {});
                if (introduction) {
                    f.introduction(countdown);
                    f.ticks(f.last(), 91);
                } else {
                    f.area.roundClock().start(2, ignored -> {}, countdown);
                    f.ticks(f.last(), 2);
                }
                f.last().tick.run();
                assertEquals(List.of("5"), f.area.titles);
            }
        }
    }

    @Test
    void selectionWindowHandsOffWithoutStartingGameplayOrCancellingNewTask() throws Exception {
        try (var f = new Fixture(directory)) {
            AtomicInteger starts = new AtomicInteger();
            f.countdown(15, false, () -> f.countdown(5, true, starts::incrementAndGet));
            var selection = f.last();
            f.ticks(selection, 16);
            var actual = f.last();
            assertNotSame(selection, actual);
            assertEquals(GameStageEnum.COUNTDOWN, f.area.getGameStageEnum());
            assertEquals(0, starts.get());
            assertTrue(f.area.notes.isEmpty());
            selection.tick.run();
            assertFalse(actual.cancelled);
            f.ticks(actual, 6);
            assertEquals(1, starts.get());
        }
    }

    @Test
    void cancelledCountdownCannotAlterNewCountdown() throws Exception {
        try (var f = new Fixture(directory)) {
            f.countdown(0, true, () -> fail("retired callback"));
            var old = f.last();
            f.area.cancelFinalCountdown();
            f.countdown(2, true, () -> {});
            var current = f.last();
            old.tick.run();
            assertFalse(current.cancelled);
            assertTrue(f.area.titles.isEmpty());
            f.ticks(current, 3);
            assertEquals(1, f.area.startAnnouncements);
        }
    }

    @Test
    void newCountdownStartedInsideOldStartCallbackOwnsAnnouncementsAndFailure() throws Exception {
        try (var f = new Fixture(directory)) {
            f.countdown(
                    0,
                    true,
                    () -> {
                        f.countdown(0, true, () -> {});
                        throw new IllegalStateException("old callback failed after handoff");
                    });
            f.last().tick.run();
            assertEquals(0, f.area.aborts);
            assertEquals(0, f.area.startAnnouncements);
            assertFalse(f.last().cancelled);
            f.last().tick.run();
            assertEquals(1, f.area.startAnnouncements);
        }
    }

    @Test
    void retiredRunStageGenerationPluginAndDisposalCannotStartGameplay() throws Exception {
        for (String invalid : List.of("stage", "generation", "plugin", "dispose")) {
            try (var f = new Fixture(directory)) {
                f.countdown(0, true, () -> fail(invalid));
                switch (invalid) {
                    case "stage" -> f.area.fixtureStage(GameStageEnum.END);
                    case "generation" -> f.area.nextGeneration();
                    case "plugin" -> set(f.plugin, "loaded", false);
                    case "dispose" -> f.area.dispose();
                }
                f.last().tick.run();
                assertTrue(f.last().cancelled);
                assertEquals(0, f.area.startAnnouncements);
            }
        }
    }

    @Test
    void stoppedAndIdleAreasCannotBeResurrectedByCountdownRequests() throws Exception {
        for (GameStageEnum stage :
                List.of(GameStageEnum.END, GameStageEnum.WAITING, GameStageEnum.LOADING)) {
            try (var f = new Fixture(directory)) {
                f.area.fixtureStage(stage);
                f.countdown(0, true, () -> fail("not an admitted start"));
                assertTrue(f.tasks.isEmpty());
                assertEquals(stage, f.area.getGameStageEnum());
            }
        }
    }

    @Test
    void schedulerRejectionAndCallbackFailureAbortOnlyTheirOwnRun() throws Exception {
        try (var f = new Fixture(directory)) {
            f.reject = true;
            f.countdown(0, true, () -> fail("rejected scheduling"));
            assertEquals(1, f.area.aborts);
            f.reject = false;
            f.area.fixtureStage(GameStageEnum.PREPARATION);
            f.countdown(
                    0,
                    true,
                    () -> {
                        throw new IllegalStateException("start failed");
                    });
            f.last().tick.run();
            f.last().tick.run();
            assertEquals(2, f.area.aborts);
            assertTrue(f.last().cancelled);
        }
    }

    @Test
    void synchronousSchedulerCompletionStillCancelsItsReturnedHandle() throws Exception {
        try (var f = new Fixture(directory)) {
            f.immediate = true;
            AtomicInteger starts = new AtomicInteger();
            f.countdown(0, true, starts::incrementAndGet);
            assertEquals(1, starts.get());
            assertTrue(f.last().cancelled);
        }
    }

    @Test
    void arenaSetupMustStayInItsOriginalRunBeforeStartingIntroduction() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.setIntroductionEnabledForNextStart(true);
            f.area.setupHook = f.area::nextGeneration;
            f.area.startGamePreparation();
            assertTrue(f.tasks.isEmpty());
            assertEquals(0, f.area.formalStarts);
            f.area.setupHook = () -> f.area.fixtureStage(GameStageEnum.END);
            f.area.startGamePreparation();
            assertTrue(f.tasks.isEmpty());
            f.area.fixtureStage(GameStageEnum.LOADING);
            f.area.setupHook = () -> {};
            f.area.setIntroductionEnabledForNextStart(true);
            f.area.startGamePreparation();
            assertTrue(f.area.isIntroductionPhase());
            f.ticks(f.last(), 92);
            assertEquals(1, f.area.formalStarts);
        }
    }

    @Test
    void duplicateSettlementAndReentrantResetCannotScheduleASecondRelease() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.fixtureStage(GameStageEnum.WAITING);
            f.area.prepareRunMode(GameRunMode.GAME);
            f.area.fixtureStage(GameStageEnum.END);
            f.area.beginPostGameSettlement();
            var event = new ink.ziip.championshipscore.core.event.ChampionshipsCoreEvent() {};
            f.onEvent =
                    () -> {
                        f.area.settleLocalGame(event, () -> {});
                        f.area.nextGeneration();
                    };
            f.area.settleLocalGame(event, () -> {});
            f.area.beginPostGameSettlement();
            f.area.settleLocalGame(event, () -> {});
            assertEquals(1, f.events);
            assertTrue(f.tasks.isEmpty());
        }
    }

    @Test
    void introductionUsesFrozenSectionsAndCompletesExactlyOnce() throws Exception {
        try (var f = new Fixture(directory)) {
            AtomicInteger complete = new AtomicInteger();
            f.introduction(complete::incrementAndGet);
            var intro = f.last();
            f.area.rules.clear();
            assertTrue(f.area.isIntroductionPhase());
            f.ticks(intro, 90);
            assertEquals(0, complete.get());
            intro.tick.run();
            intro.tick.run();
            assertEquals(List.of("one", "two", "three"), f.area.sections);
            assertEquals(1, complete.get());
            assertEquals(1, f.area.stops);
            assertFalse(f.area.isIntroductionPhase());
            assertEquals(1, f.area.teleports);
            assertEquals(100, f.area.titleStay);
        }
    }

    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void introductionsAreArmedOnlyForEventShapedRuns(GameRunMode mode) throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.fixtureStage(GameStageEnum.WAITING);
            f.area.prepareRunMode(mode);
            f.area.fixtureStage(GameStageEnum.PREPARATION);
            AtomicInteger complete = new AtomicInteger();
            f.area.setIntroductionEnabledForNextStart(true);
            f.area.startGameIntroduction(complete::incrementAndGet);
            boolean expected = mode == GameRunMode.EVENT || mode == GameRunMode.TEST_EVENT;
            assertEquals(expected, f.area.isIntroductionPhase());
            assertEquals(expected ? 0 : 1, complete.get());
            f.area.cancelIntroduction();
            f.area.startGameIntroduction(complete::incrementAndGet);
            assertEquals(expected ? 1 : 2, complete.get());
        }
    }

    @Test
    void leaveLobbyBeforeApplyingIntroductionModesAndStopIfTeleportCancelledRun() throws Exception {
        for (boolean cancel : List.of(false, true)) {
            try (var f = new Fixture(directory)) {
                var events = new ArrayList<String>();
                f.area.startHook = () -> events.add("start");
                f.area.teleportHook =
                        () -> {
                            events.add("teleport");
                            if (cancel) f.area.cancelIntroduction();
                        };
                set(
                        f.area,
                        "recovery",
                        new ParticipantRecovery(f.area) {
                            @Override
                            void introduce() {
                                events.add("mode");
                            }
                        });
                f.introduction(() -> fail("unexpected completion"));
                assertEquals(
                        cancel
                                ? List.of("start", "teleport")
                                : List.of("start", "teleport", "mode"),
                        events);
                assertEquals(!cancel, f.area.isIntroductionPhase());
            }
        }
    }

    @Test
    void onlyAnActiveStaticSpectatorIntroductionRequiresProtection() throws Exception {
        try (var f = new Fixture(directory)) {
            f.config.setIntroductionGameMode(SpectatorStateService.introductionMode(true));
            assertFalse(f.area.requiresIntroductionSpectator());
            f.introduction(() -> {});
            assertTrue(f.area.requiresIntroductionSpectator());
            f.area.cancelIntroduction();
            assertFalse(f.area.requiresIntroductionSpectator());
            f.area.interactive = true;
            f.introduction(() -> {});
            assertFalse(f.area.requiresIntroductionSpectator());
            assertEquals(GameMode.ADVENTURE, f.area.participantIntroductionMode());
        }
    }

    @Test
    void interactiveLessonRunsWithoutChatRulesAndReceivesOneStopHook() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.interactive = true;
            f.area.rules.clear();
            assertEquals(GameMode.ADVENTURE, f.area.participantIntroductionMode());
            f.introduction(() -> {});
            f.ticks(f.last(), 91);
            f.area.cancelIntroduction();
            assertEquals(1, f.area.starts);
            assertEquals(1, f.area.stops);
            assertTrue(f.area.sections.isEmpty());
            assertEquals(0, f.area.titleStay);
        }
    }

    @Test
    void extendedIntroductionCapturesDurationAndKeepsTheSameLifecycle() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.interactive = true;
            f.area.duration = 180;
            AtomicInteger complete = new AtomicInteger();
            f.introduction(complete::incrementAndGet);
            var task = f.last();
            f.area.duration = 90; // Changing the next request must not shorten this lesson.
            f.ticks(task, 91);
            assertEquals(0, complete.get());
            assertTrue(f.area.isIntroductionPhase());
            assertEquals("180/180", f.area.bars.getFirst());
            f.ticks(task, 90);
            assertEquals(1, complete.get());
            assertEquals(1, f.area.stops);
            assertTrue(task.cancelled);
            task.tick.run();
            assertEquals(1, complete.get());
        }
    }

    @Test
    void oldIntroductionCannotStopOrCompleteItsReplacement() throws Exception {
        try (var f = new Fixture(directory)) {
            f.introduction(() -> fail("old completion"));
            var old = f.last();
            f.area.cancelIntroduction();
            AtomicInteger completed = new AtomicInteger();
            f.introduction(completed::incrementAndGet);
            var current = f.last();
            f.ticks(old, 100);
            assertFalse(current.cancelled);
            assertTrue(f.area.isIntroductionPhase());
            assertEquals(1, f.area.stops);
            f.ticks(current, 91);
            assertEquals(1, completed.get());
        }
    }

    @Test
    void stopHookCanReplaceIntroductionWithoutOldCompletionOrCleanup() throws Exception {
        try (var f = new Fixture(directory)) {
            f.introduction(() -> fail("replaced completion"));
            var old = f.last();
            f.area.stopHook =
                    () -> {
                        f.area.stopHook = () -> {};
                        f.introduction(() -> {});
                    };
            f.ticks(old, 91);
            assertTrue(f.area.isIntroductionPhase());
            assertFalse(f.last().cancelled);
            assertEquals(0, f.area.barClears);
        }
    }

    @Test
    void cancellingStartHookPreventsModeChangesTeleportAndScheduling() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.startHook = f.area::cancelIntroduction;
            f.introduction(() -> fail("cancelled"));
            assertEquals(1, f.area.stops);
            assertEquals(0, f.area.teleports);
            assertTrue(f.tasks.isEmpty());
        }
    }

    @Test
    void cancellingDuringRuleBroadcastCannotRenderCountdownOrComplete() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.ruleHook = f.area::cancelIntroduction;
            f.introduction(() -> fail("cancelled broadcast"));
            f.ticks(f.last(), 10);
            f.area.bars.clear();
            f.last().tick.run();
            assertTrue(f.area.bars.isEmpty());
            assertEquals(1, f.area.stops);
        }
    }

    @Test
    void cancelledBeforeStartDoesNotLeakArmedIntroductionIntoNextRun() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.setIntroductionEnabledForNextStart(true);
            f.area.cancelIntroduction();
            AtomicInteger complete = new AtomicInteger();
            f.area.startGameIntroduction(complete::incrementAndGet);
            assertEquals(1, complete.get());
            assertTrue(f.tasks.isEmpty());
        }
    }

    @Test
    void replacingAdmissionRetiresOldPreparationEvenWithoutGenerationChange() throws Exception {
        try (var f = new Fixture(directory)) {
            f.introduction(() -> fail("retired lesson completed"));
            var retired = f.last();
            var captured = f.area.currentRunGuard();
            f.area.fixtureStage(GameStageEnum.WAITING);
            f.area.prepareRunMode(GameRunMode.EVENT);
            f.area.fixtureStage(GameStageEnum.PREPARATION);
            assertFalse(captured.getAsBoolean());
            assertTrue(retired.cancelled);
            assertEquals(1, f.area.stops);
            f.introduction(() -> {});
            var current = f.last();
            retired.tick.run();
            assertFalse(current.cancelled);
            assertTrue(f.area.isIntroductionPhase());
            assertEquals(1, f.area.stops);
        }
    }

    @Test
    void presentationDurationResetsBetweenPhases() throws Exception {
        try (var f = new Fixture(directory)) {
            f.area.showPreparationCountdown(90);
            f.area.showPreparationCountdown(45);
            assertEquals(List.of("90/90", "45/90"), f.area.bars);
            f.area.timerBar.clear();
            f.area.showPreparationCountdown(15);
            assertEquals("15/15", f.area.bars.getLast());
        }
    }

    @Test
    void staleBlockRemovalCannotTouchNewCountdownSnapshots() throws Exception {
        // Paper resolves Material.isAir through its native registry. Supply only this block's
        // external type for the isolated scheduler test, and restore it before other tests run.
        var typeField = field(Material.class, "blockType");
        Object previous = typeField.get(Material.STONE);
        var stone =
                proxy(
                        org.bukkit.block.BlockType.class,
                        (p, m, a) -> {
                            if (m.getName().equals("isAir")) return false;
                            throw new AssertionError(m.getName());
                        });
        typeField.set(
                Material.STONE,
                (java.util.function.Supplier<org.bukkit.block.BlockType>) () -> stone);
        try (var f = new Fixture(directory)) {
            f.area.blocks = true;
            f.area.countdownBlockDisappearance.start(5);
            assertFalse(f.tasks.isEmpty(), f.area.errors.toString());
            var oldBlocks = f.tasks.getFirst();
            f.countdown(5, true, () -> {});
            var newBlocks = f.tasks.get(1);
            oldBlocks.tick.run();
            assertEquals(0, f.removedBlocks);
            assertFalse(newBlocks.cancelled);
            newBlocks.tick.run();
            assertEquals(1, f.removedBlocks);
        } finally {
            typeField.set(Material.STONE, previous);
        }
    }

    @Test
    void introductionFailureIncludesSkippedAndRejectedStarts() throws Exception {
        for (String failure : List.of("skipped", "hook", "scheduler")) {
            try (var f = new Fixture(directory)) {
                if (failure.equals("skipped")) {
                    f.area.startGameIntroduction(
                            () -> {
                                throw new IllegalStateException("preparation failed");
                            });
                } else {
                    if (failure.equals("hook"))
                        f.area.startHook =
                                () -> {
                                    throw new IllegalStateException("lesson failed");
                                };
                    else f.reject = true;
                    f.introduction(() -> fail("failed introduction"));
                    assertEquals(1, f.area.stops);
                }
                assertEquals(1, f.area.aborts);
                assertEquals(RunResult.FAILED, f.area.currentRun().result().join());
                assertTrue(f.area.currentRun().restoration().join());
                assertFalse(f.area.isIntroductionPhase());
            }
        }
    }

    @Test
    void replacementStartedByCancellationHookWinsOverOuterRequest() throws Exception {
        try (var f = new Fixture(directory)) {
            f.introduction(() -> fail("old completion"));
            f.area.stopHook = () -> f.countdown(2, true, () -> {});
            f.introduction(() -> fail("superseded request"));
            assertFalse(f.area.isIntroductionPhase());
            assertFalse(f.last().cancelled);
            f.ticks(f.last(), 3);
            assertEquals(1, f.area.startAnnouncements);
        }
    }

    private static final class Task {
        final Runnable tick;
        final long delay;
        final long period;
        boolean cancelled;
        final BukkitTask handle =
                proxy(
                        BukkitTask.class,
                        (p, m, a) -> {
                            if (!m.getName().equals("cancel"))
                                throw new AssertionError(m.getName());
                            cancelled = true;
                            return null;
                        });

        Task(Runnable tick, long delay, long period) {
            this.tick = tick;
            this.delay = delay;
            this.period = period;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final List<Task> tasks = new ArrayList<>();
        final Map<String, Object> oldMessages = new HashMap<>();
        final Config config;
        final Area area;
        Runnable onEvent = () -> {};
        int events;
        boolean reject;
        boolean immediate;
        int removedBlocks;

        Fixture(Path directory) throws Exception {
            var scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (!m.getName().equals("runTaskTimer"))
                                    throw new AssertionError(m.getName());
                                if (reject) throw new IllegalStateException("scheduler rejected");
                                var task = new Task((Runnable) a[1], (Long) a[2], (Long) a[3]);
                                tasks.add(task);
                                if (immediate) task.tick.run();
                                return task.handle;
                            });
            World[] world = new World[1];
            var state =
                    proxy(
                            BlockState.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getWorld" -> world[0];
                                        case "getType" -> Material.STONE;
                                        case "getX", "getY", "getZ" -> 0;
                                        case "update" -> true;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var block =
                    proxy(
                            Block.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getState" -> state;
                                        case "setType" -> {
                                            removedBlocks++;
                                            yield null;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
            UUID worldId = UUID.randomUUID();
            world[0] =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getBlockAt" -> block;
                                        case "getUID" -> worldId;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var plugins =
                    proxy(
                            PluginManager.class,
                            (p, m, a) -> {
                                if (m.getName().equals("callEvent")) {
                                    events++;
                                    onEvent.run();
                                }
                                return null;
                            });
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getScheduler" -> scheduler;
                                        case "getPluginManager" -> plugins;
                                        case "getWorld" -> world[0];
                                        case "isPrimaryThread" -> true;
                                        default -> throw new AssertionError(m.getName());
                                    });
            set(plugin, "server", server);
            set(plugin, "dataFolder", directory.toFile());
            set(plugin, "loaded", true);
            set(plugin, "isEnabled", true);
            field(Bukkit.class, "server").set(null, server);
            for (String key : List.of("GAME_PREPARATION_COUNT_DOWN", "GAME_INTRODUCTION_TITLE")) {
                var message =
                        field(
                                ink.ziip.championshipscore.core.config.message.GameMessages.class,
                                key);
                oldMessages.put(key, message.get(null));
                message.set(null, "game %game% %time%");
            }
            config = new Config(plugin);
            config.setSpectatorSpawnPoint(new Location(world[0], 0, 0, 0));
            area = new Area(plugin, config);
            set(
                    area,
                    "audience",
                    new GameAudience(area) {
                        @Override
                        public void title(String title, String subtitle, int stay) {
                            area.titleStay = stay;
                        }

                        @Override
                        public void title(String title, String subtitle) {
                            area.titles.add(title);
                        }

                        @Override
                        public void countdownNote(int seconds) {
                            area.notes.add(seconds);
                        }

                        @Override
                        public void message(String message) {}

                        @Override
                        void resetLevels() {}
                    });
            set(
                    area,
                    "timerBar",
                    new GameTimerBar(area) {
                        @Override
                        public void show(
                                String title,
                                int remaining,
                                int duration,
                                org.bukkit.boss.BarColor color) {
                            assertEquals(org.bukkit.boss.BarColor.BLUE, color);
                            area.bars.add(remaining + "/" + duration);
                        }

                        @Override
                        public void clear() {
                            super.clear();
                            area.barClears++;
                        }
                    });
            area.fixtureStage(GameStageEnum.WAITING);
            area.prepareRunMode(GameRunMode.EVENT);
            area.fixtureStage(GameStageEnum.PREPARATION);
        }

        void configurePacing() throws Exception {
            var manager =
                    allocate(
                            ink.ziip.championshipscore.core.config.manager.ConfigurationManager
                                    .class);
            set(
                    manager,
                    "introductions",
                    ink.ziip.championshipscore.core.config.manager.GameIntroductions.parse(
                            ink.ziip.championshipscore.support.BundledYaml.load("rules.yml")));
            set(plugin, "configurationManager", manager);
        }

        Task last() {
            return tasks.getLast();
        }

        void ticks(Task task, int count) {
            for (int i = 0; i < count; i++) task.tick.run();
        }

        void countdown(int seconds, boolean transition, Runnable start) {
            if (transition) area.startFinalCountdown(seconds, "game", "start", "", start);
            else area.startSelectionCountdown(seconds, "game", start);
        }

        void introduction(Runnable complete) {
            area.setIntroductionEnabledForNextStart(true);
            area.startGameIntroduction(complete);
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
            for (var entry : oldMessages.entrySet())
                field(
                                ink.ziip.championshipscore.core.config.message.GameMessages.class,
                                entry.getKey())
                        .set(null, entry.getValue());
        }
    }

    private static final class Config extends TestMapConfig {
        Config(TestPlugin plugin) {
            super(plugin, GameTypeEnum.ParkourTag, "fixture");
        }

        @Override
        public String getCountdownBlockDisappearanceMode() {
            return "RANDOM";
        }
    }

    private static final class Area extends TestArena {
        final List<List<String>> rules =
                new ArrayList<>(List.of(List.of("one"), List.of("two"), List.of("three")));

        @Override
        protected List<List<String>> getIntroductionRules() {
            return rules;
        }

        final List<String> errors = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final List<String> sections = new ArrayList<>();
        final List<String> bars = new ArrayList<>();
        final List<Integer> notes = new ArrayList<>();
        int starts, stops, teleports, titleStay, startAnnouncements, aborts, barClears;
        boolean interactive, blocks;
        int duration = 90;
        Runnable teleportHook = () -> {},
                startHook = () -> {},
                stopHook = () -> {},
                ruleHook = () -> {};

        Area(TestPlugin plugin, Config config) {
            super(plugin, GameTypeEnum.ParkourTag, config);
        }

        void nextGeneration() {
            invalidateParticipantCallbacks();
        }

        void fixtureStage(GameStageEnum stage) {
            try {
                ink.ziip.championshipscore.support.TestObjects.set(this, "gameStageEnum", stage);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
        }

        @Override
        protected int getIntroductionDurationSeconds() {
            return duration;
        }

        @Override
        protected boolean isInteractiveIntroduction() {
            return interactive;
        }

        @Override
        protected void onIntroductionStarted() {
            starts++;
            startHook.run();
        }

        @Override
        protected void onIntroductionStopped() {
            stops++;
            stopHook.run();
        }

        @Override
        protected void broadcastRuleSection(List<String> lines) {
            sections.addAll(lines);
            ruleHook.run();
        }

        @Override
        protected String getFinalCountdownTitle(int seconds) {
            return String.valueOf(seconds);
        }

        @Override
        protected String getFinalCountdownSubtitle(String title, int seconds) {
            return title;
        }

        @Override
        protected void announceGameStart(String title, String subtitle) {
            startAnnouncements++;
        }

        @Override
        protected Vector[] getCountdownBlockDisappearanceBounds() {
            return blocks ? new Vector[] {new Vector(), new Vector()} : null;
        }

        @Override
        public CompletableFuture<Boolean> abortAndReset() {
            aborts++;
            transitionTo(GameStageEnum.END);
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public String getWorldName() {
            return "arena";
        }

        @Override
        public boolean canSaveMap() {
            return getGameStageEnum() == GameStageEnum.WAITING;
        }

        @Override
        protected void logGame(Level level, String event, String message) {
            if (level == Level.SEVERE) errors.add(message);
        }

        @Override
        public void teleportAllSpectators(Location location) {}

        @Override
        public Location getSpectatorSpawnLocation() {
            return gameConfig.getSpectatorSpawnPoint();
        }

        @Override
        public int getTimer() {
            return 0;
        }

        int formalStarts;
        Runnable setupHook = () -> {};

        @Override
        protected void prepareArena() {
            setupHook.run();
        }

        @Override
        protected void startFormalPreparation() {
            formalStarts++;
        }

        @Override
        public void teleportAllPlayers(Location location) {
            teleports++;
            teleportHook.run();
        }
    }

    @Test
    void adminAdvanceRunsOwnedCallbacksOnceAndRebasesElapsedClock() throws Exception {
        try (var f = new Fixture(directory)) {
            var count = new AtomicInteger();
            f.introduction(() -> f.countdown(15, true, count::incrementAndGet));
            var intro = f.last();
            var run = f.area.currentRun();
            assertTrue(run.skipIntroduction());
            intro.tick.run();
            assertFalse(run.skipIntroduction());
            var countdown = f.last();
            assertTrue(run.skipCountdown());
            countdown.tick.run();
            assertEquals(1, count.get());
            assertFalse(run.skipCountdown());
            var elapsed = new java.util.concurrent.atomic.AtomicLong(400);
            var values = new ArrayList<Integer>();
            run.clock.start(90, elapsed::get, values::add, count::incrementAndGet);
            assertTrue(run.setRemainingSeconds(4));
            elapsed.addAndGet(20);
            f.last().tick.run();
            assertTrue(run.setRemainingSeconds(0));
            assertFalse(run.setRemainingSeconds(5));
            assertEquals(List.of(90, 4, 3, 0), values);
            assertEquals(2, count.get());
        }
    }

    @Test
    void disposalCompletesRestorationEvenWhenBothLeasesThrow() throws Exception {
        try (var f = new Fixture(directory)) {
            var run = f.area.currentRun();
            var first =
                    org.mockito.Mockito.mock(
                            ink.ziip.championshipscore.core.world.ArenaLease.class);
            var second =
                    org.mockito.Mockito.mock(
                            ink.ziip.championshipscore.core.world.ArenaLease.class);
            set(f.area, "runLease", first);
            set(f.area, "auxiliaryLease", second);
            var failure = new IllegalStateException("auxiliary");
            var later = new IllegalStateException("main");
            org.mockito.Mockito.doThrow(failure).when(second).close();
            org.mockito.Mockito.doThrow(later).when(first).close();
            var thrown = assertThrows(IllegalStateException.class, f.area::dispose);
            assertSame(failure, thrown);
            assertArrayEquals(new Throwable[] {later}, thrown.getSuppressed());
            assertTrue(run.restoration().isCompletedExceptionally());
        }
    }
}
