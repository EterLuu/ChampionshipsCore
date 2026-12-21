package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.DailySessionFixture;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyMetric;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDao;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserScoreFixture;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserShowdownSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@ExtendWith(ConfigurationStateExtension.class)
class LaserDailyStatsTest {
    /** LaserShowdown results, idempotent persistence and its combat rate boards. */
    @Nested
    class LaserShowdownMatches {
        @Test
        void unequalTeamsWinByKillsAndPersistIdempotentResultsAndRateBoards() throws Exception {
            UUID solo = UUID.randomUUID();
            Set<UUID> opponents = Set.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            var winner = new TestTeam(1, Set.of(solo));
            var loser = new TestTeam(2, opponents);
            var area =
                    ink.ziip.championshipscore.core.game.instance.InstanceFixture.isolated(
                            LaserShowdownSession.class);
            LaserScoreFixture.seed(area, Map.of(winner, 10, loser, 9));
            var plugin = allocate(ChampionshipsCore.class);
            set(plugin, "playerManager", allocate(TestPlayerNames.class));
            var manager = new DailyStatsManager(plugin);
            var writes = new AtomicInteger();
            var saved = new AtomicReference<List<DailyMatchResultEntry>>();
            var mapRows = new CopyOnWriteArrayList<DailyMapStatEntry>();
            LaserScoreFixture.recordActivity(area, solo);
            set(
                    manager,
                    "statsDao",
                    Proxy.newProxyInstance(
                            DailyStatsDao.class.getClassLoader(),
                            new Class<?>[] {DailyStatsDao.class},
                            (p, method, args) -> {
                                if (method.getName().equals("saveMatch")) {
                                    writes.incrementAndGet();
                                    var awards = (List<DailyMatchAward>) args[0];
                                    saved.set(
                                            awards.stream().map(DailyMatchAward::result).toList());
                                    mapRows.addAll(
                                            awards.stream().map(DailyMatchAward::mapStat).toList());
                                    return awards;
                                }
                                if (method.getName().startsWith("save")) return true;
                                if (method.getName().equals("getPlayerMapStats")) {
                                    Map<UUID, DailyMapStatEntry> merged = new HashMap<>();
                                    for (DailyMapStatEntry row : mapRows)
                                        merged.merge(
                                                row.uuid(),
                                                row,
                                                (a, b) ->
                                                        new DailyMapStatEntry(
                                                                a.uuid(),
                                                                a.username(),
                                                                a.game(),
                                                                a.map(),
                                                                a.gamesPlayed() + b.gamesPlayed(),
                                                                a.wins() + b.wins(),
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                0,
                                                                1,
                                                                a.laser().merge(b.laser())));
                                    return List.copyOf(merged.values());
                                }
                                return List.of();
                            }));
            manager.load();
            Set<UUID> players = new HashSet<>(opponents);
            players.add(solo);
            Map<UUID, Double> points = new HashMap<>();
            points.put(solo, 100D);
            opponents.forEach(id -> points.put(id, 150D));
            try {
                for (int match = 0; match < 5; match++) {
                    var session =
                            new DailySession(
                                    UUID.randomUUID(),
                                    GameTypeEnum.LaserShowdown,
                                    "arena",
                                    area.slot(),
                                    List.of(winner, loser),
                                    players,
                                    1L);
                    DailySessionFixture.recordMatch(manager, session, points);
                    DailySessionFixture.recordMatch(manager, session, points);
                    manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
                    assertEquals(
                            match + 1,
                            manager.snapshot().stat(solo, GameTypeEnum.LaserShowdown).wins());
                    for (UUID opponent : opponents)
                        assertEquals(
                                0,
                                manager.snapshot()
                                        .stat(opponent, GameTypeEnum.LaserShowdown)
                                        .wins());
                }
                CountDownLatch drained = new CountDownLatch(1);
                manager.afterPendingWrites().thenRun(drained::countDown);
                assertTrue(drained.await(3, TimeUnit.SECONDS));
                assertEquals(5, writes.get());
                assertEquals(4, saved.get().size());
                assertTrue(
                        saved.get().stream()
                                .filter(row -> row.uuid().equals(solo))
                                .allMatch(row -> row.won() && row.points() == 100D));
                assertTrue(
                        saved.get().stream()
                                .filter(row -> opponents.contains(row.uuid()))
                                .allMatch(row -> !row.won() && row.points() == 150D));
                assertEquals(
                        5D,
                        manager.snapshot()
                                .metricValue(solo, "arena", DailyMetric.LASERSHOWDOWN_WINS));
                assertEquals(
                        10D,
                        manager.snapshot()
                                .metricValue(solo, null, DailyMetric.LASERSHOWDOWN_AVERAGE_KILLS));
                assertEquals(
                        60D,
                        manager.snapshot()
                                .metricValue(
                                        solo, "arena", DailyMetric.LASERSHOWDOWN_HEADSHOT_RATE));
                assertEquals(
                        (double) LaserGun.MACHINE.ordinal(),
                        manager.snapshot()
                                .metricValue(solo, null, DailyMetric.LASERSHOWDOWN_FAVORITE_GUN));
                assertTrue(
                        manager.snapshot()
                                .leaderboard(DailyMetric.LASERSHOWDOWN_FAVORITE_GUN.boardId(null))
                                .isEmpty());
                assertTrue(
                        Double.isNaN(
                                manager.snapshot()
                                        .metricValue(
                                                opponents.iterator().next(),
                                                "arena",
                                                DailyMetric.LASERSHOWDOWN_HEADSHOT_RATE)));
                assertEquals(
                        solo,
                        manager.snapshot()
                                .leaderboard(DailyMetric.LASERSHOWDOWN_WINS.boardId(null))
                                .getFirst()
                                .player());
                assertEquals(
                        50L,
                        manager.snapshot()
                                .mapStat(solo, GameTypeEnum.LaserShowdown, "arena")
                                .laser()
                                .kills());
                manager.reloadFromDatabase().toCompletableFuture().get(3, TimeUnit.SECONDS);
                assertEquals(
                        10D,
                        manager.snapshot()
                                .metricValue(solo, null, DailyMetric.LASERSHOWDOWN_AVERAGE_KILLS));
                assertEquals(
                        60D,
                        manager.snapshot()
                                .metricValue(solo, null, DailyMetric.LASERSHOWDOWN_HEADSHOT_RATE));
                assertEquals(
                        (double) LaserGun.MACHINE.ordinal(),
                        manager.snapshot()
                                .metricValue(solo, null, DailyMetric.LASERSHOWDOWN_FAVORITE_GUN));
                var previous = manager.snapshot();
                mapRows.replaceAll(
                        row ->
                                new DailyMapStatEntry(
                                        row.uuid(),
                                        row.username(),
                                        row.game(),
                                        "renamed",
                                        row.gamesPlayed(),
                                        row.wins(),
                                        0,
                                        0,
                                        0,
                                        0,
                                        0,
                                        0,
                                        0,
                                        0,
                                        0,
                                        1,
                                        row.laser()));
                manager.reloadFromDatabase().toCompletableFuture().get(3, TimeUnit.SECONDS);
                assertEquals(
                        50L,
                        previous.mapStat(solo, GameTypeEnum.LaserShowdown, "arena")
                                .laser()
                                .kills());
                assertEquals(
                        0L,
                        manager.snapshot()
                                .mapStat(solo, GameTypeEnum.LaserShowdown, "arena")
                                .laser()
                                .kills());
                assertEquals(
                        50L,
                        manager.snapshot()
                                .mapStat(solo, GameTypeEnum.LaserShowdown, "renamed")
                                .laser()
                                .kills());
                LaserScoreFixture.seed(area, Map.of(winner, 10, loser, 10));
                DailySessionFixture.recordMatch(
                        manager,
                        new DailySession(
                                UUID.randomUUID(),
                                GameTypeEnum.LaserShowdown,
                                "arena",
                                area.slot(),
                                List.of(winner, loser),
                                players,
                                1L),
                        points);
                manager.afterPendingWrites().toCompletableFuture().get(3, TimeUnit.SECONDS);
                assertEquals(1, manager.snapshot().stat(solo, GameTypeEnum.LaserShowdown).wins());
                for (UUID opponent : opponents)
                    assertEquals(
                            1,
                            manager.snapshot().stat(opponent, GameTypeEnum.LaserShowdown).wins());
            } finally {
                manager.unload();
            }
        }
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
