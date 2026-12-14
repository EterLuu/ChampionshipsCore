package ink.ziip.championshipscore.core.database.daily;

import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.database.map.MapRegistryDao;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** A match result is the idempotency key for the player, map and personal records. */
final class DailyMatchWriter {
    private DailyMatchWriter() {}

    private static final String INSERT_RESULT =
            """
            INSERT INTO daily_match_results
            (matchId,uuid,username,game,map,teamKey,points,won,
             lineCount,completedTasks,finishedAt)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """;

    static List<DailyMatchAward> write(Connection connection, List<DailyMatchAward> awards)
            throws SQLException {
        var written = new ArrayList<DailyMatchAward>();
        var dialect = SqlDialect.detect(connection);
        record MatchMap(GameTypeEnum game, String key) {}
        var registered = new HashSet<MatchMap>();
        // A PG driver can rewrite a batch into one INSERT. Repeated players may then
        // update the same aggregate twice, which PostgreSQL rejects.
        boolean batch =
                dialect != SqlDialect.POSTGRESQL
                        || awards.stream().map(award -> award.result().uuid()).distinct().count()
                                == awards.size();
        String ignoreReplay =
                dialect.isMySqlFamily() ? "" : " ON CONFLICT (matchId,uuid) DO NOTHING";
        try (var result = connection.prepareStatement(INSERT_RESULT + ignoreReplay);
                var total = connection.prepareStatement(DailyUpsert.TOTAL.insert(dialect));
                var map = connection.prepareStatement(DailyUpsert.MAP.insert(dialect));
                var parkour = connection.prepareStatement(DailyUpsert.PARKOUR.insert(dialect))) {
            for (var award : awards) {
                bindResult(result, award.result());
                try {
                    if (result.executeUpdate() == 0) continue;
                } catch (SQLException failure) {
                    // The only unique key is (matchId, uuid). Never ignore truncation or bad data.
                    if (dialect.isMySqlFamily() && dialect.isUniqueViolation(failure)) continue;
                    throw failure;
                }
                var stat = award.mapStat();
                if (registered.add(new MatchMap(stat.game(), stat.map()))) {
                    MapRegistryDao.registerMatchMap(connection, stat.game(), stat.map());
                }
                bindTotal(total, award.result());
                queue(batch, total);
                bindMap(map, award.mapStat());
                queue(batch, map);
                for (var record : award.parkour()) {
                    bindParkour(parkour, record);
                    queue(batch, parkour);
                }
                written.add(award);
            }
            if (batch && !written.isEmpty()) {
                total.executeBatch();
                map.executeBatch();
                if (written.stream().anyMatch(entry -> !entry.parkour().isEmpty()))
                    parkour.executeBatch();
            }
            for (var award : written) {
                var stat = award.mapStat();
                DailyMapMetrics.add(
                        connection,
                        dialect,
                        stat.uuid().toString(),
                        stat.game().name(),
                        stat.map(),
                        stat.metrics());
            }
        }
        return List.copyOf(written);
    }

    private static void queue(boolean batch, PreparedStatement statement) throws SQLException {
        if (batch) statement.addBatch();
        else statement.executeUpdate();
    }

    private static void bindTotal(PreparedStatement aggregate, DailyMatchResultEntry entry)
            throws SQLException {
        aggregate.setString(1, entry.uuid().toString());
        aggregate.setString(2, entry.username());
        aggregate.setString(3, entry.game().name());
        aggregate.setLong(4, 1L);
        aggregate.setLong(5, entry.won() ? 1L : 0L);
        aggregate.setLong(6, entry.lineCount());
        aggregate.setLong(7, entry.completedTasks());
        aggregate.setLong(8, entry.completedTasks());
        aggregate.setLong(9, entry.finishedAt());
    }

    private static void bindMap(PreparedStatement statement, DailyMapStatEntry entry)
            throws SQLException {
        statement.setString(1, entry.uuid().toString());
        statement.setString(2, entry.username());
        statement.setString(3, entry.game().name());
        statement.setString(4, entry.map());
        statement.setLong(5, entry.gamesPlayed());
        statement.setLong(6, entry.wins());
        statement.setLong(7, entry.maxTasks());
        statement.setLong(8, entry.maxLines());
        statement.setLong(9, entry.maxFirstTasks());
        statement.setDouble(10, entry.maxDragonDamage());
        statement.setLong(11, entry.firstLiberate());
        statement.setLong(12, entry.firstNextGen());
        statement.setLong(13, entry.firstGateway());
        statement.setLong(14, entry.maxStars());
        statement.setLong(15, entry.finishes());
        statement.setLong(16, entry.updatedAt());
        statement.setLong(17, entry.laser().games());
        statement.setLong(18, entry.laser().kills());
        statement.setLong(19, entry.laser().enemyHits());
        statement.setLong(20, entry.laser().headHits());
        statement.setLong(21, entry.laser().sniperLives());
        statement.setLong(22, entry.laser().rifleLives());
        statement.setLong(23, entry.laser().smgLives());
        statement.setLong(24, entry.laser().machineLives());
        statement.setLong(25, entry.laser().shotgunLives());
    }

    private static void bindParkour(PreparedStatement statement, DailyPkwRecordEntry entry)
            throws SQLException {
        statement.setString(1, entry.uuid().toString());
        statement.setString(2, entry.username());
        statement.setString(3, entry.map());
        statement.setString(4, entry.recordType().name());
        statement.setDouble(5, entry.primaryValue());
        statement.setLong(6, entry.durationMs());
        statement.setString(7, entry.matchId().toString());
        statement.setLong(8, entry.achievedAt());
    }

    private static void bindResult(PreparedStatement statement, DailyMatchResultEntry entry)
            throws SQLException {
        statement.setString(1, entry.matchId().toString());
        statement.setString(2, entry.uuid().toString());
        statement.setString(3, entry.username());
        statement.setString(4, entry.game().name());
        statement.setString(5, entry.map());
        statement.setString(6, entry.teamKey());
        statement.setDouble(7, entry.points());
        statement.setBoolean(8, entry.won());
        statement.setLong(9, entry.lineCount());
        statement.setLong(10, entry.completedTasks());
        statement.setLong(11, entry.finishedAt());
    }
}
