package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Server;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

class FormalScheduleRegistryTest {
    @Test
    void allExceptDailyOnlyMineHuntHaveExactlyOneOrdinaryOrFinaleRegistration() {
        var ordinary = FormalScheduleRegistry.supportedGames();
        var finale = FinaleGameRegistry.gameTypes();
        assertTrue(java.util.Collections.disjoint(ordinary, finale));
        var supported = EnumSet.copyOf(ordinary);
        supported.addAll(finale);
        assertFalse(ordinary.contains(GameTypeEnum.MineHunt));
        assertFalse(finale.contains(GameTypeEnum.MineHunt));
        assertEquals(EnumSet.complementOf(EnumSet.of(GameTypeEnum.MineHunt)), supported);
    }

    @Test
    void everyOrdinaryGameRoutesStartFailureRoundStateAndStopToItsRegisteredOwner()
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "server", proxy(Server.class, (p, m, a) -> null));
        var manager = new ScheduleManager(plugin);
        for (var game : FormalScheduleRegistry.supportedGames()) {
            var schedule = new RecordingSchedule();
            set(manager, "schedules", java.util.Map.of(game, schedule));
            assertEquals(
                    ScheduleManager.EventAction.UNAVAILABLE,
                    manager.startSchedule(plan(game)),
                    game.name());
            assertEquals("rejected", manager.getFormalEventStartFailure(game));
            assertFalse(manager.isFormalEventRunning(game));
            schedule.accept = true;
            assertEquals(
                    ScheduleManager.EventAction.STARTED,
                    manager.startSchedule(plan(game)),
                    game.name());
            assertTrue(manager.isFormalEventRunning(game));
            assertTrue(manager.hasNextRound(game));
            manager.endGameSchedule(game);
            assertEquals(1, schedule.stops);
            assertFalse(manager.isFormalEventRunning(game));
            assertFalse(manager.hasNextRound(game));
            manager.endGameSchedule(game);
            assertEquals(1, schedule.stops);
        }
    }

    @Test
    void rosterChangeBlocksStartAndUndoUntilItsMainThreadCompletion() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var queued = new java.util.ArrayDeque<Runnable>();
        var scheduler =
                proxy(
                        org.bukkit.scheduler.BukkitScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runTask")) queued.add((Runnable) a[1]);
                            return null;
                        });
        set(plugin, "server", proxy(Server.class, (p, m, a) -> scheduler));
        var manager =
                new ScheduleManager(plugin) {
                    @Override
                    public synchronized boolean isFinaleRunning(GameTypeEnum game) {
                        return false;
                    }
                };
        var schedule = new RecordingSchedule();
        schedule.accept = true;
        var game = GameTypeEnum.Bingo;
        set(manager, "schedules", java.util.Map.of(game, schedule));
        var result = new java.util.concurrent.CompletableFuture<Boolean>();
        var pending = manager.changeIdleEvent(() -> result).toCompletableFuture();
        assertTrue(manager.hasRunningFormalEvent());
        assertTrue(manager.undoLatestGame().toCompletableFuture().isCompletedExceptionally());
        assertTrue(
                manager.changeIdleEvent(() -> result)
                        .toCompletableFuture()
                        .isCompletedExceptionally());
        result.complete(true);
        assertFalse(pending.isDone());
        assertEquals(ScheduleManager.EventAction.UNAVAILABLE, manager.startSchedule(plan(game)));
        queued.removeFirst().run();
        assertTrue(pending.join());
        assertEquals(ScheduleManager.EventAction.STARTED, manager.startSchedule(plan(game)));
        assertTrue(
                manager.changeIdleEvent(() -> result)
                        .toCompletableFuture()
                        .isCompletedExceptionally());
    }

    @Test
    void rejectedRosterCompletionUnlocksTheNextChange() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            throw new IllegalStateException("not accepting callbacks");
                        });
        set(plugin, "server", proxy(Server.class, (p, m, a) -> scheduler));
        var manager =
                new ScheduleManager(plugin) {
                    @Override
                    public boolean isFinaleRunning(GameTypeEnum game) {
                        return false;
                    }
                };
        var changing = new java.util.concurrent.CompletableFuture<Boolean>();
        var result = manager.changeIdleEvent(() -> changing).toCompletableFuture();
        changing.complete(true);
        assertTrue(result.isCompletedExceptionally());
        assertFalse(manager.hasRunningFormalEvent());
        var retry = new java.util.concurrent.CompletableFuture<Boolean>();
        manager.changeIdleEvent(() -> retry);
        assertTrue(manager.hasRunningFormalEvent());
        retry.complete(false);
        assertFalse(manager.hasRunningFormalEvent());
    }

    private static EventStartSelection plan(GameTypeEnum game) {
        return new EventStartSelection(
                game, List.of(RoundMap.single("chosen")), new EventRoster(List.of()));
    }

    private static final class RecordingSchedule implements FormalSchedule {
        public int getSubRound() {
            return 0;
        }

        public void track(ink.ziip.championshipscore.core.game.slot.ArenaSlot<?> area) {
            fail();
        }

        boolean accept;
        boolean enabled;
        int stops;

        public void load() {}

        public void unload() {}

        private EventStartSelection plan;

        public EventStartSelection selection() {
            return plan;
        }

        public boolean startGame(EventStartSelection selection) {
            plan = accept ? selection : null;
            enabled = accept;
            return enabled;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public boolean hasNextRound() {
            return enabled;
        }

        public void endSchedule() {
            stops++;
            enabled = false;
            plan = null;
        }

        public String startFailureReason() {
            return "rejected";
        }
    }

    @Test
    void loadOwnsOneInstancePerGameAndUnloadReleasesTheRegistry() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var scheduler = proxy(BukkitScheduler.class, (p, m, a) -> null);
        set(
                plugin,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> m.getName().equals("getScheduler") ? scheduler : null));
        var manager = new ScheduleManager(plugin);
        set(plugin, "scheduleManager", manager);
        manager.load();
        assertNotNull(
                ((java.util.Map<?, ?>)
                                ink.ziip.championshipscore.support.TestObjects.field(
                                                ScheduleManager.class, "schedules")
                                        .get(manager))
                        .get(GameTypeEnum.BattleBox));
        var first =
                ((java.util.Map<?, ?>)
                                ink.ziip.championshipscore.support.TestObjects.field(
                                                ScheduleManager.class, "schedules")
                                        .get(manager))
                        .get(GameTypeEnum.BattleBox);
        for (var game : FormalScheduleRegistry.supportedGames()) {
            assertTrue(manager.supportsFormalEvent(game), game.name());
            assertFalse(manager.isFormalEventRunning(game), game.name());
            assertFalse(manager.hasNextRound(game), game.name());
        }
        manager.unload();
        assertNull(
                ((java.util.Map<?, ?>)
                                ink.ziip.championshipscore.support.TestObjects.field(
                                                ScheduleManager.class, "schedules")
                                        .get(manager))
                        .get(GameTypeEnum.BattleBox));
        manager.load();
        assertNotSame(
                first,
                ((java.util.Map<?, ?>)
                                ink.ziip.championshipscore.support.TestObjects.field(
                                                ScheduleManager.class, "schedules")
                                        .get(manager))
                        .get(GameTypeEnum.BattleBox));
        manager.unload();
    }
}
