package ink.ziip.championshipscore.core.database.map;

import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.sql.Connection;
import java.sql.SQLException;

/** Surrogate identities belong to a game and survive changes to its map registration key. */
public final class MapRegistryDao {
    private final ConnectionSource connections;

    public MapRegistryDao(ConnectionSource connections) {
        this.connections = connections;
    }

    public long ensureRegistered(GameTypeEnum game, String mapKey, String displayName)
            throws SQLException {
        return ensureRegistered(game.name(), mapKey, displayName);
    }

    public long ensureRegistered(String game, String mapKey, String displayName)
            throws SQLException {
        try (var connection = connections.open()) {
            register(connection, game, mapKey, displayName);
            Long id = find(connection, game, mapKey, "");
            if (id == null) throw new SQLException("Map registration disappeared");
            return id;
        }
    }

    /** A match only knows the key. Never overwrite a configured display name with that fallback. */
    public static void registerMatchMap(Connection connection, GameTypeEnum game, String mapKey)
            throws SQLException {
        register(connection, game.name(), mapKey, null);
    }

    private static void register(Connection connection, String game, String key, String displayName)
            throws SQLException {
        String conflict;
        if (SqlDialect.detect(connection).isMySqlFamily()) {
            conflict =
                    displayName == null
                            ? " ON DUPLICATE KEY UPDATE mapId=mapId"
                            : " ON DUPLICATE KEY UPDATE displayName=VALUES(displayName),"
                                    + " updatedAt=VALUES(updatedAt)";
        } else {
            conflict =
                    displayName == null
                            ? " ON CONFLICT (game, mapKey) DO NOTHING"
                            : " ON CONFLICT (game, mapKey) DO UPDATE SET"
                                    + " displayName=EXCLUDED.displayName,"
                                    + " updatedAt=EXCLUDED.updatedAt";
        }
        try (var statement =
                connection.prepareStatement(
                        "INSERT INTO cc_maps (game,mapKey,displayName,updatedAt) VALUES (?,?,?,?)"
                                + conflict)) {
            statement.setString(1, game);
            statement.setString(2, key);
            statement.setString(3, displayName == null ? key : displayName);
            statement.setLong(4, System.currentTimeMillis());
            statement.executeUpdate();
        }
    }

    private static Long find(Connection connection, String game, String key, String lock)
            throws SQLException {
        try (var query =
                connection.prepareStatement(
                        "SELECT mapId FROM cc_maps WHERE game=? AND mapKey=?" + lock)) {
            query.setString(1, game);
            query.setString(2, key);
            try (var result = query.executeQuery()) {
                return result.next() ? result.getLong(1) : null;
            }
        }
    }

    public static void rename(
            Connection connection,
            GameTypeEnum game,
            String oldKey,
            String newKey,
            String newDisplayName)
            throws SQLException {
        rename(connection, game.name(), oldKey, newKey, newDisplayName);
    }

    /** The caller reserves both runtime names and owns the entire record-merge transaction. */
    public static void rename(
            Connection connection, String game, String oldKey, String newKey, String newDisplayName)
            throws SQLException {
        Long id = find(connection, game, oldKey, SqlDialect.detect(connection).forUpdate());
        if (id == null) {
            // Legacy map without a surrogate. Reuse a historical destination if present.
            register(connection, game, newKey, newDisplayName);
            return;
        }
        // An inactive destination may have historical stats. Those are merged into the
        // source identity by the same transaction, so retain the active map's original ID.
        try (var retire =
                        connection.prepareStatement(
                                "DELETE FROM cc_maps WHERE game=? AND mapKey=? AND mapId<>?");
                var rename =
                        connection.prepareStatement(
                                "UPDATE cc_maps SET mapKey=?, displayName=?, updatedAt=? WHERE"
                                        + " mapId=?")) {
            retire.setString(1, game);
            retire.setString(2, newKey);
            retire.setLong(3, id);
            retire.executeUpdate();
            rename.setString(1, newKey);
            rename.setString(2, newDisplayName);
            rename.setLong(3, System.currentTimeMillis());
            rename.setLong(4, id);
            if (rename.executeUpdate() != 1) throw new SQLException("Map registration disappeared");
        }
    }
}
