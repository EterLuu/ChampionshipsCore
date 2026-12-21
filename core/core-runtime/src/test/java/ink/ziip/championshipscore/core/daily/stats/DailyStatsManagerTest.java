package ink.ziip.championshipscore.core.daily.stats;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.entry.DailyStatEntry;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDao;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

@ExtendWith(ConfigurationStateExtension.class)
class DailyStatsManagerTest {
    private static final UUID PLAYER = UUID.randomUUID();

    /** Database reload publication and shutdown cancellation. */
    @Nested
    class Lifecycle {
        @Test
        void failedReloadPreservesPreviouslyPublishedCache() throws Exception {
            AtomicBoolean fail = new AtomicBoolean();
            DailyStatsManager manager =
                    manager(
                            () -> {
                                if (fail.get())
                                    throw new IllegalStateException("database unavailable");
                                return List.of(entry(3));
                            });
            try {
                manager.reloadFromDatabase().toCompletableFuture().get(2, TimeUnit.SECONDS);
                assertEquals(3, manager.snapshot().stat(PLAYER, GameTypeEnum.Bingo).gamesPlayed());
                fail.set(true);
                assertThrows(
                        ExecutionException.class,
                        () ->
                                manager.reloadFromDatabase()
                                        .toCompletableFuture()
                                        .get(2, TimeUnit.SECONDS));
                assertEquals(3, manager.snapshot().stat(PLAYER, GameTypeEnum.Bingo).gamesPlayed());
            } finally {
                manager.unload();
            }
        }

        @Test
        void firstSuccessfulWriteAfterFailedReloadIncludesMissingDatabaseHistory()
                throws Exception {
            var plugin = allocate(TestPlugin.class);
            set(plugin, "playerManager", allocate(TestPlayerNames.class));
            var game = GameTypeEnum.ParkourWarrior;
            var area = allocate(TestArena.class);
            var team = new TestTeam(1, Set.of(PLAYER));
            var rows = new AtomicInteger(2);
            var dao =
                    ink.ziip.championshipscore.support.TestObjects.proxy(
                            DailyStatsDao.class,
                            (self, method, args) ->
                                    switch (method.getName()) {
                                        case "getPlayerStats" -> {
                                            if (rows.get() < 0)
                                                throw new IllegalStateException("unavailable");
                                            yield List.of(
                                                    new DailyStatEntry(
                                                            PLAYER,
                                                            "Runner",
                                                            game,
                                                            rows.get(),
                                                            0,
                                                            0,
                                                            0,
                                                            0,
                                                            1));
                                        }
                                        case "saveMatch" -> {
                                            rows.incrementAndGet();
                                            yield args[0];
                                        }
                                        default -> List.of();
                                    });
            var manager = new DailyStatsManager(plugin, dao);
            manager.load();
            try {
                manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
                assertEquals(2, manager.snapshot().stat(PLAYER, game).gamesPlayed());
                rows.set(-1);
                assertThrows(
                        ExecutionException.class,
                        () ->
                                manager.reloadFromDatabase()
                                        .toCompletableFuture()
                                        .get(3, TimeUnit.SECONDS));
                assertEquals(2, manager.snapshot().stat(PLAYER, game).gamesPlayed());
                rows.set(5);
                var session =
                        new DailySession(
                                UUID.randomUUID(),
                                game,
                                "map",
                                area,
                                List.of(team),
                                Set.of(PLAYER),
                                1L);
                manager.recordMatch(session, Map.of());
                manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
                assertEquals(6, manager.snapshot().stat(PLAYER, game).gamesPlayed());
            } finally {
                manager.unload();
            }
        }

        @Test
        void stoppedQueryCannotRepopulateCachesOrCompleteQueuedReloadSuccessfully()
                throws Exception {
            CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
            var queryThread = new AtomicReference<Thread>();
            DailyStatsManager manager =
                    manager(
                            () -> {
                                queryThread.set(Thread.currentThread());
                                entered.countDown();
                                boolean done = false;
                                while (!done) {
                                    try {
                                        release.await();
                                        done = true;
                                    } catch (InterruptedException ignored) {
                                        /* JDBC may ignore interruption. */
                                    }
                                }
                                return List.of(entry(9));
                            });
            try {
                var old = manager.reloadFromDatabase().toCompletableFuture();
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var waiting = manager.reloadFromDatabase().toCompletableFuture();
                manager.unload();
                assertTrue(old.isCancelled());
                assertTrue(waiting.isCancelled());
                release.countDown();
                queryThread.get().join(2000);
                assertFalse(queryThread.get().isAlive());
                assertEquals(0, manager.snapshot().stat(PLAYER, GameTypeEnum.Bingo).gamesPlayed());
                assertTrue(
                        manager.reloadFromDatabase()
                                .toCompletableFuture()
                                .isCompletedExceptionally());
            } finally {
                release.countDown();
                manager.unload();
            }
        }
    }

