package ink.ziip.championshipscore.core.database.map;

import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.database.daily.DailyMapMetrics;
import ink.ziip.championshipscore.core.database.daily.DailyUpsert;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** Migrates every first-party database column which stores a map/area identity. */
public final class MapRecordRenameMigration {
    private MapRecordRenameMigration() {}

    public record Counts(
            int playerPoints,
            int dailyResults,
            int dailyRecords,
            int dailyMapStats,
            int dailyPkwRecords) {
        public int total() {
            return playerPoints + dailyResults + dailyRecords + dailyMapStats + dailyPkwRecords;
        }
    }

    public static @NotNull Counts migrate(
            @NotNull Connection connection,
            @NotNull GameTypeEnum game,
            @NotNull String oldRegistration,
            @NotNull String newRegistration,
            @NotNull String oldDisplayName,
            @NotNull String newDisplayName)
            throws SQLException {

        if (oldRegistration.equalsIgnoreCase(newRegistration))
            throw new IllegalArgumentException("Rename requires distinct map keys");
        var dialect = SqlDialect.detect(connection);
        String gameName = game.name();
        int points =
                update(
                        connection,
                        dialect.identifiers(
                                "UPDATE `player_points` SET `area`=? WHERE `game`=? AND `area`=?"),
                        newDisplayName,
                        gameName,
                        oldDisplayName);
        int results =
                update(
                        connection,
                        dialect.identifiers(
                                "UPDATE `daily_match_results` SET `map`=? WHERE `game`=? AND"
                                        + " `map`=?"),
                        newRegistration,
                        gameName,
                        oldRegistration);

        // A previously deleted map may have left records under the destination key.
        update(
                connection,
                DailyUpsert.RECORD.rename(dialect),
                newRegistration,
                gameName,
                oldRegistration);
        int records =
                update(
                        connection,
                        dialect.identifiers(
                                "DELETE FROM `daily_player_records` WHERE `game`=? AND `map`=?"),
                        gameName,
                        oldRegistration);
        update(
                connection,
                DailyUpsert.MAP.rename(dialect),
                newRegistration,
                gameName,
                oldRegistration);
        DailyMapMetrics.mergeOnRename(
                connection, dialect, gameName, oldRegistration, newRegistration);
        int mapStats =
                update(
                        connection,
                        dialect.identifiers(
                                "DELETE FROM `daily_map_player_stats` WHERE `game`=? AND `map`=?"),
                        gameName,
                        oldRegistration);
        int pkwRecords = 0;
        if (game == GameTypeEnum.ParkourWarrior) {
            update(
                    connection,
                    DailyUpsert.PARKOUR.rename(dialect),
                    newRegistration,
                    oldRegistration);
            pkwRecords =
                    update(
                            connection,
                            dialect.identifiers("DELETE FROM `daily_pkw_records` WHERE `map`=?"),
                            oldRegistration);
        }
        MapRegistryDao.rename(connection, game, oldRegistration, newRegistration, newDisplayName);
        return new Counts(points, results, records, mapStats, pkwRecords);
    }

    private static int update(Connection connection, String sql, String... values)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++)
                statement.setString(index + 1, values[index]);
            return statement.executeUpdate();
        }
    }
}
