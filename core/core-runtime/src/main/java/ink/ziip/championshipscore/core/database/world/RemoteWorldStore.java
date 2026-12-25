package ink.ziip.championshipscore.core.database.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLNonTransientException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/** Core's durable match ownership and ordered Worker inbox. */
public final class RemoteWorldStore {
    private final ConnectionSource connections;
    private final Supplier<String> instanceId;
    private final BinaryProtocolCodec codec = new BinaryProtocolCodec();

    public RemoteWorldStore(RuntimePlugin plugin) {
        this(
                () -> plugin.getDatabaseManager().getConnection(),
                () -> plugin.getRedisManager().instanceId());
    }

    public RemoteWorldStore(ConnectionSource connections, Supplier<String> instanceId) {
        this.connections = connections;
        this.instanceId = instanceId;
    }

    /** Replace failed connections, but never retry an ownership or sequence conflict. */
    public static boolean canRetryCommit(Throwable failure) {
        while (failure instanceof CompletionException && failure.getCause() != null)
            failure = failure.getCause();
        return failure instanceof SQLException
                && (!(failure instanceof SQLNonTransientException)
                        || failure instanceof SQLNonTransientConnectionException);
    }

    private String ownerInstance() {
        String owner = instanceId.get();
        if (owner == null || owner.isBlank())
            throw new IllegalStateException("Redis instance id is not ready");
        return owner;
    }

    // Redis instance IDs are case sensitive even on a case-insensitive database.
    private static String owned(Connection connection) throws SQLException {
        return " WHERE matchId=? AND epoch=? AND "
                + SqlDialect.detect(connection).binaryEquals("ownerInstance");
    }

    private record Key(UUID id, long epoch, String owner) {
        void bind(PreparedStatement statement, int index) throws SQLException {
            statement.setString(index, id.toString());
            statement.setLong(index + 1, epoch);
            statement.setString(index + 2, owner);
        }
    }

    /** A retried creation may confirm an existing manifest, never replace its owner or progress. */
    public void create(MatchManifest manifest) throws SQLException {
        var key = new Key(manifest.matchId(), manifest.epoch(), ownerInstance());
        byte[] encoded = codec.encodeManifest(manifest);
        String sql =
                """
                INSERT INTO remote_bingo_matches
                (matchId, epoch, ownerInstance, workerId, state, manifest, updatedAt)
                VALUES (?, ?, ?, ?, 'CREATED', ?, ?)
                """;
        try (var connection = connections.open();
                var insert = connection.prepareStatement(sql)) {
            key.bind(insert, 1);
            insert.setString(4, manifest.workerId());
            insert.setBytes(5, encoded);
            insert.setLong(6, System.currentTimeMillis());
            try {
                insert.executeUpdate();
            } catch (SQLException failure) {
                if (!SqlDialect.detect(connection).isUniqueViolation(failure)) throw failure;
                try (var check =
                        connection.prepareStatement(
                                "SELECT 1 FROM remote_bingo_matches"
                                        + owned(connection)
                                        + " AND manifest=?")) {
                    key.bind(check, 1);
                    check.setBytes(4, encoded);
                    try (var rows = check.executeQuery()) {
                        if (!rows.next()) throw failure;
                    }
                }
            }
        }
    }

