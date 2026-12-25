package ink.ziip.championshipscore.core.database.player;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult.Membership;
import ink.ziip.championshipscore.spi.player.entry.PlayerUuidMigration;

import org.jetbrains.annotations.Nullable;

import java.sql.*;
import java.util.*;

/**
 * Locks the two identity owners before updating display names and results in the caller's
 * transaction.
 */
final class PlayerIdentityRows {
    static final List<String> TABLES =
            List.of(
                    "players",
                    "team_members",
                    "player_points",
                    "daily_player_stats",
                    "daily_match_results",
                    "daily_player_records",
                    "daily_map_player_stats",
                    "daily_pkw_records");

    private PlayerIdentityRows() {}

    static void lockMigrationOwners(Connection db, PlayerUuidMigration player) throws SQLException {
        boolean source = false;
        boolean target = false;
        boolean matchingPlayer = false;
        boolean conflict = false;
        for (String table : List.of("players", "team_members")) {
            String sql =
                    "SELECT uuid, username FROM "
                            + table
                            + " WHERE LOWER(uuid) IN (?,?) ORDER BY uuid"
                            + SqlDialect.detect(db).forUpdate();
            try (var read = db.prepareStatement(sql)) {
                read.setString(1, player.fromUuid().toString());
                read.setString(2, player.toUuid().toString());
                try (var rows = read.executeQuery()) {
                    while (rows.next()) {
                        String raw = rows.getString(1);
                        if (player.fromUuid().toString().equalsIgnoreCase(raw)) {
                            source = true;
                        } else {
                            target = true;
                            if (!player.username().equalsIgnoreCase(rows.getString(2)))
                                conflict = true;
                            if (table.equals("players")) matchingPlayer = true;
                        }
                    }
                }
            }
        }
        // Only a completed migration may already own the target identity.
        if (target && (source || !matchingPlayer || conflict))
            throw new IllegalStateException("Player identity conflict for " + player.username());
    }

    static PlayerIdentityMigrationResult login(Connection db, String name, UUID uuid)
            throws SQLException {
        return apply(db, null, name, uuid, uuid);
    }

    static PlayerIdentityMigrationResult rename(
            Connection db, String oldName, String name, @Nullable UUID replacement)
            throws SQLException {
        // Historical results can outlive the person who used a name. Only an identity
        // or roster row may supply the source UUID of an approved rename.
        Set<UUID> sources = new LinkedHashSet<>();
        for (String table : List.of("players", "team_members")) {
            try (var read =
                    db.prepareStatement(
                            "SELECT uuid FROM "
                                    + table
                                    + " WHERE LOWER(username)=LOWER(?)"
                                    + SqlDialect.detect(db).forUpdate())) {
                read.setString(1, oldName);
                try (var rows = read.executeQuery()) {
                    while (rows.next()) sources.add(UUID.fromString(rows.getString(1)));
                }
            }
        }
        if (sources.size() > 1) return conflict(name, replacement);
        UUID source = sources.isEmpty() ? replacement : sources.iterator().next();
        if (source == null)
            return PlayerIdentityMigrationResult.failed(
                    name, null, MessageConfig.logText("logs.database.player.old-uuid-missing"));
        return apply(db, oldName, name, source, replacement == null ? source : replacement);
    }

    private static PlayerIdentityMigrationResult apply(
            Connection db, @Nullable String oldName, String name, UUID source, UUID target)
            throws SQLException {
        boolean hasPlayer = false;
        Membership membership = null;
        for (String table : List.of("players", "team_members")) {
            boolean player = table.equals("players");
            String columns = player ? "uuid, username" : "uuid, username, teamId, isSubstitute";
            try (var read =
                    db.prepareStatement(
                            "SELECT "
                                    + columns
                                    + " FROM "
                                    + table
                                    + " WHERE uuid IN (?,?) OR LOWER(username)=LOWER(?)"
                                    + SqlDialect.detect(db).forUpdate())) {
                read.setString(1, source.toString());
                read.setString(2, target.toString());
                read.setString(3, name);
                try (var rows = read.executeQuery()) {
                    while (rows.next()) {
                        var uuid = UUID.fromString(rows.getString("uuid"));
                        var stored = rows.getString("username");
                        if (!uuid.equals(source)
                                || oldName != null
                                        && !oldName.equalsIgnoreCase(stored)
                                        && !name.equalsIgnoreCase(stored))
                            return conflict(name, target);
                        if (player) {
                            if (hasPlayer) return conflict(name, target);
                            hasPlayer = true;
                        } else {
                            if (membership != null) return conflict(name, target);
                            membership =
                                    new Membership(
                                            rows.getInt("teamId"), rows.getBoolean("isSubstitute"));
                        }
                    }
                }
            }
        }
        if (!hasPlayer) insert(db, target, name);
        boolean changed = !hasPlayer;
        int points = 0;
        for (String table : TABLES) {
            int rows = update(db, table, source, target, name, false);
            if (table.equals("player_points")) points = rows;
            changed |= rows > 0;
        }
        return new PlayerIdentityMigrationResult(
                name,
                target,
                source.equals(target) ? Set.of() : Set.of(source),
                membership,
                points,
                changed,
                true,
                null);
    }

    private static PlayerIdentityMigrationResult conflict(String username, @Nullable UUID uuid) {
        return PlayerIdentityMigrationResult.failed(
                username,
                uuid,
                MessageConfig.logText("logs.database.player.identity-conflict", username));
    }

    static int update(
            Connection db, String table, UUID source, UUID target, String name, boolean maintenance)
            throws SQLException {
        // Maintenance must match the same UUID spellings as the owner locks. Live logins use the
        // index.
        String key = maintenance ? "LOWER(uuid)" : "uuid";
        var dialect = SqlDialect.detect(db);
        try (var statement =
                db.prepareStatement(
                        "UPDATE "
                                + table
                                + " SET uuid=?, username=? WHERE "
                                + key
                                + "=? AND ("
                                + dialect.binaryNotEquals("uuid")
                                + " OR "
                                + dialect.binaryNotEquals("username")
                                + ")")) {
            statement.setString(1, target.toString());
            statement.setString(2, name);
            statement.setString(3, source.toString());
            statement.setString(4, target.toString());
            statement.setString(5, name);
            return statement.executeUpdate();
        }
    }

    static void insert(Connection db, UUID id, String name) throws SQLException {
        try (var statement =
                db.prepareStatement("INSERT INTO players (uuid, username) VALUES (?,?)")) {
            statement.setString(1, id.toString());
            statement.setString(2, name);
            statement.executeUpdate();
        }
    }
}
