package ink.ziip.championshipscore.core.database.daily;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyPkwRecordType;
import ink.ziip.championshipscore.core.daily.DailyRecordType;
import ink.ziip.championshipscore.core.daily.LaserShowdownStats;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAggregateEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyStatEntry;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * JDBC implementation following the same DAO boundary as player, team and rank persistence.
 *
 * <p>Schema changes must append a new version to DatabaseMigrationController.MIGRATIONS and update
 * database/schema.sql. Never modify or remove historical migrations, or execute schema changes
 * directly in this manager or a DAO.
 */
public final class DailyStatsDaoImpl implements DailyStatsDao {
    private final ConnectionSource connections;
    private final java.util.logging.Logger logger;

    public DailyStatsDaoImpl(RuntimePlugin plugin) {
        this(() -> plugin.getDatabaseManager().getConnection(), plugin.getLogger());
    }

    public DailyStatsDaoImpl(ConnectionSource connections, java.util.logging.Logger logger) {
        this.connections = connections;
        this.logger = logger;
    }

    @Override
    public @NotNull List<DailyStatEntry> getPlayerStats() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT uuid, username, game, gamesPlayed, wins, lineCount,
                                       completedTasks, maxCompletedTasks, updatedAt
                                FROM daily_player_stats
                                """);
                ResultSet result = statement.executeQuery()) {
            List<DailyStatEntry> entries = new ArrayList<>();
            while (result.next()) {
                try {
                    entries.add(
                            new DailyStatEntry(
                                    UUID.fromString(result.getString("uuid")),
                                    result.getString("username"),
                                    GameTypeEnum.valueOf(result.getString("game")),
                                    result.getLong("gamesPlayed"),
                                    result.getLong("wins"),
                                    result.getLong("lineCount"),
                                    result.getLong("completedTasks"),
                                    result.getLong("maxCompletedTasks"),
                                    result.getLong("updatedAt")));
                } catch (IllegalArgumentException exception) {
                    logFailure(
                            MessageConfig.logText("logs.database.daily-stats.get-player-stats-2"),
                            exception);
                }
            }
            return entries;
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.daily-stats.get-player-stats-1"),
                    exception);
            throw new IllegalStateException("Unable to load DAILY statistics snapshot", exception);
        }
    }

    @Override
    public @NotNull List<DailyRecordEntry> getPlayerRecords() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT uuid, username, game, map, mapRevision, rulesHash,
                                       recordType, durationMs, matchId, achievedBy, achievedAt, recordRank
                                FROM daily_player_records
                                """);
                ResultSet result = statement.executeQuery()) {
            List<DailyRecordEntry> entries = new ArrayList<>();
            while (result.next()) {
                try {
                    entries.add(readRecord(result));
                } catch (IllegalArgumentException exception) {
                    logFailure(
                            MessageConfig.logText("logs.database.daily-stats.get-player-records-2"),
                            exception);
                }
            }
            return entries;
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.daily-stats.get-player-records-1"),
                    exception);
            throw new IllegalStateException("Unable to load DAILY statistics snapshot", exception);
        }
    }

    @Override
    public @NotNull List<DailyMapStatEntry> getPlayerMapStats() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT uuid, username, game, map, gamesPlayed, wins,
                                       maxTasks, maxLines, maxFirstTasks, maxDragonDamage,
                                       firstLiberate, firstNextGen, firstGateway,
                                       maxStars, finishes, updatedAt, laserGames, laserKills, laserEnemyHits, laserHeadHits, laserSniperLives, laserRifleLives, laserSmgLives, laserMachineLives, laserShotgunLives, metricsJson
                                FROM daily_map_player_stats
                                """);
                ResultSet result = statement.executeQuery()) {
            List<DailyMapStatEntry> entries = new ArrayList<>();
            while (result.next()) {
                try {
                    entries.add(
                            new DailyMapStatEntry(
                                    UUID.fromString(result.getString("uuid")),
                                    result.getString("username"),
                                    GameTypeEnum.valueOf(result.getString("game")),
                                    result.getString("map"),
                                    result.getLong("gamesPlayed"),
                                    result.getLong("wins"),
                                    result.getLong("maxTasks"),
                                    result.getLong("maxLines"),
                                    result.getLong("maxFirstTasks"),
                                    result.getDouble("maxDragonDamage"),
                                    result.getLong("firstLiberate"),
                                    result.getLong("firstNextGen"),
                                    result.getLong("firstGateway"),
                                    result.getLong("maxStars"),
                                    result.getLong("finishes"),
                                    result.getLong("updatedAt"),
                                    new LaserShowdownStats(
                                            result.getLong("laserGames"),
                                            result.getLong("laserKills"),
                                            result.getLong("laserEnemyHits"),
                                            result.getLong("laserHeadHits"),
                                            result.getLong("laserSniperLives"),
                                            result.getLong("laserRifleLives"),
                                            result.getLong("laserSmgLives"),
                                            result.getLong("laserMachineLives"),
                                            result.getLong("laserShotgunLives")),
                                    DailyMapMetrics.read(result.getString("metricsJson"))));
                } catch (IllegalArgumentException exception) {
                    logFailure(
                            MessageConfig.logText(
                                    "logs.database.daily-stats.get-player-map-stats-2"),
                            exception);
                }
            }
            return entries;
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.daily-stats.get-player-map-stats-1"),
                    exception);
            throw new IllegalStateException("Unable to load DAILY statistics snapshot", exception);
        }
    }

    @Override
    public @NotNull List<DailyPkwRecordEntry> getPlayerPkwRecords() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT uuid, username, map, recordType, primaryValue, durationMs,
                                       matchId, achievedAt
                                FROM daily_pkw_records
                                """);
                ResultSet result = statement.executeQuery()) {
            List<DailyPkwRecordEntry> entries = new ArrayList<>();
            while (result.next()) {
                try {
                    entries.add(
                            new DailyPkwRecordEntry(
                                    UUID.fromString(result.getString("uuid")),
                                            result.getString("username"),
                                    result.getString("map"),
                                            DailyPkwRecordType.valueOf(
                                                    result.getString("recordType")),
                                    result.getDouble("primaryValue"), result.getLong("durationMs"),
                                    UUID.fromString(result.getString("matchId")),
                                            result.getLong("achievedAt")));
                } catch (IllegalArgumentException exception) {
                    logFailure(
                            MessageConfig.logText(
                                    "logs.database.daily-stats.get-player-pkw-records-2"),
                            exception);
                }
            }
            return entries;
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.daily-stats.get-player-pkw-records-1"),
                    exception);
            throw new IllegalStateException("Unable to load DAILY statistics snapshot", exception);
        }
    }

    @Override
    public @NotNull List<DailyMatchAggregateEntry> getMatchResultMapAggregates() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT uuid, game, map, COUNT(*) AS gamesPlayed,
                                       COALESCE(SUM(CASE WHEN won THEN 1 ELSE 0 END), 0) AS wins,
                                       MAX(lineCount) AS maxLines, MAX(completedTasks) AS maxCompletedTasks
                                FROM daily_match_results
                                GROUP BY uuid, game, map
                                """);
                ResultSet result = statement.executeQuery()) {
            List<DailyMatchAggregateEntry> entries = new ArrayList<>();
            while (result.next()) {
                try {
                    entries.add(
                            new DailyMatchAggregateEntry(
                                    UUID.fromString(result.getString("uuid")),
                                    GameTypeEnum.valueOf(result.getString("game")),
                                    result.getString("map"),
                                    result.getLong("gamesPlayed"),
                                    result.getLong("wins"),
                                    result.getLong("maxLines"),
                                    result.getLong("maxCompletedTasks")));
                } catch (IllegalArgumentException exception) {
                    logFailure(
                            MessageConfig.logText(
                                    "logs.database.daily-stats.get-match-result-map-aggregates-2"),
                            exception);
                }
            }
            return entries;
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.logText(
                            "logs.database.daily-stats.get-match-result-map-aggregates-1"),
                    exception);
            throw new IllegalStateException("Unable to load DAILY statistics snapshot", exception);
        }
    }

    @Override
    public List<DailyMatchAward> saveMatch(@NotNull List<DailyMatchAward> awards) {
        if (awards.isEmpty()) return List.of();
        return write(
                MessageConfig.logText("logs.database.daily-stats.save-match-1"),
                connection -> DailyMatchWriter.write(connection, awards));
    }

    @FunctionalInterface
    private interface Change<T> {
        T apply(Connection connection) throws SQLException;
    }

    /**
     * Both writes are keyed by match. A lost acknowledgement can safely retry on a fresh
     * connection.
     */
    private <T> T write(String operation, Change<T> change) {
        try {
            return transaction(change);
        } catch (SQLException first) {
            if (!(first instanceof java.sql.SQLTransientException)
                    && !(first instanceof java.sql.SQLRecoverableException)
                    && !(first.getSQLState() != null && first.getSQLState().startsWith("08"))) {
                throw new IllegalStateException(operation, first);
            }
            try {
                return transaction(change);
            } catch (SQLException second) {
                if (first != second) second.addSuppressed(first);
                throw new IllegalStateException(operation, second);
            }
        }
    }

    private <T> T transaction(Change<T> change) throws SQLException {
        try (var connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                T result = change.apply(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException error) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    error.addSuppressed(rollback);
                }
                throw error;
            }
        }
    }

    @Override
    public void saveRecords(@NotNull List<DailyRecordEntry> records) {
        if (records.isEmpty()) return;
        write(
                MessageConfig.logText("logs.database.daily-stats.save-records-1"),
                connection -> {
                    try (PreparedStatement select =
                                    connection.prepareStatement(
                                            """
                                            SELECT uuid, username, game, map, mapRevision, rulesHash,
                                                   recordType, durationMs, matchId, achievedBy, achievedAt, recordRank
                                            FROM daily_player_records
                                            WHERE uuid=? AND game=? AND map=? AND mapRevision=? AND rulesHash=?
                                              AND recordType=?
                                            """
                                                    + SqlDialect.detect(connection).forUpdate());
                            PreparedStatement delete =
                                    connection.prepareStatement(
                                            """
                                            DELETE FROM daily_player_records
                                            WHERE uuid=? AND game=? AND map=? AND mapRevision=? AND rulesHash=?
                                              AND recordType=?
                                            """);
                            PreparedStatement insert =
                                    connection.prepareStatement(
                                            """
                                            INSERT INTO daily_player_records
                                            (uuid,username,game,map,mapRevision,rulesHash,recordType,durationMs,
                                             matchId,achievedBy,achievedAt,recordRank)
                                            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                                            """)) {
                        for (DailyRecordEntry candidate : records) {
                            List<DailyRecordEntry> attempts = new ArrayList<>();
                            bindRecordIdentity(select, candidate);
                            try (ResultSet result = select.executeQuery()) {
                                while (result.next()) attempts.add(readRecord(result));
                            }
                            attempts.add(candidate);

                            bindRecordIdentity(delete, candidate);
                            delete.executeUpdate();
                            for (DailyRecordEntry entry : DailyRecordEntry.podium(attempts)) {
                                bindRecord(insert, entry);
                                insert.executeUpdate();
                            }
                        }
                        return null;
                    }
                });
    }

    private static void bindRecordIdentity(PreparedStatement statement, DailyRecordEntry entry)
            throws SQLException {
        statement.setString(1, entry.uuid().toString());
        statement.setString(2, entry.game().name());
        statement.setString(3, entry.map());
        statement.setString(4, entry.mapRevision());
        statement.setString(5, entry.rulesHash());
        statement.setString(6, entry.recordType().name());
    }

    private static void bindRecord(PreparedStatement statement, DailyRecordEntry entry)
            throws SQLException {
        statement.setString(1, entry.uuid().toString());
        statement.setString(2, entry.username());
        statement.setString(3, entry.game().name());
        statement.setString(4, entry.map());
        statement.setString(5, entry.mapRevision());
        statement.setString(6, entry.rulesHash());
        statement.setString(7, entry.recordType().name());
        statement.setLong(8, entry.durationMs());
        statement.setString(9, entry.matchId().toString());
        statement.setString(10, entry.achievedBy() == null ? null : entry.achievedBy().toString());
        statement.setLong(11, entry.achievedAt());
        statement.setInt(12, entry.recordRank());
    }

    private static DailyRecordEntry readRecord(ResultSet result) throws SQLException {
        String achievedBy = result.getString("achievedBy");
        return new DailyRecordEntry(
                UUID.fromString(result.getString("uuid")),
                result.getString("username"),
                GameTypeEnum.valueOf(result.getString("game")),
                result.getString("map"),
                result.getString("mapRevision"),
                result.getString("rulesHash"),
                DailyRecordType.valueOf(result.getString("recordType")),
                result.getLong("durationMs"),
                UUID.fromString(result.getString("matchId")),
                achievedBy == null ? null : UUID.fromString(achievedBy),
                result.getLong("achievedAt"),
                result.getInt("recordRank"));
    }

    private void logFailure(String operation, Throwable exception) {
        logger.log(
                Level.SEVERE,
                LogText.formatModuleLog(
                        "Database",
                        MessageConfig.logText("logs.database.daily-stats.log-failure-1"),
                        MessageConfig.logText(
                                "logs.database.daily-stats.log-failure-2", operation)),
                exception);
    }
}