    @Test
    void blockedMatchPublishesTotalsAndLeaderboardsTogetherOnlyAfterCommit() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "playerManager", allocate(TestPlayerNames.class));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var area = allocate(TestArena.class);
        var team = new TestTeam(1, Set.of(PLAYER));
        var game = GameTypeEnum.ParkourWarrior;
        var session =
                new DailySession(
                        UUID.randomUUID(), game, "map", area, List.of(team), Set.of(PLAYER), 1L);
        session.progress().player(PLAYER).parkour(15, true, 1200);
        var dao =
                ink.ziip.championshipscore.support.TestObjects.proxy(
                        DailyStatsDao.class,
                        (self, method, args) -> {
                            if (method.getName().equals("saveMatch")) {
                                entered.countDown();
                                if (!release.await(5, TimeUnit.SECONDS))
                                    throw new IllegalStateException("not released");
                                return args[0];
                            }
                            return List.of();
                        });
        var manager = new DailyStatsManager(plugin, dao);
        manager.load();
        try {
            manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
            var before = manager.snapshot();
            var points = new HashMap<>(Map.of(PLAYER, 44D));
            manager.recordMatch(session, points);
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            points.clear();
            session.removePlayers(Set.of(PLAYER));
            assertSame(before, manager.snapshot());
            assertEquals(0, before.stat(PLAYER, null).gamesPlayed());
            assertTrue(before.leaderboard("wins").isEmpty());
            release.countDown();
            manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
            var current = manager.snapshot();
            assertNotSame(before, current);
            assertEquals(1, current.stat(PLAYER, null).gamesPlayed());
            assertEquals(
                    44D,
                    current.leaderboard(DailyMetric.PKW_POINTS_TIME, "map").getFirst().value());
            assertEquals(
                    1200L,
                    current.leaderboard(DailyMetric.PKW_POINTS_TIME, "map")
                            .getFirst()
                            .tieDurationMs());
            assertEquals(1, current.leaderboard("wins").getFirst().value());
            assertTrue(before.leaderboard("wins").isEmpty());
        } finally {
            release.countDown();
            manager.unload();
        }
    }

    /** Static ranking rules for personal records. */
    @Nested
    class Records {
        @Test
        void parkourWarriorCompositeRecordsRankPrimaryValueBeforeTime() {
            var first = new DailyStatsTables.PkwRecordValue(24, 660_000);
            var faster = new DailyStatsTables.PkwRecordValue(24, 622_000);
            var lower = new DailyStatsTables.PkwRecordValue(23, 500_000);
            var higher = new DailyStatsTables.PkwRecordValue(25, 900_000);
            assertSame(faster, DailyStatsTables.PkwRecordValue.better(first, faster));
            assertSame(first, DailyStatsTables.PkwRecordValue.better(first, lower));
            assertSame(higher, DailyStatsTables.PkwRecordValue.better(first, higher));
        }
    }

    private static DailyStatsManager manager(Supplier<List<DailyStatEntry>> stats)
            throws Exception {
        var manager =
                new DailyStatsManager(
                        null,
                        (DailyStatsDao)
                                Proxy.newProxyInstance(
                                        DailyStatsDao.class.getClassLoader(),
                                        new Class<?>[] {DailyStatsDao.class},
                                        (proxy, method, args) ->
                                                method.getName().equals("getPlayerStats")
                                                        ? stats.get()
                                                        : List.of()));
        ((LifecycleTasks) field(DailyStatsManager.class, "databaseTasks").get(manager)).start();
        return manager;
    }

    private static DailyStatEntry entry(long games) {
        return new DailyStatEntry(PLAYER, "Player", GameTypeEnum.Bingo, games, 0, 0, 0, 0, 1);
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id, Set<UUID> members) {
            super(id, "team" + id, "RED", "#ff5555", members, null);
        }
    }

    private static final class TestPlayerNames extends PlayerManager {
        private TestPlayerNames() {
            super(null);
        }

        @Override
        public String getPlayerName(UUID player) {
            return "Player";
        }
    }
}
