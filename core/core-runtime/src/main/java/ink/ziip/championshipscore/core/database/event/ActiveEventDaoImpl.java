package ink.ziip.championshipscore.core.database.event;

import com.google.gson.Gson;

import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.event.EventStateStore.ActiveEvent;
import ink.ziip.championshipscore.core.event.EventStateStore.EventGame;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

public final class ActiveEventDaoImpl implements ActiveEventDao {
    private static final Gson JSON = new Gson();
    private static final String INSERT =
            "INSERT INTO cc_active_event"
                + " (id,eventId,slug,title,archived,gamesJson,roundMultipliersJson,finaleJson,updatedAt)"
                + " VALUES (1,?,?,?,?,?,?,?,?)";
    private final ConnectionSource connections;

    public ActiveEventDaoImpl(ConnectionSource connections) {
        this.connections = connections;
    }

    @Override
    public ActiveEvent load() {
        try (Connection connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "SELECT"
                                    + " eventId,slug,title,archived,gamesJson,roundMultipliersJson,finaleJson"
                                    + " FROM cc_active_event WHERE id=1");
                var row = statement.executeQuery()) {
            if (!row.next()) return null;
            return new ActiveEvent(
                    row.getString("eventId"),
                    row.getString("slug"),
                    row.getString("title"),
                    row.getBoolean("archived"),
                    List.of(JSON.fromJson(row.getString("gamesJson"), EventGame[].class)),
                    List.of(JSON.fromJson(row.getString("roundMultipliersJson"), Double[].class)),
                    JSON.fromJson(row.getString("finaleJson"), FinaleOutcome.class));
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to read active event", failure);
        }
    }

    @Override
    public void save(ActiveEvent event) {
        write(event, true);
    }

    @Override
    public boolean insertIfAbsent(ActiveEvent event) {
        return write(event, false);
    }

    private boolean write(ActiveEvent event, boolean replace) {
        try (Connection connection = connections.open()) {
            SqlDialect dialect = SqlDialect.detect(connection);
            String suffix = "";
            if (replace)
                suffix =
                        dialect.isMySqlFamily()
                                ? " ON DUPLICATE KEY UPDATE"
                                      + " eventId=VALUES(eventId),slug=VALUES(slug),title=VALUES(title),archived=VALUES(archived),gamesJson=VALUES(gamesJson),roundMultipliersJson=VALUES(roundMultipliersJson),finaleJson=VALUES(finaleJson),updatedAt=VALUES(updatedAt)"
                                : " ON CONFLICT (id) DO UPDATE SET"
                                      + " eventId=excluded.eventId,slug=excluded.slug,title=excluded.title,archived=excluded.archived,gamesJson=excluded.gamesJson,roundMultipliersJson=excluded.roundMultipliersJson,finaleJson=excluded.finaleJson,updatedAt=excluded.updatedAt";
            try (PreparedStatement statement = connection.prepareStatement(INSERT + suffix)) {
                statement.setString(1, event.id());
                statement.setString(2, event.slug());
                statement.setString(3, event.title());
                statement.setBoolean(4, event.archived());
                statement.setString(5, JSON.toJson(event.games()));
                statement.setString(6, JSON.toJson(event.roundMultipliers()));
                statement.setString(7, event.finale() == null ? null : JSON.toJson(event.finale()));
                statement.setLong(8, System.currentTimeMillis());
                statement.executeUpdate();
                return true;
            } catch (SQLException failure) {
                if (!replace && dialect.isUniqueViolation(failure)) return false;
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to store active event", failure);
        }
    }

    @Override
    public boolean markArchived(String eventId) {
        try (Connection connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cc_active_event SET archived=TRUE,updatedAt=? WHERE id=1"
                                        + " AND eventId=?")) {
            statement.setLong(1, System.currentTimeMillis());
            statement.setString(2, eventId);
            return statement.executeUpdate() == 1;
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to archive active event", failure);
        }
    }

    @Override
    public boolean updateFinale(String eventId, FinaleOutcome outcome) {
        try (Connection connection = connections.open();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cc_active_event SET finaleJson=?,updatedAt=? WHERE id=1 AND"
                                        + " eventId=?")) {
            statement.setString(1, outcome == null ? null : JSON.toJson(outcome));
            statement.setLong(2, System.currentTimeMillis());
            statement.setString(3, eventId);
            return statement.executeUpdate() == 1;
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to persist active event finale", failure);
        }
    }
}
