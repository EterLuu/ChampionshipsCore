package ink.ziip.championshipscore.core.database.rank;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

class RankDaoImplTest {
    private static final java.util.UUID RUN = java.util.UUID.randomUUID();

    @Test
    void missingRowAndDatabaseFailureAreDistinct() {
        var jdbc = new Jdbc();
        assertEquals(List.of(), jdbc.dao().getGameStatusList().orElseThrow());
        jdbc.failAt = "query";
        assertTrue(jdbc.dao().getGameStatusList().isEmpty());
        assertEquals("close", jdbc.calls.getLast());
    }

    @Test
    void connectionFailureDoesNotBecomeMissingRow() {
        var dao =
                new RankDaoImpl(
                        () -> {
                            throw new SQLException("unavailable");
                        },
                        Logger.getAnonymousLogger());
        assertTrue(dao.getGameStatusList().isEmpty());
    }

    @Test
    void insertRequiresOneWrittenRow() {
        var jdbc = new Jdbc();
        var entry =
                GameStatusEntry.builder()
                        .runId(RUN)
                        .game(GameTypeEnum.Bingo)
                        .order(2)
                        .time("now")
                        .build();
        jdbc.dao().addGameStatus(entry);
        assertEquals(List.of("now", "Bingo", 2, RUN.toString()), jdbc.parameters);
        jdbc.updateCount = 0;
        assertThrows(IllegalStateException.class, () -> jdbc.dao().addGameStatus(entry));
        jdbc.failAt = "write1";
        jdbc.writes = 0;
        assertThrows(IllegalStateException.class, () -> jdbc.dao().addGameStatus(entry));
    }

    @Test
    void resetUsesOneStatementAndPreservesTheSupportedGameBoundary() {
        var jdbc = new Jdbc();
        jdbc.dao().resetGameStatus();
        assertEquals(1, jdbc.sql.size());
        assertEquals(1, jdbc.writes);
        assertTrue(jdbc.sql.getFirst().startsWith("DELETE FROM `game_status` WHERE `game` IN ("));
        assertEquals(
                java.util.Arrays.stream(GameTypeEnum.values()).map(Enum::name).toList(),
                jdbc.parameters);
        jdbc.failAt = "write1";
        jdbc.writes = 0;
        assertThrows(IllegalStateException.class, () -> jdbc.dao().resetGameStatus());
    }

    @Test
    void statusAndPointsCommitTogether() {
        var jdbc = new Jdbc();
        jdbc.dao().undoGame(target(GameTypeEnum.BattleBox), List.of());
        assertEquals(List.of("begin", "write1", "write2", "commit", "close"), jdbc.calls);
        assertEquals(
                List.of("BattleBox", 42, RUN.toString(), "BattleBox", RUN.toString()),
                jdbc.parameters);
    }

    @ParameterizedTest
    @ValueSource(strings = {"write1", "write2", "commit"})
    void failedDeletionRollsBackAndReleasesConnection(String failAt) {
        var jdbc = new Jdbc();
        jdbc.failAt = failAt;
        var failure =
                assertThrows(
                        IllegalStateException.class,
                        () -> jdbc.dao().undoGame(target(GameTypeEnum.BattleBox), List.of()));
        assertEquals(failAt, failure.getCause().getMessage());
        assertEquals(
                List.of("rollback", "close"),
                jdbc.calls.subList(jdbc.calls.size() - 2, jdbc.calls.size()));
        if (!failAt.equals("commit")) assertFalse(jdbc.calls.contains("commit"));
    }

    @Test
    void failedRollbackPreservesOriginalFailure() {
        var jdbc = new Jdbc();
        jdbc.failAt = "write2";
        jdbc.failRollback = true;
        var failure =
                assertThrows(
                        IllegalStateException.class,
                        () -> jdbc.dao().undoGame(target(GameTypeEnum.Bingo), List.of()));
        assertEquals("write2", failure.getCause().getMessage());
        assertEquals("rollback", failure.getCause().getSuppressed()[0].getMessage());
        assertEquals("close", jdbc.calls.getLast());
    }

