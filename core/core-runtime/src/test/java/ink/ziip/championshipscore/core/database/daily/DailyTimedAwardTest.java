package ink.ziip.championshipscore.core.database.daily;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.entry.*;
import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.core.daily.stats.LaserShowdownStats;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;

class DailyTimedAwardTest {
    @Test
    void timedRecordFailureRollsBackCountersAndAllowsExactlyOneReplay(@TempDir Path directory)
            throws Exception {
        var path = directory.resolve("timed.db");
        var dao = DailyStatsFixture.sqlite(path);
        var match = UUID.randomUUID();
        var player = UUID.randomUUID();
        var game = GameTypeEnum.MineHunt;
        var result =
                new DailyMatchResultEntry(
                        match, player, "Runner", game, "minehunt", "runner", 0, true, 0, 0, 60000);
        var map =
                new DailyMapStatEntry(
                        player,
                        "Runner",
                        game,
                        "minehunt",
                        1,
                        1,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        60000,
                        LaserShowdownStats.EMPTY,
                        Map.of("runnerWins", 1L));
        var time =
                new DailyRecordEntry(
                        player,
                        "Runner",
                        game,
                        "minehunt",
                        "2",
                        "daily-v1",
                        DailyRecordType.MINEHUNT_FASTEST_DRAGON,
                        50000,
                        match,
                        null,
                        60000);
        var batch = List.of(new DailyMatchAward(result, map, List.of(), List.of(time)));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
                var sql = connection.createStatement()) {
            sql.execute(
                    "CREATE TRIGGER fail_record BEFORE INSERT ON daily_player_records BEGIN SELECT"
                            + " RAISE(ABORT, 'fail_record'); END");
            assertThrows(IllegalStateException.class, () -> dao.saveMatch(batch));
            assertTrue(dao.getPlayerStats().isEmpty());
            assertTrue(dao.getPlayerMapStats().isEmpty());
            assertTrue(dao.getMatchResultMapAggregates().isEmpty());
            sql.execute("DROP TRIGGER fail_record");
        }
        assertEquals(batch, dao.saveMatch(batch));
        assertTrue(dao.saveMatch(batch).isEmpty());
        assertEquals(List.of(time), dao.getPlayerRecords());
        assertEquals(List.of(map), dao.getPlayerMapStats());
    }
}
