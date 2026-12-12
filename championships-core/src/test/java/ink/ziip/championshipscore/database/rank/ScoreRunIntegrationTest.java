package ink.ziip.championshipscore.database.rank;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.database.DatabaseMigrationController;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.sql.*;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/** Only the generated private schema is migrated and cleared. */
@EnabledIfSystemProperty(named = "test.mariadb.scoring.uri", matches = ".+")
class ScoreRunIntegrationTest {
    private static final GameTypeEnum GAME = GameTypeEnum.Bingo;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                System.getProperty("test.mariadb.scoring.uri"),
                System.getenv("CC_TEST_DB_USER"),
                System.getenv("CC_TEST_DB_PASSWORD"));
    }

    @Test
    void migratesTwiceAndRejectsLateAwardsAfterUndoAndReopening() throws Exception {
        String schema = "ccrun_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = connect();
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + schema);
            try {
                connection.setCatalog(schema);
                assertEquals(schema, connection.getCatalog());
                statement.execute(
                        "CREATE TABLE game_status(id INT AUTO_INCREMENT PRIMARY KEY, game"
                                + " VARCHAR(255) NOT NULL UNIQUE, time VARCHAR(255), `order` INT)"
                                + " ENGINE=InnoDB");
                statement.execute(
                        """
                        CREATE TABLE player_points(id INT AUTO_INCREMENT PRIMARY KEY,transactionId VARCHAR(36) UNIQUE,
                        uuid VARCHAR(36),username VARCHAR(255),teamId INT,team VARCHAR(255),rivalId INT,rival VARCHAR(255),
                        game VARCHAR(255),area VARCHAR(255),`round` VARCHAR(255),points DOUBLE,time VARCHAR(255),valid INT DEFAULT 1) ENGINE=InnoDB
                        """);
                statement.execute("INSERT INTO game_status(game,`order`) VALUES ('Bingo',1)");
                statement.execute(
                        "INSERT INTO player_points(game,uuid,teamId,valid) VALUES"
                            + " ('Bingo',UUID(),1,1),('Bingo',UUID(),1,0),('Bingo',UUID(),-1,1),('AceRace',UUID(),1,1)");
                var migration =
                        DatabaseMigrationController.registry().stream()
                                .filter(m -> m.version() == 16)
                                .findFirst()
                                .orElseThrow();
                migration.body().apply(connection);
                migration.body().apply(connection);
                var dao =
                        new RankDaoImpl(
                                () -> {
                                    var opened = connect();
                                    opened.setCatalog(schema);
                                    return opened;
                                },
                                Logger.getAnonymousLogger());
                var legacy = dao.getGameStatusList().orElseThrow().getFirst();
                assertEquals(GameStatusEntry.legacyRunId("Bingo"), legacy.getRunId());
                assertEquals(List.of(legacy.getRunId()), scores(dao));
                var pending = point(legacy.getRunId(), false);
                dao.undoGame(legacy, List.of(pending));
                assertTrue(dao.addPlayerPoints(List.of(pending)));
                assertTrue(scores(dao).isEmpty());

                UUID next = register(dao);
                var award = point(next, false);
                var test = point(UUID.randomUUID(), true);
                assertTrue(
                        dao.addPlayerPoints(
                                List.of(award, award, test, point(legacy.getRunId(), false))));
                assertThrows(IllegalStateException.class, () -> dao.undoGame(legacy, List.of()));
                assertEquals(List.of(next), scores(dao));
                try (var result =
                        statement.executeQuery(
                                "SELECT count(*) FROM player_points WHERE testRun=1 AND valid=1")) {
                    assertTrue(result.next());
                    assertEquals(2, result.getInt(1));
                }
                var disconnected =
                        new RankDaoImpl(
                                () -> {
                                    var closed = connect();
                                    closed.close();
                                    return closed;
                                },
                                Logger.getAnonymousLogger());
                var retry = point(next, false);
                assertFalse(disconnected.addPlayerPoints(List.of(retry)));
                assertTrue(dao.addPlayerPoints(List.of(retry)));
                assertTrue(dao.addPlayerPoints(List.of(retry)));
                assertEquals(2, scores(dao).size());
                dao.resetGameStatus();
                assertTrue(scores(dao).isEmpty());
                var replacement = register(dao);
                assertTrue(
                        dao.addPlayerPoints(
                                List.of(point(next, false), point(replacement, false))));
                assertEquals(List.of(replacement), scores(dao));
            } finally {
                statement.execute("DROP DATABASE " + schema);
            }
        }
    }

    private static List<UUID> scores(RankDao dao) {
        return dao.getAllValidPlayerPoints().orElseThrow().stream()
                .map(PlayerPointEntry::getRunId)
                .toList();
    }

    private static UUID register(RankDao dao) {
        var id = UUID.randomUUID();
        dao.addGameStatus(
                GameStatusEntry.builder().runId(id).game(GAME).order(1).time("now").build());
        return id;
    }

    private static PlayerPointEntry point(UUID runId, boolean test) {
        return PlayerPointEntry.builder()
                .transactionId(UUID.randomUUID())
                .runId(runId)
                .testRun(test)
                .game(GAME)
                .uuid(UUID.randomUUID())
                .username("one")
                .teamId(1)
                .team("red")
                .rivalId(1)
                .rival("red")
                .area("map")
                .round("one")
                .points(10)
                .time("now")
                .build();
    }
}
