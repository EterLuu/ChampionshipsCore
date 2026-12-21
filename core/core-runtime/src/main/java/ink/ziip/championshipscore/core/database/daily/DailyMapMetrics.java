package ink.ziip.championshipscore.core.database.daily;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;

import ink.ziip.championshipscore.core.daily.stats.DailyMapStat;
import ink.ziip.championshipscore.core.database.SqlDialect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;

/** All counter changes share the transaction and row lock of the parent map upsert. */
public final class DailyMapMetrics {
    private static final Gson JSON = new Gson();
    private static final TypeToken<Map<String, Long>> COUNTERS = new TypeToken<>() {};
    private static final String KEY = " WHERE uuid=? AND game=? AND map=?";

    private DailyMapMetrics() {}

    static Map<String, Long> read(String json) throws SQLException {
        if (json == null || json.equals("{}")) return Map.of();
        try {
            return Map.copyOf(JSON.fromJson(json, COUNTERS));
        } catch (JsonParseException | NullPointerException malformed) {
            throw new SQLException("Invalid daily map metric counters", malformed);
        }
    }

    static void add(
            Connection connection,
            SqlDialect dialect,
            String uuid,
            String game,
            String map,
            Map<String, Long> delta)
            throws SQLException {
        if (delta.isEmpty()) return;
        // Only games contributing extra counters need this read-modify-write.
        String value = dialect == SqlDialect.POSTGRESQL ? "CAST(? AS JSONB)" : "?";
        try (var select =
                        connection.prepareStatement(
                                "SELECT metricsJson FROM daily_map_player_stats"
                                        + KEY
                                        + dialect.forUpdate());
                var update =
                        connection.prepareStatement(
                                "UPDATE daily_map_player_stats SET metricsJson=" + value + KEY)) {
            bindKey(select, 1, uuid, game, map);
            try (var result = select.executeQuery()) {
                if (!result.next()) throw new SQLException("Missing parent map statistics");
                var merged = DailyMapStat.mergeMetrics(read(result.getString(1)), delta);
                update.setString(1, JSON.toJson(merged));
            }
            bindKey(update, 2, uuid, game, map);
            update.executeUpdate();
        }
    }

    private static void bindKey(
            PreparedStatement statement, int start, String uuid, String game, String map)
            throws SQLException {
        statement.setString(start, uuid);
        statement.setString(start + 1, game);
        statement.setString(start + 2, map);
    }

    /** Run after upserting target rows and before deleting the source. */
    public static void mergeOnRename(
            Connection connection, SqlDialect dialect, String game, String oldMap, String newMap)
            throws SQLException {
        try (var select =
                connection.prepareStatement(
                        """
                        SELECT uuid, metricsJson FROM daily_map_player_stats
                        WHERE game=? AND map=? AND metricsJson IS NOT NULL AND metricsJson <> '{}'
                        """
                                + dialect.forUpdate())) {
            select.setString(1, game);
            select.setString(2, oldMap);
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    add(
                            connection,
                            dialect,
                            rows.getString(1),
                            game,
                            newMap,
                            read(rows.getString(2)));
                }
            }
        }
    }
}
