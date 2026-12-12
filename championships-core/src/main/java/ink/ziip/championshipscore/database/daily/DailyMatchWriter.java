package ink.ziip.championshipscore.database.daily;

import ink.ziip.championshipscore.api.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.api.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.api.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.api.daily.entry.DailyPkwRecordEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** A match result is the idempotency key for the player, map and personal records. */
final class DailyMatchWriter {
    private DailyMatchWriter() {}

    private static final String INSERT_RESULT =
            """
            INSERT INTO `daily_match_results`
            (`matchId`,`uuid`,`username`,`game`,`map`,`teamKey`,`points`,`won`,
             `lineCount`,`completedTasks`,`finishedAt`)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """;
    private static final String UPDATE_TOTAL =
            """
            INSERT INTO `daily_player_stats`
            (`uuid`,`username`,`game`,`gamesPlayed`,`wins`,`lineCount`,
             `completedTasks`,`maxCompletedTasks`,`updatedAt`)
            VALUES (?,?,?,1,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE `username`=VALUES(`username`),
            `gamesPlayed`=`gamesPlayed`+1, `wins`=`wins`+VALUES(`wins`),
            `lineCount`=`lineCount`+VALUES(`lineCount`),
            `completedTasks`=`completedTasks`+VALUES(`completedTasks`),
            `maxCompletedTasks`=GREATEST(`maxCompletedTasks`,VALUES(`maxCompletedTasks`)),
            `updatedAt`=VALUES(`updatedAt`)
            """;
    private static final String UPDATE_MAP =
            """
            INSERT INTO `daily_map_player_stats`
            (`uuid`,`username`,`game`,`map`,`gamesPlayed`,`wins`,`maxTasks`,`maxLines`,
             `maxFirstTasks`,`maxDragonDamage`,`firstLiberate`,`firstNextGen`,`firstGateway`,
             `maxStars`,`finishes`,`updatedAt`,`laserGames`,`laserKills`,`laserEnemyHits`,`laserHeadHits`,`laserSniperLives`,`laserRifleLives`,`laserSmgLives`,`laserMachineLives`,`laserShotgunLives`)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE `username`=VALUES(`username`),
            `gamesPlayed`=`gamesPlayed`+VALUES(`gamesPlayed`),
            `wins`=`wins`+VALUES(`wins`),
            `maxTasks`=GREATEST(`maxTasks`,VALUES(`maxTasks`)),
            `maxLines`=GREATEST(`maxLines`,VALUES(`maxLines`)),
            `maxFirstTasks`=GREATEST(`maxFirstTasks`,VALUES(`maxFirstTasks`)),
            `maxDragonDamage`=GREATEST(`maxDragonDamage`,VALUES(`maxDragonDamage`)),
            `firstLiberate`=`firstLiberate`+VALUES(`firstLiberate`),
            `firstNextGen`=`firstNextGen`+VALUES(`firstNextGen`),
            `firstGateway`=`firstGateway`+VALUES(`firstGateway`),
            `maxStars`=GREATEST(`maxStars`,VALUES(`maxStars`)),
            `finishes`=`finishes`+VALUES(`finishes`),
            `laserGames`=`laserGames`+VALUES(`laserGames`),
            `laserKills`=`laserKills`+VALUES(`laserKills`),
            `laserEnemyHits`=`laserEnemyHits`+VALUES(`laserEnemyHits`),
            `laserHeadHits`=`laserHeadHits`+VALUES(`laserHeadHits`),
            `laserSniperLives`=`laserSniperLives`+VALUES(`laserSniperLives`),
            `laserRifleLives`=`laserRifleLives`+VALUES(`laserRifleLives`),
            `laserSmgLives`=`laserSmgLives`+VALUES(`laserSmgLives`),
            `laserMachineLives`=`laserMachineLives`+VALUES(`laserMachineLives`),
            `laserShotgunLives`=`laserShotgunLives`+VALUES(`laserShotgunLives`),
            `updatedAt`=VALUES(`updatedAt`)
            """;
    private static final String UPDATE_PARKOUR =
            """
            INSERT INTO `daily_pkw_records`
            (`uuid`,`username`,`map`,`recordType`,`primaryValue`,`durationMs`,`matchId`,`achievedAt`)
            VALUES (?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE
            `username`=IF(VALUES(`primaryValue`)>`primaryValue`
                OR (VALUES(`primaryValue`)=`primaryValue` AND VALUES(`durationMs`)<`durationMs`),
                VALUES(`username`),`username`),
            `matchId`=IF(VALUES(`primaryValue`)>`primaryValue`
                OR (VALUES(`primaryValue`)=`primaryValue` AND VALUES(`durationMs`)<`durationMs`),
                VALUES(`matchId`),`matchId`),
            `achievedAt`=IF(VALUES(`primaryValue`)>`primaryValue`
                OR (VALUES(`primaryValue`)=`primaryValue` AND VALUES(`durationMs`)<`durationMs`),
                VALUES(`achievedAt`),`achievedAt`)
            ,`durationMs`=IF(VALUES(`primaryValue`)>`primaryValue`
                OR (VALUES(`primaryValue`)=`primaryValue` AND VALUES(`durationMs`)<`durationMs`),
                VALUES(`durationMs`),`durationMs`)
            ,`primaryValue`=IF(VALUES(`primaryValue`)>`primaryValue`
                OR (VALUES(`primaryValue`)=`primaryValue` AND VALUES(`durationMs`)<`durationMs`),
                VALUES(`primaryValue`),`primaryValue`)
            """;

    static List<DailyMatchAward> write(Connection connection, List<DailyMatchAward> awards)
            throws SQLException {
        var written = new ArrayList<DailyMatchAward>();
        try (var result = connection.prepareStatement(INSERT_RESULT);
                var total = connection.prepareStatement(UPDATE_TOTAL);
                var map = connection.prepareStatement(UPDATE_MAP);
                var parkour = connection.prepareStatement(UPDATE_PARKOUR)) {
            for (var award : awards) {
                bindResult(result, award.result());
                try {
                    result.executeUpdate();
                } catch (SQLException failure) {
                    // The only unique key is (matchId, uuid). Never ignore truncation or bad data.
                    if (failure.getErrorCode() == 1062 && "23000".equals(failure.getSQLState()))
                        continue;
                    throw failure;
                }
                bindTotal(total, award.result());
                total.addBatch();
                bindMap(map, award.mapStat());
                map.addBatch();
                for (var record : award.parkour()) {
                    bindParkour(parkour, record);
                    parkour.addBatch();
                }
                written.add(award);
            }
            if (!written.isEmpty()) {
                total.executeBatch();
                map.executeBatch();
                if (written.stream().anyMatch(entry -> !entry.parkour().isEmpty()))
                    parkour.executeBatch();
            }
        }
        return List.copyOf(written);
    }

    private static void bindTotal(PreparedStatement aggregate, DailyMatchResultEntry entry)
            throws SQLException {
        aggregate.setString(1, entry.uuid().toString());
        aggregate.setString(2, entry.username());
        aggregate.setString(3, entry.game().name());
        aggregate.setLong(4, entry.won() ? 1L : 0L);
        aggregate.setLong(5, entry.lineCount());
        aggregate.setLong(6, entry.completedTasks());
        aggregate.setLong(7, entry.completedTasks());
        aggregate.setLong(8, entry.finishedAt());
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
