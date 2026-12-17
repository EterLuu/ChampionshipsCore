package ink.ziip.championshipscore.core.database.player;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.entry.PlayerEntry;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.spi.player.entry.PlayerUnknownRemovalResult;
import ink.ziip.championshipscore.spi.player.entry.PlayerUuidMigration;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public class PlayerDaoImpl implements PlayerDao {
    private final RuntimePlugin plugin;

    public PlayerDaoImpl(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean hasIdentity(@NotNull UUID uuid, @NotNull String name) {
        try (Connection connection = plugin.getDatabaseManager().getConnection();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT 1
                                FROM players
                                WHERE uuid=? OR LOWER(username)=LOWER(?)
                                LIMIT 1
                                """)) {
            statement.setString(1, uuid.toString());
            statement.setString(2, name);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        } catch (SQLException failure) {
            logFailure(MessageConfig.logText("logs.database.player.has-identity-1"), failure);
            throw new IllegalStateException("Unable to verify formal player identity", failure);
        }
    }

    @Override
    @Nullable
    public PlayerEntry getPlayer(UUID uuid) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            SELECT id, uuid, username
                            FROM players
                            WHERE uuid=?
                            """)) {
                statement.setString(1, uuid.toString());
                final ResultSet resultSet = statement.executeQuery();
                if (resultSet.next()) {
                    return PlayerEntry.builder()
                            .id(resultSet.getInt("id"))
                            .uuid(UUID.fromString(resultSet.getString("uuid")))
                            .name(resultSet.getString("username"))
                            .build();
                }
                return null;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.player.get-player-1"), exception);
            return null;
        }
    }

    @Override
    @Nullable
    public PlayerEntry getPlayer(String name) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            SELECT id, uuid, username
                            FROM players
                            WHERE LOWER(username)=LOWER(?)
                            """)) {
                statement.setString(1, name);
                final ResultSet resultSet = statement.executeQuery();
                if (resultSet.next()) {
                    return PlayerEntry.builder()
                            .id(resultSet.getInt("id"))
                            .uuid(UUID.fromString(resultSet.getString("uuid")))
                            .name(resultSet.getString("username"))
                            .build();
                }
                return null;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.player.get-player-2"), exception);
            return null;
        }
    }

    @Override
    public @NotNull List<PlayerEntry> getPlayerList() {
        try (Connection connection = plugin.getDatabaseManager().getConnection();
                PreparedStatement statement =
                        connection.prepareStatement(
                                """
                                SELECT id, uuid, username
                                FROM players
                                ORDER BY LOWER(username), username
                                """);
                ResultSet resultSet = statement.executeQuery()) {
            List<PlayerEntry> players = new ArrayList<>();
            while (resultSet.next()) {
                players.add(
                        PlayerEntry.builder()
                                .id(resultSet.getInt("id"))
                                .uuid(UUID.fromString(resultSet.getString("uuid")))
                                .name(resultSet.getString("username"))
                                .build());
            }
            return players;
        } catch (SQLException | IllegalArgumentException exception) {
            logFailure(MessageConfig.logText("logs.database.player.get-player-list-1"), exception);
            return List.of();
        }
    }

    @Override
    @NotNull
    public PlayerUnknownRemovalResult removeUnknown(@NotNull Set<UUID> allowedUuids) {
        if (allowedUuids == null) {
            throw new IllegalArgumentException(
                    "Core unknown removal requires a non-null allowed UUID set");
        }
        for (UUID allowedUuid : allowedUuids) {
            if (allowedUuid == null) {
                throw new IllegalArgumentException(
                        "Core unknown removal requires a non-null allowed UUID set");
            }
        }
        Set<UUID> allowed = Set.copyOf(allowedUuids);
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                Set<UUID> examinedUuids = new LinkedHashSet<>();
                Set<UUID> unknownUuids = new LinkedHashSet<>();
                for (String table : PlayerIdentityRows.TABLES)
                    collectUuids(connection, table, allowed, examinedUuids, unknownUuids);

                Map<String, Integer> removedRowsByTable = new LinkedHashMap<>();
                List<UUID> removals = List.copyOf(unknownUuids);
                for (String table : PlayerIdentityRows.TABLES)
                    removedRowsByTable.put(table, deleteUuids(connection, table, removals));

                connection.commit();
                return new PlayerUnknownRemovalResult(
                        examinedUuids.size(), unknownUuids, removedRowsByTable);
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            } finally {
                try {
                    connection.setAutoCommit(previousAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException | RuntimeException failure) {
            logFailure(MessageConfig.logText("logs.database.player.remove-unknown-1"), failure);
            throw new IllegalStateException("Core unknown player removal failed", failure);
        }
    }

    private static int deleteUuids(Connection connection, String table, List<UUID> uuids)
            throws SQLException {
        int removed = 0;
        for (int offset = 0; offset < uuids.size(); offset += 256) {
            var batch = uuids.subList(offset, Math.min(offset + 256, uuids.size()));
            String placeholders =
                    String.join(",", java.util.Collections.nCopies(batch.size(), "?"));
            try (var delete =
                    connection.prepareStatement(
                            "DELETE FROM " + table + " WHERE uuid IN (" + placeholders + ")")) {
                for (int i = 0; i < batch.size(); i++)
                    delete.setString(i + 1, batch.get(i).toString());
                removed += delete.executeUpdate();
            }
        }
        return removed;
    }

    private static void collectUuids(
            @NotNull Connection connection,
            @NotNull String table,
            @NotNull Set<UUID> allowedUuids,
            @NotNull Set<UUID> examinedUuids,
            @NotNull Set<UUID> unknownUuids)
            throws SQLException {
        try (PreparedStatement statement =
                        connection.prepareStatement(
                                "SELECT uuid FROM "
                                        + table
                                        + " ORDER BY uuid"
                                        + SqlDialect.detect(connection).forUpdate());
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(resultSet.getString(1));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalStateException(
                            "Core table " + table + " contains an invalid player UUID", exception);
                }
                if (!examinedUuids.add(uuid)) continue;
                if (!allowedUuids.contains(uuid)) unknownUuids.add(uuid);
            }
        }
    }

    @Override
    @NotNull
    public PlayerIdentityMigrationResult synchronizeIdentity(
            @NotNull String name, @NotNull UUID currentUuid) {
        var database = plugin.getDatabaseManager();
        try (Connection connection = database.getConnection()) {
            var dialect = SqlDialect.detect(connection);
            connection.setTransactionIsolation(database.identityTransactionIsolation());
            connection.setAutoCommit(false);
            for (int attempt = 1; ; attempt++) {
                PlayerIdentityMigrationResult result;
                try {
                    result = PlayerIdentityRows.login(connection, name, currentUuid);
                } catch (SQLException | RuntimeException failure) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                        throw failure;
                    }
                    // Deadlock or competing unique-key insert. Re-read the entire identity
                    // after rollback. Never replay an uncertain commit or an unrelated failure.
                    if (!(failure instanceof SQLException sql)
                            || (!dialect.isRetryableConflict(sql)
                                    && !dialect.isUniqueViolation(sql))
                            || attempt >= 4) throw failure;
                    try {
                        Thread.sleep(ThreadLocalRandom.current().nextLong(5, 20L * attempt));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        failure.addSuppressed(interrupted);
                        throw failure;
                    }
                    continue;
                }
                connection.commit();
                return result;
            }
        } catch (SQLException | RuntimeException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.player.synchronize-identity-1"),
                    exception);
            return PlayerIdentityMigrationResult.failed(
                    name,
                    currentUuid,
                    exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    @Override
    @NotNull
    public PlayerIdentityMigrationResult migrateNameChange(
            @NotNull String oldName, @NotNull String newName, @Nullable UUID replacementUuid) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            connection.setAutoCommit(false);
            try {
                var result =
                        PlayerIdentityRows.rename(connection, oldName, newName, replacementUuid);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    exception.addSuppressed(rollbackFailure);
                }
                throw exception;
            }
        } catch (SQLException | RuntimeException exception) {
            logFailure(
                    MessageConfig.logText("logs.database.player.migrate-name-change-1"), exception);
            return PlayerIdentityMigrationResult.failed(
                    newName,
                    replacementUuid,
                    exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    @Override
    public int migrateIdentities(@NotNull List<PlayerUuidMigration> players) {
        validateIdentityMigrations(players);
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            connection.setAutoCommit(false);
            try {
                Map<PlayerUuidMigration, UUID> temporaryUuids = new LinkedHashMap<>();
                for (PlayerUuidMigration player : players) {
                    assertNoMigrationCollisions(connection, player);
                    temporaryUuids.put(player, UUID.randomUUID());
                }

                int changed = 0;
                // Moving every source to a temporary UUID first also makes a rare
                // cross-player UUID overlap safe and keeps the whole switch atomic.
                for (Map.Entry<PlayerUuidMigration, UUID> entry : temporaryUuids.entrySet()) {
                    changed +=
                            updateIdentityRows(
                                    connection,
                                    entry.getKey().fromUuid(),
                                    entry.getValue(),
                                    entry.getKey().username());
                }
                for (Map.Entry<PlayerUuidMigration, UUID> entry : temporaryUuids.entrySet()) {
                    changed +=
                            updateIdentityRows(
                                    connection,
                                    entry.getValue(),
                                    entry.getKey().toUuid(),
                                    entry.getKey().username());
                    changed += normalizeIdentityRows(connection, entry.getKey());
                }

                connection.commit();
                return changed;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (SQLException | RuntimeException failure) {
            logFailure(MessageConfig.logText("logs.database.player.migrate-identities-1"), failure);
            throw new IllegalStateException("Core player identity migration failed", failure);
        }
    }

    private static void validateIdentityMigrations(List<PlayerUuidMigration> players) {
        Set<UUID> sources = new HashSet<>();
        Set<UUID> targets = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (PlayerUuidMigration player : players) {
            if (player == null || !player.username().matches("[A-Za-z0-9_]{3,16}")) {
                throw new IllegalArgumentException(
                        "Invalid Minecraft username in identity migration");
            }
            if (player.fromUuid().equals(player.toUuid())) {
                throw new IllegalArgumentException(
                        "Identity migration source and target are equal for " + player.username());
            }
            if (!sources.add(player.fromUuid())
                    || !targets.add(player.toUuid())
                    || !names.add(player.username().toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException(
                        "Identity migration contains duplicate players or UUIDs");
            }
        }
    }

    private static void assertNoMigrationCollisions(
            Connection connection, PlayerUuidMigration player) throws SQLException {
        // Master rows cannot be merged without guessing which account/team owns the data.
        for (String table : List.of("players", "team_members")) {
            if (hasRows(connection, table, player.fromUuid())
                    && hasRows(connection, table, player.toUuid())) {
                throw new IllegalStateException(
                        "Player identity conflict in " + table + " for " + player.username());
            }
        }
        assertNoCompositeCollision(connection, "daily_player_stats", player, "s.game=t.game");
        assertNoCompositeCollision(
                connection, "daily_match_results", player, "s.matchId=t.matchId");
        assertNoCompositeCollision(
                connection,
                "daily_player_records",
                player,
                "s.game=t.game AND s.map=t.map AND s.mapRevision=t.mapRevision AND"
                        + " s.rulesHash=t.rulesHash AND s.recordType=t.recordType AND"
                        + " s.recordRank=t.recordRank");
        assertNoCompositeCollision(
                connection, "daily_map_player_stats", player, "s.game=t.game AND s.map=t.map");
        assertNoCompositeCollision(
                connection,
                "daily_pkw_records",
                player,
                "s.map=t.map AND s.recordType=t.recordType");
    }

    private static boolean hasRows(Connection connection, String table, UUID uuid)
            throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement(
                        "SELECT 1 FROM "
                                + table
                                + " WHERE uuid=? LIMIT 1"
                                + SqlDialect.detect(connection).forUpdate())) {
            statement.setString(1, uuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    private static void assertNoCompositeCollision(
            Connection connection, String table, PlayerUuidMigration player, String matchingKey)
            throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement(
                        "SELECT 1 FROM "
                                + table
                                + " s JOIN "
                                + table
                                + " t ON "
                                + matchingKey
                                + " WHERE s.uuid=? AND t.uuid=? LIMIT 1"
                                + SqlDialect.detect(connection).forUpdate())) {
            statement.setString(1, player.fromUuid().toString());
            statement.setString(2, player.toUuid().toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    throw new IllegalStateException(
                            "Player history conflict in " + table + " for " + player.username());
                }
            }
        }
    }

    private static int updateIdentityRows(
            Connection connection, UUID fromUuid, UUID toUuid, String username)
            throws SQLException {
        int changed = 0;
        for (String table : PlayerIdentityRows.TABLES)
            changed += PlayerIdentityRows.update(connection, table, fromUuid, toUuid, username);
        return changed;
    }

    private static int normalizeIdentityRows(Connection connection, PlayerUuidMigration player)
            throws SQLException {
        int changed =
                updateIdentityRows(connection, player.toUuid(), player.toUuid(), player.username());
        if (!hasRows(connection, "players", player.toUuid())) {
            PlayerIdentityRows.insert(connection, player.toUuid(), player.username());
            changed++;
        }
        return changed;
    }

    private void logFailure(String operation, Throwable exception) {
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        LogText.formatModuleLog(
                                "Database",
                                MessageConfig.logText("logs.database.player.log-failure-1"),
                                MessageConfig.logText(
                                        "logs.database.player.log-failure-2", operation)),
                        exception);
    }
}
