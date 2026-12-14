package ink.ziip.championshipscore.core.database.chat;

import ink.ziip.championshipscore.core.chat.PublicChatMute;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class PublicChatMuteDaoImpl implements PublicChatMuteDao {
    private static final String INSERT =
            "INSERT INTO cc_public_chat_mutes (uuid,username,reason,actor,createdAt,expiresAt)"
                    + " VALUES (?,?,?,?,?,?)";
    private final ConnectionSource connections;

    public PublicChatMuteDaoImpl(ConnectionSource connections) {
        this.connections = connections;
    }

    @Override
    public Map<UUID, PublicChatMute> load() {
        try (Connection connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "SELECT uuid,username,reason,actor,createdAt,expiresAt FROM"
                                        + " cc_public_chat_mutes");
                var rows = statement.executeQuery()) {
            var mutes = new HashMap<UUID, PublicChatMute>();
            while (rows.next()) {
                UUID id = UUID.fromString(rows.getString("uuid"));
                mutes.put(
                        id,
                        new PublicChatMute(
                                id,
                                rows.getString("username"),
                                rows.getString("reason"),
                                rows.getString("actor"),
                                rows.getLong("createdAt"),
                                rows.getLong("expiresAt")));
            }
            return Map.copyOf(mutes);
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to read public chat mutes", failure);
        }
    }

    @Override
    public void save(PublicChatMute mute) {
        try (Connection connection = connections.open()) {
            String suffix =
                    SqlDialect.detect(connection).isMySqlFamily()
                            ? " ON DUPLICATE KEY UPDATE"
                                  + " username=VALUES(username),reason=VALUES(reason),actor=VALUES(actor),createdAt=VALUES(createdAt),expiresAt=VALUES(expiresAt)"
                            : " ON CONFLICT (uuid) DO UPDATE SET"
                                  + " username=excluded.username,reason=excluded.reason,actor=excluded.actor,createdAt=excluded.createdAt,expiresAt=excluded.expiresAt";
            try (var statement = connection.prepareStatement(INSERT + suffix)) {
                bind(statement, mute);
                statement.executeUpdate();
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to store public chat mute", failure);
        }
    }

    private static void bind(PreparedStatement statement, PublicChatMute mute) throws SQLException {
        statement.setString(1, mute.playerId().toString());
        statement.setString(2, mute.playerName());
        statement.setString(3, mute.reason());
        statement.setString(4, mute.actor());
        statement.setLong(5, mute.createdAt());
        statement.setLong(6, mute.expiresAt());
    }

    @Override
    public boolean delete(UUID id) {
        try (Connection connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "DELETE FROM cc_public_chat_mutes WHERE uuid=?")) {
            statement.setString(1, id.toString());
            return statement.executeUpdate() == 1;
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to delete public chat mute", failure);
        }
    }

    @Override
    public boolean importIfEmpty(Collection<PublicChatMute> mutes) {
        try (Connection connection = connections.open()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            connection.setAutoCommit(false);
            try {
                boolean empty;
                try (var check =
                                connection.prepareStatement(
                                        "SELECT 1 FROM cc_public_chat_mutes LIMIT 1");
                        var result = check.executeQuery()) {
                    empty = !result.next();
                }
                if (empty && !mutes.isEmpty()) {
                    try (var insert = connection.prepareStatement(INSERT)) {
                        for (var mute : mutes) {
                            bind(insert, mute);
                            insert.addBatch();
                        }
                        insert.executeBatch();
                    }
                }
                connection.commit();
                return empty;
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to import public chat mutes", failure);
        }
    }
}
