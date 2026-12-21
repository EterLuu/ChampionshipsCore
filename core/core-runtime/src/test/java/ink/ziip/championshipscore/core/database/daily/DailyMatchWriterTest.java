package ink.ziip.championshipscore.core.database.daily;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.entry.*;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyStatEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyPkwRecordType;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

@EnabledIfSystemProperty(named = "test.mariadb.scoring.uri", matches = ".+")
class DailyMatchWriterTest {
    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                System.getProperty("test.mariadb.scoring.uri"),
                System.getenv("CC_TEST_DB_USER"),
                System.getenv("CC_TEST_DB_PASSWORD"));
    }

    @Test
    void failureInLastTableRollsBackTheWholeMatchAndReplaysOnlyNewPlayers() throws Exception {
        String schema = "ccrun_" + UUID.randomUUID().toString().replace("-", "");
        try (var admin = connect();
                var sql = admin.createStatement()) {
            sql.execute("CREATE DATABASE " + schema);
            try {
                admin.setCatalog(schema);
                assertEquals(schema, admin.getCatalog());
                try (var resource = getClass().getResourceAsStream("/database/schema.sql")) {
                    assertNotNull(resource);
                    for (String statement :
                            new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                                    .split(";")) {
                        if (!statement.isBlank()) sql.execute(statement);
                    }
                }
                ConnectionSource connections =
                        () -> {
                            var connection = connect();
                            connection.setCatalog(schema);
                            return connection;
                        };
                var dao = new DailyStatsDaoImpl(connections, Logger.getAnonymousLogger());
                var match = UUID.randomUUID();
                var first = award(match, UUID.randomUUID(), "PlayerA", 14);
                var second = award(match, UUID.randomUUID(), "PlayerB", 21);
                var batch = List.of(first, second);
                sql.execute(
                        "ALTER TABLE daily_pkw_records ADD CONSTRAINT simulate_failure CHECK"
                                + " (primaryValue < 20)");
                var error = assertThrows(IllegalStateException.class, () -> dao.saveMatch(batch));
                assertInstanceOf(SQLException.class, error.getCause());
                assertTrue(
                        error.getCause().getMessage().contains("simulate_failure"),
                        error.toString());
                assertTrue(dao.getPlayerStats().isEmpty());
                assertTrue(dao.getMatchResultMapAggregates().isEmpty());
                assertTrue(dao.getPlayerMapStats().isEmpty());
                assertTrue(dao.getPlayerPkwRecords().isEmpty());

                sql.execute("ALTER TABLE daily_pkw_records DROP CONSTRAINT simulate_failure");
                assertEquals(batch, dao.saveMatch(batch));
                assertEquals(List.of(), dao.saveMatch(batch));
                var third = award(match, UUID.randomUUID(), "PlayerC", 10);
                assertEquals(List.of(third), dao.saveMatch(List.of(first, third)));
                assertEquals(3, dao.getPlayerStats().size());
                assertEquals(3, dao.getPlayerMapStats().size());
                assertEquals(3, dao.getPlayerPkwRecords().size());
                assertEquals(3, dao.getMatchResultMapAggregates().size());
                assertTrue(
                        dao.getPlayerStats().stream()
                                .allMatch(row -> row.gamesPlayed() == 1 && row.wins() == 1));
                assertTrue(
                        dao.getPlayerMapStats().stream()
                                .allMatch(
                                        row ->
                                                row.gamesPlayed() == 1
                                                        && row.wins() == 1
                                                        && row.finishes() == 1));
                var next = award(UUID.randomUUID(), first.result().uuid(), "PlayerA", 15);
                assertEquals(List.of(next), dao.saveMatch(List.of(next)));
                assertEquals(
                        4,
                        dao.getPlayerMapStats().stream()
                                .mapToLong(DailyMapStatEntry::gamesPlayed)
                                .sum());
                assertTrue(dao.getPlayerPkwRecords().contains(next.parkour().getFirst()));

                var connectionsUsed = new java.util.concurrent.atomic.AtomicInteger();
                var uncertain =
                        new DailyStatsDaoImpl(
                                () -> {
                                    var connection = connections.open();
                                    if (connectionsUsed.incrementAndGet() > 1) return connection;
                                    return ink.ziip.championshipscore.support.TestObjects.proxy(
                                            Connection.class,
                                            (self, method, args) -> {
                                                try {
                                                    Object result = method.invoke(connection, args);
                                                    if (method.getName().equals("commit"))
                                                        throw new SQLTransientConnectionException(
                                                                "lost commit response", "08006");
                                                    return result;
                                                } catch (
                                                        java.lang.reflect.InvocationTargetException
                                                                wrapped) {
                                                    throw wrapped.getCause();
                                                }
                                            });
                                },
                                Logger.getAnonymousLogger());
                var another = award(UUID.randomUUID(), first.result().uuid(), "PlayerA", 19);
                assertTrue(uncertain.saveMatch(List.of(another)).isEmpty());
                assertEquals(2, connectionsUsed.get());
                assertEquals(
                        5,
                        dao.getPlayerMapStats().stream()
                                .mapToLong(DailyMapStatEntry::gamesPlayed)
                                .sum());
                assertEquals(
                        5,
                        dao.getPlayerStats().stream().mapToLong(DailyStatEntry::gamesPlayed).sum());
                assertTrue(dao.getPlayerPkwRecords().contains(another.parkour().getFirst()));
            } finally {
                sql.execute("DROP DATABASE " + schema);
            }
        }
    }

    private static DailyMatchAward award(UUID match, UUID player, String name, long stars) {
        var game = GameTypeEnum.ParkourWarrior;
        var result =
                new DailyMatchResultEntry(
                        match, player, name, game, "test", "blue", 200, true, 0, 0, 4000);
        var delta =
                new DailyMapStatEntry(
                        player, name, game, "test", 1, 1, 0, 0, 0, 0, 0, 0, 0, stars, 1, 4000);
        var record =
                new DailyPkwRecordEntry(
                        player,
                        name,
                        "test",
                        DailyPkwRecordType.STARS_TIME,
                        stars,
                        1400,
                        match,
                        4000);
        return new DailyMatchAward(result, delta, List.of(record));
    }
}
