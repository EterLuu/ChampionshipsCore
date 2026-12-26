package ink.ziip.championshipscore.core.database.event;

import com.google.gson.Gson;

import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.sql.SQLException;
import java.util.Arrays;

public final class VotePoolDaoImpl implements VotePoolDao {
    private static final Gson JSON = new Gson();
    private final ConnectionSource connections;

    public VotePoolDaoImpl(ConnectionSource connections) {
        this.connections = connections;
    }

    @Override
    public VotePoolOverride load() {
        try (var connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "SELECT restricted,gamesJson FROM cc_vote_pool WHERE id=1");
                var row = statement.executeQuery()) {
            if (!row.next()) return null;
            return new VotePoolOverride(
                    row.getBoolean("restricted"),
                    Arrays.asList(JSON.fromJson(row.getString("gamesJson"), GameTypeEnum[].class)));
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to read vote pool", failure);
        }
    }

    @Override
    public void save(VotePoolOverride pool) {
        try (var connection = connections.open()) {
            String suffix =
                    SqlDialect.detect(connection).isMySqlFamily()
                            ? " ON DUPLICATE KEY UPDATE"
                                  + " restricted=VALUES(restricted),gamesJson=VALUES(gamesJson),updatedAt=VALUES(updatedAt)"
                            : " ON CONFLICT (id) DO UPDATE SET"
                                  + " restricted=excluded.restricted,gamesJson=excluded.gamesJson,updatedAt=excluded.updatedAt";
            try (var statement =
                    connection.prepareStatement(
                            "INSERT INTO cc_vote_pool (id,restricted,gamesJson,updatedAt) VALUES"
                                    + " (1,?,?,?)"
                                    + suffix)) {
                statement.setBoolean(1, pool.restricted());
                statement.setString(2, JSON.toJson(pool.games()));
                statement.setLong(3, System.currentTimeMillis());
                statement.executeUpdate();
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to store vote pool", failure);
        }
    }

    @Override
    public void clear() {
        try (var connection = connections.open();
                var statement =
                        connection.prepareStatement("DELETE FROM cc_vote_pool WHERE id=1")) {
            statement.executeUpdate();
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to clear vote pool", failure);
        }
    }
}
