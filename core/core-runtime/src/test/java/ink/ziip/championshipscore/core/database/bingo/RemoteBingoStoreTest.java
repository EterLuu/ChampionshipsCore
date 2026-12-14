package ink.ziip.championshipscore.core.database.bingo;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.database.DatabaseMigrationController;
import ink.ziip.championshipscore.protocol.*;
import ink.ziip.championshipscore.spi.game.bingo.RemoteBingoReservation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@EnabledIfSystemProperty(named = "test.mariadb.scoring.uri", matches = ".+")
class RemoteBingoStoreTest {
    private final String schema = "ccrun_" + UUID.randomUUID().toString().replace("-", "");
    private final UUID id = UUID.randomUUID();
    private final RemoteBingoStore store = new RemoteBingoStore(this::open, () -> "Core-A");
    private Connection admin;
    private Statement sql;
    private boolean created;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                System.getProperty("test.mariadb.scoring.uri"),
                System.getenv("CC_TEST_DB_USER"),
                System.getenv("CC_TEST_DB_PASSWORD"));
    }

    private Connection open() throws SQLException {
        var connection = connect();
        connection.setCatalog(schema);
        return connection;
    }

    @BeforeEach
    void createSchema() throws Exception {
        admin = connect();
        sql = admin.createStatement();
        sql.execute("CREATE DATABASE " + schema);
        created = true;
        admin.setCatalog(schema);
        assertEquals(schema, admin.getCatalog());
        try (var resource = getClass().getResourceAsStream("/database/schema.sql")) {
            assertNotNull(resource);
            for (String statement :
                    new String(resource.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!statement.isBlank()) sql.execute(statement);
            }
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try (var connection = admin;
                var statement = sql) {
            if (created) statement.execute("DROP DATABASE " + schema);
        }
    }

    @Test
    void migrationBackfillsPerEpochAndOnlyReleasesLegacyTerminalRows() throws Exception {
        sql.execute(
                """
                ALTER TABLE remote_bingo_matches DROP INDEX idx_remote_bingo_outstanding,
                DROP COLUMN workerReleased, DROP COLUMN lastEventSeq
                """);
        // An old manifest may no longer be decodable by the current protocol.
        sql.execute(
                """
                INSERT INTO remote_bingo_matches (matchId, epoch, workerId, ownerInstance, state, manifest, updatedAt)
                VALUES ('%1$s',1,'worker','Core-A','FINISHED',X'00',1),
                       ('%1$s',2,'worker','Core-A','RUNNING',X'00',2),
                       ('%1$s',3,'worker','Core-A','ABORTED',X'00',3)
                """
                        .formatted(id));
        sql.execute(
                """
                INSERT INTO remote_bingo_inbox (messageId, matchId, epoch, eventSeq, eventType, processedAt)
                VALUES (UUID(),'%1$s',1,7,'FINISHED',1),
                       (UUID(),'%1$s',2,1,'READY',2),
                       (UUID(),'%1$s',2,3,'STARTED',3)
                """
                        .formatted(id));
        var migration =
                DatabaseMigrationController.registry().stream()
                        .filter(m -> m.version() == 17)
                        .findFirst()
                        .orElseThrow();
        migration.body().apply(admin);
        assertRow(1, MatchState.FINISHED, 7, true);
        assertRow(3, MatchState.ABORTED, 0, true);
        assertRow(2, MatchState.RUNNING, 3, false);
        var running = RemoteBingoReservation.from(manifest(2, "worker"));
        assertEquals(List.of(running), store.outstandingMatches());
        store.create(manifest(4, "worker"));
        store.updateState(id, 4, MatchState.FINISHED);
        migration.body().apply(admin);
        assertRow(4, MatchState.FINISHED, 0, false);
        assertEquals(
                List.of(running, RemoteBingoReservation.from(manifest(4, "worker"))),
                store.outstandingMatches());
    }

    @Test
    void retriedCreationAndOtherOwnersCannotOverwriteProgress() throws Exception {
        var manifest = manifest(1, "worker");
        store.create(manifest);
        var ready = event(1, MatchEventType.READY);
        assertTrue(store.recordProcessed(ready, MatchState.READY));
        store.create(manifest);
        store.updateState(id, 1, MatchState.PREPARING);
        assertThrows(SQLException.class, () -> store.create(manifest(1, "other")));
        var foreign = new RemoteBingoStore(this::open, () -> "core-a");
        assertTrue(foreign.outstandingMatches().isEmpty());
        assertThrows(SQLException.class, () -> foreign.create(manifest));
        assertThrows(
                SQLNonTransientException.class,
                () -> foreign.updateState(id, 1, MatchState.ABORTED));
        assertThrows(
                SQLNonTransientException.class,
                () -> foreign.recordProcessed(ready, MatchState.READY));
        assertThrows(
                SQLNonTransientException.class, () -> store.updateState(id, 2, MatchState.ABORTED));
        assertFalse(foreign.reconcileRelease(event(2, MatchEventType.RELEASED)));
        assertRow(1, MatchState.READY, 1, false);
        assertEquals(
                List.of(RemoteBingoReservation.from(manifest(1, "worker"))),
                store.outstandingMatches());
    }

    @Test
    void concurrentRedeliveryHasOneWriterAndOneSuccessfulReplay() throws Exception {
        store.create(manifest(1, "worker"));
        var ready = event(1, MatchEventType.READY);
        var start = new CyclicBarrier(2);
        Callable<Boolean> deliver =
                () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return store.recordProcessed(ready, MatchState.READY);
                };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(deliver);
            var second = executor.submit(deliver);
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        assertRow(1, MatchState.READY, 1, false);
        assertInboxCount(1);
    }

    @Test
    void validatesCursorAndIdentityWithoutReopeningOrPrematurelyReleasing() throws Exception {
        store.create(manifest(1, "worker"));
        var ready = event(1, MatchEventType.READY);
        var finished = event(2, MatchEventType.FINISHED);
        var released = event(3, MatchEventType.RELEASED);
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(finished, MatchState.FINISHED));
        assertTrue(store.recordProcessed(ready, MatchState.READY));
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(event(1, MatchEventType.STARTED), MatchState.RUNNING));
        var collision =
                new MatchEvent(
                        ProtocolVersion.CURRENT,
                        ready.messageId(),
                        id,
                        1,
                        2,
                        1,
                        MatchEventType.READY,
                        Map.of());
        assertThrows(
                SQLException.class, () -> store.recordProcessed(collision, MatchState.RUNNING));
        assertRow(1, MatchState.READY, 1, false);
        assertTrue(store.recordProcessed(finished, MatchState.FINISHED));
        store.updateState(id, 1, MatchState.RUNNING);
        store.updateState(id, 1, MatchState.ABORTED);
        assertFalse(store.recordProcessed(ready, MatchState.READY));
        var invalid =
                MatchMessages.event(id, 1, 3, MatchEventType.RELEASED, Map.of(), Clock.systemUTC());
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(invalid, MatchState.FINISHED));
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(released, MatchState.RUNNING));
        assertRow(1, MatchState.FINISHED, 2, false);
        assertEquals(
                List.of(RemoteBingoReservation.from(manifest(1, "worker"))),
                store.outstandingMatches());
        assertTrue(store.recordProcessed(released, MatchState.ABORTED));
        assertFalse(store.recordProcessed(released, MatchState.ABORTED));
        assertFalse(store.recordProcessed(finished, MatchState.FINISHED));
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(event(4, MatchEventType.STARTED), MatchState.RUNNING));
        assertTrue(store.outstandingMatches().isEmpty());
        assertRow(1, MatchState.FINISHED, 3, true);
        assertInboxCount(3);
    }

    @Test
    void orphanReleaseAloneMaySkipMissingEventsAndKeepsCommittedResult() throws Exception {
        var released = event(7, MatchEventType.RELEASED);
        assertFalse(store.reconcileRelease(released));
        store.create(manifest(1, "worker"));
        store.create(manifest(2, "worker"));
        store.updateState(id, 2, MatchState.FINISHED);
        assertTrue(store.recordProcessed(event(1, MatchEventType.READY), MatchState.READY));
        assertFalse(store.reconcileRelease(event(2, MatchEventType.ABORTED)));
        assertFalse(store.reconcileRelease(event(1, MatchEventType.RELEASED)));
        assertFalse(
                store.reconcileRelease(
                        MatchMessages.event(
                                id,
                                1,
                                7,
                                MatchEventType.RELEASED,
                                Map.of("worlds", "handoff"),
                                Clock.systemUTC())));
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(released, MatchState.ABORTED));
        assertRow(1, MatchState.READY, 1, false);
        assertTrue(store.reconcileRelease(released));
        assertTrue(store.reconcileRelease(released));
        assertFalse(store.reconcileRelease(event(8, MatchEventType.RELEASED)));
        assertTrue(
                store.reconcileRelease(
                        MatchMessages.event(
                                id,
                                2,
                                4,
                                MatchEventType.RELEASED,
                                Map.of("worlds", "reset"),
                                Clock.systemUTC())));
        assertRow(1, MatchState.ABORTED, 7, true);
        assertRow(2, MatchState.FINISHED, 4, true);
        assertTrue(store.outstandingMatches().isEmpty());
        assertInboxCount(3);
    }

    @Test
    void unsentCancellationCannotCloseAnActiveOrSettledReservation() throws Exception {
        for (long epoch = 1; epoch <= 4; epoch++) store.create(manifest(epoch, "worker"));
        store.updateState(id, 2, MatchState.PREPARING);
        store.updateState(id, 3, MatchState.ABORTED);
        store.updateState(id, 4, MatchState.READY);
        store.cancelUnsent(id, 1);
        store.cancelUnsent(id, 1);
        store.cancelUnsent(id, 2);
        assertThrows(SQLNonTransientException.class, () -> store.cancelUnsent(id, 3));
        assertThrows(SQLNonTransientException.class, () -> store.cancelUnsent(id, 4));
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(event(1, MatchEventType.READY), MatchState.READY));
        assertRow(1, MatchState.ABORTED, 0, true);
        assertRow(2, MatchState.ABORTED, 0, true);
        assertRow(3, MatchState.ABORTED, 0, false);
        assertRow(4, MatchState.READY, 0, false);
        assertInboxCount(0);
    }

    @Test
    void inboxAndCursorRollBackTogetherAndRetryIdentifiesLostCommitResponse() throws Exception {
        store.create(manifest(1, "worker"));
        var ready = event(1, MatchEventType.READY);
        sql.execute(
                "ALTER TABLE remote_bingo_matches ADD CONSTRAINT simulate_failure CHECK"
                        + " (lastEventSeq <> 1)");
        var failure =
                assertThrows(
                        SQLException.class, () -> store.recordProcessed(ready, MatchState.READY));
        assertTrue(failure.getMessage().contains("simulate_failure"), failure.toString());
        assertRow(1, MatchState.CREATED, 0, false);
        assertInboxCount(0);
        sql.execute("ALTER TABLE remote_bingo_matches DROP CONSTRAINT simulate_failure");
        var uncertain =
                new RemoteBingoStore(
                        () -> {
                            var connection = open();
                            return proxy(
                                    Connection.class,
                                    (self, method, args) -> {
                                        try {
                                            Object result = method.invoke(connection, args);
                                            if (method.getName().equals("commit"))
                                                throw new SQLTransientConnectionException(
                                                        "lost commit response", "08006");
                                            return result;
                                        } catch (InvocationTargetException wrapped) {
                                            throw wrapped.getCause();
                                        }
                                    });
                        },
                        () -> "Core-A");
        assertThrows(
                SQLTransientConnectionException.class,
                () -> uncertain.recordProcessed(ready, MatchState.READY));
        assertFalse(store.recordProcessed(ready, MatchState.READY));
        assertRow(1, MatchState.READY, 1, false);
        assertInboxCount(1);
    }

    private void assertInboxCount(int count) throws SQLException {
        try (var rows = sql.executeQuery("SELECT COUNT(*) FROM remote_bingo_inbox")) {
            assertTrue(rows.next());
            assertEquals(count, rows.getInt(1));
        }
    }

    private void assertRow(long epoch, MatchState state, long seq, boolean released)
            throws SQLException {
        try (var select =
                admin.prepareStatement(
                        "SELECT state, lastEventSeq, workerReleased FROM remote_bingo_matches WHERE"
                                + " matchId=? AND epoch=?")) {
            select.setString(1, id.toString());
            select.setLong(2, epoch);
            try (var rows = select.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(state.name(), rows.getString(1));
                assertEquals(seq, rows.getLong(2));
                assertEquals(released, rows.getBoolean(3));
                assertFalse(rows.wasNull());
            }
        }
    }

    private MatchEvent event(long seq, MatchEventType type) {
        return MatchMessages.event(
                id,
                1,
                seq,
                type,
                type == MatchEventType.RELEASED ? Map.of("worlds", "reset") : Map.of(),
                Clock.systemUTC());
    }

    @Test
    void recoveryReadsOnlyTestRostersBoundToTheExactSqlReservation() throws Exception {
        var player =
                new PlayerSnapshot(UUID.randomUUID(), "testbot", ParticipantRole.SPECTATOR, null);
        var players = List.of(player);
        for (var mode : MatchRunMode.values()) {
            var epoch = mode.ordinal() + 1L;
            var snapshot = manifest(epoch, "worker", mode, players);
            store.create(snapshot);
            var record =
                    store.outstandingMatches().stream()
                            .filter(r -> r.key().epoch() == epoch)
                            .findFirst()
                            .orElseThrow();
            assertEquals(mode.test() ? players : List.of(), record.testParticipants());
            assertEquals(RemoteBingoReservation.from(snapshot), record);
            assertThrows(
                    UnsupportedOperationException.class,
                    () -> record.testParticipants().add(player));
        }
        // Copying a different row's manifest cannot authorize a disconnect.
        sql.execute("UPDATE remote_bingo_matches SET epoch=epoch+10 WHERE workerId='worker'");
        assertEquals(MatchRunMode.values().length, store.outstandingMatches().size());
        assertTrue(
                store.outstandingMatches().stream().allMatch(r -> r.testParticipants().isEmpty()));
    }

    private MatchManifest manifest(long epoch, String worker) {
        return manifest(epoch, worker, MatchRunMode.EVENT, List.of());
    }

    private MatchManifest manifest(
            long epoch, String worker, MatchRunMode mode, List<PlayerSnapshot> participants) {
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                id,
                epoch,
                1,
                worker,
                mode,
                60,
                1,
                "test",
                new BingoScoringRules(1, List.of(1), 0, 0, 0),
                new BingoRuntimeRules(
                        new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new BingoPresentation(Map.of())),
                BingoDeck.shared(
                        List.of(
                                new BingoTaskSpec(
                                        0, "stone", "item", Map.of("material", "STONE")))),
                List.of(),
                participants);
    }
}