    private static GameStatusEntry target(GameTypeEnum game) {
        return GameStatusEntry.builder().runId(RUN).id(42).game(game).build();
    }

    @Test
    void missingTargetCannotInvalidateReplacementScores() {
        var jdbc = new Jdbc();
        jdbc.updateCount = 0;
        assertThrows(
                IllegalStateException.class,
                () -> jdbc.dao().undoGame(target(GameTypeEnum.Bingo), List.of()));
        assertEquals(List.of("begin", "write1", "rollback", "close"), jdbc.calls);
    }

    @Test
    void retryIdsAreConsumedBeforeInvalidationInTheSameTransaction() {
        var row =
                ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry.builder()
                        .game(GameTypeEnum.Bingo)
                        .runId(RUN)
                        .transactionId(java.util.UUID.randomUUID())
                        .uuid(java.util.UUID.randomUUID())
                        .teamId(1)
                        .rivalId(2)
                        .points(4D)
                        .build();
        var jdbc = new Jdbc();
        jdbc.dao().undoGame(target(GameTypeEnum.Bingo), List.of(row));
        assertEquals(List.of("begin", "write1", "batch", "write2", "commit", "close"), jdbc.calls);
        var failed = new Jdbc();
        failed.failAt = "batch";
        assertThrows(
                IllegalStateException.class,
                () -> failed.dao().undoGame(target(GameTypeEnum.Bingo), List.of(row)));
        assertEquals(List.of("begin", "write1", "batch", "rollback", "close"), failed.calls);
        assertThrows(
                IllegalArgumentException.class,
                () -> failed.dao().undoGame(target(GameTypeEnum.BattleBox), List.of(row)));
    }

    private static final class Jdbc {
        final List<String> calls = new ArrayList<>();
        final List<String> sql = new ArrayList<>();
        final List<Object> parameters = new ArrayList<>();
        String failAt;
        boolean failRollback;
        int writes;
        int updateCount = 1;

        RankDaoImpl dao() {
            return new RankDaoImpl(
                    () ->
                            proxy(
                                    Connection.class,
                                    (p, m, a) -> {
                                        return switch (m.getName()) {
                                            case "getMetaData" -> null;
                                            case "prepareStatement" -> statement((String) a[0]);
                                            case "setAutoCommit" -> {
                                                assertEquals(false, a[0]);
                                                yield call("begin");
                                            }
                                            case "commit", "rollback", "close" -> call(m.getName());
                                            default -> throw new AssertionError(m.getName());
                                        };
                                    }),
                    Logger.getAnonymousLogger());
        }

        private Object call(String name) throws SQLException {
            calls.add(name);
            if (name.equals(failAt) || name.equals("rollback") && failRollback)
                throw new SQLException(name);
            return null;
        }

        private PreparedStatement statement(String text) {
            sql.add(text);
            return proxy(
                    PreparedStatement.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "addBatch" -> null;
                                case "executeBatch" -> {
                                    call("batch");
                                    yield new int[] {1};
                                }
                                case "setString", "setInt", "setDouble", "setBoolean" -> {
                                    parameters.add(a[1]);
                                    yield null;
                                }
                                case "executeUpdate" -> {
                                    call("write" + ++writes);
                                    yield updateCount;
                                }
                                case "executeQuery" -> {
                                    call("query");
                                    yield proxy(
                                            ResultSet.class,
                                            (rp, rm, ra) ->
                                                    switch (rm.getName()) {
                                                        case "next" -> false;
                                                        case "close" -> null;
                                                        default ->
                                                                throw new AssertionError(
                                                                        rm.getName());
                                                    });
                                }
                                case "close" -> null;
                                default -> throw new AssertionError(m.getName());
                            });
        }
    }
}