    /** Recovery must also see terminal games that the Worker has yet to release. */
    public List<RemoteWorldReservation> outstandingMatches() throws SQLException {
        String sql =
                """
                SELECT matchId, epoch, workerId, manifest FROM remote_bingo_matches
                WHERE %s AND workerReleased=FALSE
                ORDER BY updatedAt, matchId, epoch
                """;
        List<RemoteWorldReservation> result = new ArrayList<>();
        try (var connection = connections.open();
                var select =
                        connection.prepareStatement(
                                sql.formatted(
                                        SqlDialect.detect(connection)
                                                .binaryEquals("ownerInstance")))) {
            select.setString(1, ownerInstance());
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    var key =
                            new RemoteWorldReservation.Key(
                                    UUID.fromString(rows.getString(1)), rows.getLong(2));
                    result.add(reservation(key, rows.getString(3), rows.getBytes(4)));
                }
            }
        }
        return List.copyOf(result);
    }

    private RemoteWorldReservation reservation(
            RemoteWorldReservation.Key key, String workerId, byte[] bytes) {
        // Never infer a disconnect mask from another match or an unreadable legacy roster.
        // The SQL owner and key are sufficient to request a normal release.
        try {
            var decoded = RemoteWorldReservation.from(codec.decodeManifest(bytes));
            if (decoded.key().equals(key) && decoded.workerId().equals(workerId)) return decoded;
        } catch (IllegalArgumentException invalid) {
            // The owning row can outlive the protocol version of its manifest.
        }
        java.util.logging.Logger.getLogger(RemoteWorldStore.class.getName())
                .warning(
                        "Unusable world game manifest for "
                                + key
                                + ", recovering without disconnect instructions");
        return new RemoteWorldReservation(
                key, workerId, BinaryProtocolCodec.persistedGame(bytes).slotId(), List.of());
    }

    public void updateState(UUID matchId, long epoch, MatchState state) throws SQLException {
        write(
                matchId,
                epoch,
                false,
                (connection, match) -> {
                    // A queued PREPARING write can land after READY has already committed.
                    if (match.state() == state
                            || match.state().terminal()
                            || state == MatchState.CREATED) return true;
                    if (state == MatchState.PREPARING
                            && (match.state() != MatchState.CREATED || match.seq() != 0))
                        return true;
                    match.save(connection, state, match.seq(), match.released());
                    return true;
                });
    }

    /** Only for a reservation whose PREPARE was provably never dispatched. */
    public void cancelUnsent(UUID matchId, long epoch) throws SQLException {
        write(
                matchId,
                epoch,
                false,
                (connection, match) -> {
                    if (match.seq() == 0 && match.released() && match.state() == MatchState.ABORTED)
                        return true;
                    if (match.seq() != 0
                            || match.state() != MatchState.CREATED
                                    && match.state() != MatchState.PREPARING)
                        throw new SQLNonTransientException(
                                "World game reservation already active: " + matchId);
                    match.save(connection, MatchState.ABORTED, 0, true);
                    return true;
                });
    }

    /**
     * Returns false only for the same committed event. A caller may need to resume local
     * post-commit work even on this path, e.g. after losing a commit response.
     */
    public boolean recordProcessed(MatchEvent event, MatchState state) throws SQLException {
        boolean release = event.type() == MatchEventType.RELEASED;
        if (release && (!MatchMessages.validRelease(event) || !state.terminal()))
            throw new SQLNonTransientException("Invalid world game release: " + event.messageId());
        return write(
                event.matchId(),
                event.epoch(),
                false,
                (connection, match) -> {
                    if (event.gameType() != match.game())
                        throw new SQLNonTransientException("Event targets a different world slot");
                    if (event.seq() <= match.seq() && committed(connection, event)) return false;
                    if (match.released() || event.seq() != match.seq() + 1)
                        throw new SQLNonTransientException(
                                "Unexpected world game event "
                                        + event.seq()
                                        + " after "
                                        + match.seq()
                                        + " for "
                                        + event.matchId());
                    insertEvent(connection, event);
                    match.save(connection, state, event.seq(), release);
                    return true;
                });
    }

    /**
     * An orphan has no game to replay. Its final release proof can close the reservation across
     * sequence gaps. A repeated confirmation is successful even if the commit response was lost.
     */
    public boolean reconcileRelease(MatchEvent event) throws SQLException {
        return MatchMessages.validRelease(event) && reconcileTerminal(event);
    }

    /** An already failed live match may only advance to abort or a proven release. */
    public boolean reconcileTerminal(MatchEvent event) throws SQLException {
        boolean release =
                event.type() == MatchEventType.RELEASED && MatchMessages.validRelease(event);
        if (!release && event.type() != MatchEventType.ABORTED) return false;
        return write(
                event.matchId(),
                event.epoch(),
                true,
                (connection, match) -> {
                    if (event.gameType() != match.game()) return false;
                    if (match.released() || event.seq() <= match.seq())
                        return match.released() == release
                                && event.seq() == match.seq()
                                && committed(connection, event);
                    insertEvent(connection, event);
                    match.save(connection, MatchState.ABORTED, event.seq(), release);
                    return true;
                });
    }

    private static boolean committed(Connection connection, MatchEvent event) throws SQLException {
        String sql =
                """
                SELECT 1 FROM remote_bingo_inbox
                WHERE messageId=? AND matchId=? AND epoch=? AND eventSeq=? AND eventType=?
                """;
        try (var select = connection.prepareStatement(sql)) {
            bindEvent(select, event);
            try (var rows = select.executeQuery()) {
                return rows.next();
            }
        }
    }

    private static void insertEvent(Connection connection, MatchEvent event) throws SQLException {
        String sql =
                """
                INSERT INTO remote_bingo_inbox (messageId, matchId, epoch, eventSeq, eventType, processedAt)
                VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (var insert = connection.prepareStatement(sql)) {
            bindEvent(insert, event);
            insert.setLong(6, System.currentTimeMillis());
            insert.executeUpdate();
        }
    }

    private static void bindEvent(PreparedStatement statement, MatchEvent event)
            throws SQLException {
        statement.setString(1, event.messageId().toString());
        statement.setString(2, event.matchId().toString());
        statement.setLong(3, event.epoch());
        statement.setLong(4, event.seq());
        statement.setString(5, event.type().name());
    }

    private record LockedMatch(
            Key key, MatchState state, long seq, boolean released, GameType game) {
        void save(Connection connection, MatchState next, long cursor, boolean release)
                throws SQLException {
            String sql =
                    "UPDATE remote_bingo_matches SET state=?, lastEventSeq=?, workerReleased=?,"
                            + " updatedAt=?"
                            + owned(connection);
            try (var update = connection.prepareStatement(sql)) {
                // A late abort or release must preserve a previously committed result.
                update.setString(1, (state.terminal() ? state : next).name());
                update.setLong(2, cursor);
                update.setBoolean(3, release);
                update.setLong(4, System.currentTimeMillis());
                key.bind(update, 5);
                if (update.executeUpdate() != 1)
                    throw new SQLNonTransientException("Lost world game match: " + key.id());
            }
        }
    }

    @FunctionalInterface
    private interface Change {
        boolean apply(Connection connection, LockedMatch match) throws SQLException;
    }

    private boolean write(UUID id, long epoch, boolean allowMissing, Change change)
            throws SQLException {
        var key = new Key(id, epoch, ownerInstance());
        try (var connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                var match = lock(connection, key);
                if (match == null && !allowMissing)
                    throw new SQLNonTransientException(
                            "Unowned world game match: " + id + " epoch " + epoch);
                boolean result = match != null && change.apply(connection, match);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        }
    }

    private static LockedMatch lock(Connection connection, Key key) throws SQLException {
        String sql =
                "SELECT state, lastEventSeq, workerReleased, SUBSTR(manifest,1,"
                        + BinaryProtocolCodec.ROUTE_PREFIX_BYTES
                        + ") FROM remote_bingo_matches"
                        + owned(connection)
                        + SqlDialect.detect(connection).forUpdate();
        try (var select = connection.prepareStatement(sql)) {
            key.bind(select, 1);
            try (var rows = select.executeQuery()) {
                if (!rows.next()) return null;
                return new LockedMatch(
                        key,
                        MatchState.valueOf(rows.getString(1)),
                        rows.getLong(2),
                        rows.getBoolean(3),
                        BinaryProtocolCodec.persistedGame(rows.getBytes(4)));
            }
        }
    }
}
