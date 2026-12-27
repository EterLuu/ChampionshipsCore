package ink.ziip.championshipscore.core.database;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Version-controlled schema upgrades. The applied version set lives in {@code
 * cc_schema_migrations}; on every boot the controller applies pending migrations in ascending
 * version order, each inside its own transaction together with its version record. Never edit or
 * reorder an existing migration: append a new one with the next version number.
 */
public final class DatabaseMigrationController {
    private static final String VERSION_TABLE = "cc_schema_migrations";

    /** Ordered registry; versions must stay gapless and unique (asserted by unit test). */
    static final List<DatabaseMigration> MIGRATIONS =
            List.of(
                    new DatabaseMigration(
                            1, "baseline-schema", DatabaseMigrationController::applyBaselineSchema),
                    new DatabaseMigration(
                            2,
                            "player-points-transaction-id",
                            connection -> {
                                ensureColumn(
                                        connection,
                                        "player_points",
                                        "transactionId",
                                        "VARCHAR(36) NULL");
                                ensureUniqueIndex(
                                        connection,
                                        "player_points",
                                        "transactionId",
                                        "uq_player_points_transaction_id",
                                        false);
                            }),
                    new DatabaseMigration(
                            3,
                            "identity-unique-indexes",
                            connection -> {
                                for (String table : List.of("players", "team_members"))
                                    for (String column : List.of("uuid", "username"))
                                        ensureUniqueIndex(
                                                connection,
                                                table,
                                                column,
                                                "uq_" + table + "_" + column,
                                                true);
                            }),
                    new DatabaseMigration(
                            4,
                            "shared-data-unique-indexes",
                            connection -> {
                                ensureUniqueIndex(
                                        connection, "teams", "name", "uq_teams_name", true);
                                ensureUniqueIndex(
                                        connection,
                                        "teams",
                                        "colorName",
                                        "uq_teams_color_name",
                                        true);
                                ensureUniqueIndex(
                                        connection,
                                        "game_status",
                                        "game",
                                        "uq_game_status_game",
                                        true);
                            }),
                    new DatabaseMigration(
                            5,
                            "daily-stats-columns",
                            db -> {
                                ensureCounters(
                                        db,
                                        "daily_player_stats",
                                        "lineCount",
                                        "completedTasks",
                                        "maxCompletedTasks");
                                ensureCounters(
                                        db, "daily_match_results", "lineCount", "completedTasks");
                            }),
                    new DatabaseMigration(
                            6,
                            "remote-bingo-owner-instance",
                            connection ->
                                    ensureColumn(
                                            connection,
                                            "remote_bingo_matches",
                                            "ownerInstance",
                                            "VARCHAR(128) NULL")),
                    new DatabaseMigration(
                            7,
                            "daily-map-player-stats",
                            connection -> installSchema(connection, "daily_map_player_stats")),
                    new DatabaseMigration(
                            8,
                            "daily-parkour-warrior-columns",
                            db ->
                                    ensureCounters(
                                            db, "daily_map_player_stats", "maxStars", "finishes")),
                    new DatabaseMigration(
                            9,
                            "daily-parkour-warrior-composite-records",
                            connection -> installSchema(connection, "daily_pkw_records")),
                    new DatabaseMigration(
                            10,
                            "daily-remove-legacy-pkw-fastest-finish",
                            connection ->
                                    execute(
                                            connection,
                                            "DELETE FROM daily_player_records WHERE game ="
                                                    + " 'ParkourWarrior' AND recordType ="
                                                    + " 'PKW_FASTEST_FINISH'")),
                    new DatabaseMigration(
                            11,
                            "daily-record-top-three",
                            connection -> {
                                ensureColumn(
                                        connection,
                                        "daily_player_records",
                                        "recordRank",
                                        "TINYINT NOT NULL DEFAULT 1");
                                ensurePrimaryKeyContains(
                                        connection,
                                        "daily_player_records",
                                        "recordRank",
                                        "`uuid`, `game`, `map`, `mapRevision`, `rulesHash`,"
                                                + " `recordType`, `recordRank`");
                            }),
                    new DatabaseMigration(
                            12,
                            "minecraft-identity-mode",
                            connection -> {
                                execute(
                                        connection,
                                        """
                                        CREATE TABLE IF NOT EXISTS cc_identity_settings (
                                            id SMALLINT PRIMARY KEY CHECK (id = 1),
                                            mode VARCHAR(32) NOT NULL DEFAULT 'SERVER_UUID'
                                                CHECK (mode IN ('SERVER_UUID','CUSTOM_UUID')),
                                            updatedAt BIGINT NOT NULL
                                        )
                                        """);
                                execute(
                                        connection,
                                        SqlDialect.detect(connection).isMySqlFamily()
                                                ? "INSERT IGNORE INTO cc_identity_settings (id,"
                                                        + " mode, updatedAt) VALUES (1,"
                                                        + " 'SERVER_UUID', 0)"
                                                : "INSERT INTO cc_identity_settings (id, mode,"
                                                        + " updatedAt) VALUES (1, 'SERVER_UUID', 0)"
                                                        + " ON CONFLICT (id) DO NOTHING");
                            }),
                    new DatabaseMigration(
                            13,
                            "remove-obsolete-identity-mode",
                            connection ->
                                    execute(
                                            connection,
                                            "DROP TABLE IF EXISTS cc_identity_settings")),
                    new DatabaseMigration(
                            14,
                            "laser-showdown-daily-combat-stats",
                            db ->
                                    ensureCounters(
                                            db,
                                            "daily_map_player_stats",
                                            "laserGames",
                                            "laserKills",
                                            "laserEnemyHits",
                                            "laserHeadHits",
                                            "laserSniperLives",
                                            "laserRifleLives",
                                            "laserSmgLives",
                                            "laserMachineLives",
                                            "laserShotgunLives")),
                    new DatabaseMigration(
                            15,
                            "event-substitute-members",
                            connection ->
                                    ensureColumn(
                                            connection,
                                            "team_members",
                                            "isSubstitute",
                                            "BOOLEAN NOT NULL DEFAULT FALSE")),
                    new DatabaseMigration(
                            16,
                            "score-run-identity",
                            DatabaseMigrationController::migrateScoreRuns),
                    new DatabaseMigration(
                            17,
                            "remote-bingo-worker-release",
                            DatabaseMigrationController::migrateRemoteBingoRelease),
                    new DatabaseMigration(
                            18,
                            "team-roster-index",
                            connection ->
                                    ensureIndex(
                                            connection,
                                            "team_members",
                                            "idx_team_members_team_id",
                                            "teamId")),
                    new DatabaseMigration(
                            19, "map-registry", connection -> installSchema(connection, "cc_maps")),
                    new DatabaseMigration(
                            20,
                            "daily-game-metrics",
                            connection ->
                                    ensureColumn(
                                            connection,
                                            "daily_map_player_stats",
                                            "metricsJson",
                                            switch (SqlDialect.detect(connection)) {
                                                case POSTGRESQL ->
                                                        "JSONB NOT NULL DEFAULT '{}'::jsonb";
                                                case SQLITE -> "TEXT NOT NULL DEFAULT '{}'";
                                                default -> "LONGTEXT NULL";
                                            })),
                    new DatabaseMigration(
                            21,
                            "event-and-chat-state",
                            connection -> {
                                installSchema(connection, "cc_active_event");
                                installSchema(connection, "cc_public_chat_mutes");
                            }),
                    new DatabaseMigration(
                            22,
                            "team-entrant-kind",
                            connection ->
                                    ensureColumn(
                                            connection,
                                            "teams",
                                            "entrantKind",
                                            switch (SqlDialect.detect(connection)) {
                                                case SQLITE -> "TEXT NOT NULL DEFAULT 'HUMAN'";
                                                default -> "VARCHAR(16) NOT NULL DEFAULT 'HUMAN'";
                                            })),
                    new DatabaseMigration(
                            23,
                            "event-finale-outcome",
                            connection ->
                                    ensureColumn(
                                            connection,
                                            "cc_active_event",
                                            "finaleJson",
                                            "TEXT NULL")),
                    new DatabaseMigration(
                            24,
                            "vote-pool-state",
                            connection -> installSchema(connection, "cc_vote_pool")),
                    new DatabaseMigration(
                            25,
                            "frostbite-showdown-name",
                            DatabaseMigrationController::renameFrostbiteShowdown));

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Every stored game name must change together: JSON readers drop unknown enum names. */
    private static void renameFrostbiteShowdown(Connection connection) throws SQLException {
        String former = GameTypeEnum.LEGACY_FROSTBITE_SHOWDOWN;
        String current = GameTypeEnum.FrostbiteShowdown.name();
        for (String table :
                List.of(
                        "player_points",
                        "game_status",
                        "daily_player_stats",
                        "daily_match_results",
                        "daily_player_records",
                        "daily_map_player_stats",
                        "cc_maps"))
            replaceName(
                    connection, "UPDATE " + table + " SET game=? WHERE game=?", current, former);
        for (String table : List.of("cc_active_event", "cc_vote_pool"))
            replaceName(
                    connection,
                    "UPDATE " + table + " SET gamesJson=REPLACE(gamesJson,?,?)",
                    '"' + former + '"',
                    '"' + current + '"');
    }

    private static void replaceName(Connection connection, String sql, String first, String second)
            throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, first);
            statement.setString(2, second);
            statement.executeUpdate();
        }
    }

    private static void migrateRemoteBingoRelease(Connection connection) throws SQLException {
        String table = "remote_bingo_matches";
        ensureColumn(connection, table, "lastEventSeq", "BIGINT NOT NULL DEFAULT 0");
        // NULL identifies only legacy rows, even if a partially applied migration is retried.
        ensureColumn(connection, table, "workerReleased", "BOOLEAN NULL DEFAULT NULL");
        try (var statement = connection.createStatement()) {
            statement.executeUpdate(
                    """
                    UPDATE remote_bingo_matches AS m
                    SET lastEventSeq=COALESCE((
                        SELECT MAX(i.eventSeq) FROM remote_bingo_inbox i
                        WHERE i.matchId=m.matchId AND i.epoch=m.epoch
                    ), 0), workerReleased=(state IN ('FINISHED','ABORTED'))
                    WHERE workerReleased IS NULL
                    """);
            switch (SqlDialect.detect(connection)) {
                case MYSQL, MARIADB ->
                        statement.execute(
                                "ALTER TABLE remote_bingo_matches MODIFY workerReleased BOOLEAN NOT"
                                        + " NULL DEFAULT FALSE");
                case POSTGRESQL ->
                        statement.execute(
                                "ALTER TABLE remote_bingo_matches ALTER COLUMN workerReleased SET"
                                    + " DEFAULT FALSE, ALTER COLUMN workerReleased SET NOT NULL");
                case SQLITE -> {
                    if (!requiredWithDefault(connection, table, "workerReleased"))
                        rebuildSQLite(connection, table);
                }
            }
            ensureIndex(
                    connection,
                    table,
                    "idx_remote_bingo_outstanding",
                    "ownerInstance, workerReleased");
        }
    }

    private static void migrateScoreRuns(Connection connection) throws SQLException {
        ensureColumn(connection, "game_status", "runId", "CHAR(36) NULL");
        ensureColumn(connection, "player_points", "runId", "CHAR(36) NULL");
        ensureColumn(connection, "player_points", "testRun", "BOOLEAN NOT NULL DEFAULT FALSE");
        ensureUniqueIndex(connection, "game_status", "runId", "uq_game_status_run", false);
        try (var statement = connection.createStatement()) {
            ensureIndex(connection, "player_points", "idx_player_points_run", "runId");
            try (var rows =
                            statement.executeQuery(
                                    "SELECT game FROM game_status WHERE runId IS NULL");
                    var update =
                            connection.prepareStatement(
                                    "UPDATE game_status SET runId=? WHERE game=? AND runId IS"
                                            + " NULL")) {
                while (rows.next()) {
                    var game = rows.getString(1);
                    update.setString(1, GameStatusEntry.legacyRunId(game).toString());
                    update.setString(2, game);
                    update.addBatch();
                }
                update.executeBatch();
            }
            // Negative team ids belong to transient teams. Formal teams use positive auto-increment
            // ids.
            statement.executeUpdate(
                    "UPDATE player_points SET testRun=TRUE WHERE teamId < 0 AND runId IS NULL");
            statement.executeUpdate(
                    """
                    UPDATE player_points SET runId=(
                        SELECT s.runId FROM game_status s WHERE s.game=player_points.game
                    ) WHERE valid=1 AND runId IS NULL AND testRun=FALSE
                    """);
        }
    }

    private final RuntimePlugin plugin;

    public DatabaseMigrationController(@NotNull RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    /** Applies every pending migration; throws so a failed schema blocks startup, as before. */
    public void migrate(@NotNull Connection connection) throws SQLException {
        execute(
                connection,
                "CREATE TABLE IF NOT EXISTS "
                        + VERSION_TABLE
                        + " (version INT NOT NULL PRIMARY KEY, name VARCHAR(128) NOT NULL,"
                        + " appliedAt BIGINT NOT NULL)"
                        + (SqlDialect.detect(connection).isMySqlFamily()
                                ? " ENGINE = InnoDB DEFAULT CHARSET = utf8mb4"
                                : ""));
        Set<Integer> applied = new HashSet<>();
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT version FROM " + VERSION_TABLE)) {
            while (result.next()) applied.add(result.getInt(1));
        }
        for (DatabaseMigration migration : MIGRATIONS) {
            if (applied.contains(migration.version())) continue;
            apply(connection, migration);
        }
    }

    private void apply(@NotNull Connection connection, @NotNull DatabaseMigration migration)
            throws SQLException {
        long startedAt = System.currentTimeMillis();
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            // Acquire SQLite's writer lock before taking a schema read snapshot.
            if (SqlDialect.detect(connection) == SqlDialect.SQLITE)
                execute(connection, "UPDATE " + VERSION_TABLE + " SET version=version WHERE 0");
            migration.body().apply(connection);
            boolean mysql = SqlDialect.detect(connection).isMySqlFamily();
            String insert =
                    (mysql ? "INSERT IGNORE" : "INSERT")
                            + " INTO "
                            + VERSION_TABLE
                            + " (version, name, appliedAt) VALUES (?, ?, ?)"
                            + (mysql ? "" : " ON CONFLICT (version) DO NOTHING");
            try (var statement = connection.prepareStatement(insert)) {
                statement.setInt(1, migration.version());
                statement.setString(2, migration.name());
                statement.setLong(3, System.currentTimeMillis());
                statement.executeUpdate();
            }
            connection.commit();
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "Database",
                                    MessageConfig.logText("logs.database.migration.tag"),
                                    MessageConfig.logText(
                                            "logs.database.migration.completed",
                                            migration.version(),
                                            migration.name(),
                                            System.currentTimeMillis() - startedAt)));
        } catch (Exception exception) {
            connection.rollback();
            throw new IllegalStateException(
                    "Schema migration v"
                            + migration.version()
                            + " ("
                            + migration.name()
                            + ") failed",
                    exception);
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }

    /**
     * Fresh installs get the full current schema; existing installs only see the no-op IF NOT
     * EXISTS.
     */
    private static void applyBaselineSchema(@NotNull Connection connection) throws SQLException {

        installSchema(connection, null);
    }

    /** Baselines keep a table and its separate index statements together. */
    private static void installSchema(Connection connection, String table) throws SQLException {
        var dialect = SqlDialect.detect(connection);
        String path =
                switch (dialect) {
                    case POSTGRESQL -> "/database/schema-postgresql.sql";
                    case SQLITE -> "/database/schema-sqlite.sql";
                    default -> "/database/schema.sql";
                };
        try (InputStream schema = DatabaseMigrationController.class.getResourceAsStream(path)) {
            if (schema == null) throw new IOException("Missing " + path);
            String raw =
                    new String(schema.readAllBytes(), StandardCharsets.UTF_8)
                            .replaceAll("(?m)^--.*$", "");
            boolean selected = table == null;
            boolean found = false;
            boolean existing = false;
            for (String part : raw.split(";")) {
                String sql = part.strip();
                if (sql.startsWith("CREATE TABLE IF NOT EXISTS ")) {
                    String name =
                            sql.substring("CREATE TABLE IF NOT EXISTS ".length())
                                    .split("\\s+", 2)[0]
                                    .replace("`", "");
                    selected = table == null || table.equals(name);
                    found |= selected;
                    if (selected && table == null && !dialect.isMySqlFamily()) {
                        // On an unversioned legacy table the columns referenced by a baseline
                        // index may not exist yet. Later migrations install the upgraded indexes.
                        try (var columns = columns(connection, name, null)) {
                            existing = columns.next();
                        }
                    }
                } else if (existing && sql.startsWith("CREATE")) {
                    continue;
                }
                if (selected && !sql.isEmpty()) execute(connection, sql);
            }
            if (!found) throw new SQLException("Missing schema for " + table);
        } catch (IOException exception) {
            throw new SQLException("Cannot read " + path, exception);
        }
    }

    private static String schema(Connection connection) throws SQLException {
        return SqlDialect.detect(connection) == SqlDialect.POSTGRESQL
                ? connection.getSchema()
                : null;
    }

    private static String identifier(Connection connection, String name) throws SQLException {
        return SqlDialect.detect(connection) == SqlDialect.POSTGRESQL
                ? name.toLowerCase(java.util.Locale.ROOT)
                : name;
    }

    private static ResultSet columns(Connection connection, String table, String column)
            throws SQLException {
        return connection
                .getMetaData()
                .getColumns(
                        connection.getCatalog(),
                        schema(connection),
                        identifier(connection, table),
                        column == null ? null : identifier(connection, column));
    }

    private static boolean requiredWithDefault(Connection connection, String table, String column)
            throws SQLException {
        try (var rows = columns(connection, table, column)) {
            return rows.next()
                    && rows.getInt("NULLABLE") == java.sql.DatabaseMetaData.columnNoNulls
                    && rows.getString("COLUMN_DEF") != null;
        }
    }

    /** SQLite requires a transactional table rebuild to change a primary key or NOT NULL. */
    private static void rebuildSQLite(Connection connection, String table) throws SQLException {
        List<String> fields = new ArrayList<>();
        try (var rows = columns(connection, table, null)) {
            while (rows.next()) fields.add(SqlDialect.SQLITE.quote(rows.getString("COLUMN_NAME")));
        }
        String names = String.join(", ", fields);
        execute(connection, "ALTER TABLE " + table + " RENAME TO " + table + "_legacy");
        installSchema(connection, table);
        execute(
                connection,
                "INSERT INTO "
                        + table
                        + " ("
                        + names
                        + ") SELECT "
                        + names
                        + " FROM "
                        + table
                        + "_legacy");
        execute(connection, "DROP TABLE " + table + "_legacy");
        // Index names previously belonged to the renamed table.
        installSchema(connection, table);
    }

    private static void ensureCounters(Connection db, String table, String... columns)
            throws SQLException {
        for (String column : columns) ensureColumn(db, table, column, "BIGINT NOT NULL DEFAULT 0");
    }

    private static void ensureColumn(
            @NotNull Connection connection,
            @NotNull String table,
            @NotNull String column,
            @NotNull String definition)
            throws SQLException {
        if (hasColumn(connection, table, column)) return;
        var dialect = SqlDialect.detect(connection);
        if (!dialect.isMySqlFamily()) definition = definition.replace("TINYINT", "SMALLINT");
        create(
                connection,
                "ALTER TABLE %s ADD COLUMN %s %s"
                        .formatted(dialect.quote(table), dialect.quote(column), definition),
                () -> hasColumn(connection, table, column));
    }

    private static boolean hasColumn(Connection connection, String table, String column)
            throws SQLException {
        try (var rows = columns(connection, table, column)) {
            while (rows.next())
                if (table.equalsIgnoreCase(rows.getString("TABLE_NAME"))
                        && column.equalsIgnoreCase(rows.getString("COLUMN_NAME"))) return true;
            return false;
        }
    }

    private static void ensureIndex(Connection db, String table, String name, String columns)
            throws SQLException {
        if (hasIndex(db, table, name, false)) return;
        create(
                db,
                "CREATE INDEX " + name + " ON " + table + " (" + columns + ")",
                () -> hasIndex(db, table, name, false));
    }

    private interface SchemaCheck {
        boolean present() throws SQLException;
    }

    private static void create(Connection db, String sql, SchemaCheck check) throws SQLException {
        // PostgreSQL aborts the transaction on a duplicate DDL statement. MySQL implicitly commits.
        var point =
                SqlDialect.detect(db) == SqlDialect.POSTGRESQL && !db.getAutoCommit()
                        ? db.setSavepoint()
                        : null;
        try {
            execute(db, sql);
        } catch (SQLException failure) {
            if (point != null) db.rollback(point);
            if (!check.present()) throw failure;
        }
        if (point != null) db.releaseSavepoint(point);
    }

    private static void ensureUniqueIndex(
            @NotNull Connection connection,
            @NotNull String table,
            @NotNull String column,
            @NotNull String indexName,
            boolean skipOnDuplicateValues)
            throws SQLException {
        if (hasIndex(connection, table, indexName)) return;
        var dialect = SqlDialect.detect(connection);
        String key = dialect.quote(column);
        if (!dialect.isMySqlFamily() && Set.of("name", "colorName", "username").contains(column))
            key = "LOWER(" + key + ")";
        if (skipOnDuplicateValues) {
            int duplicateGroups;
            String duplicateQuery =
                    "SELECT COUNT(*) FROM (SELECT 1 FROM "
                            + dialect.quote(table)
                            + " GROUP BY "
                            + key
                            + " HAVING COUNT(*) > 1) duplicate_values";
            try (Statement statement = connection.createStatement();
                    ResultSet resultSet = statement.executeQuery(duplicateQuery)) {
                resultSet.next();
                duplicateGroups = resultSet.getInt(1);
            }
            if (duplicateGroups > 0) {
                // Deliberately not fatal: the migration still records as applied because the
                // conflicting rows need human cleanup and the rest of the schema must proceed.
                java.util.logging.Logger.getLogger(DatabaseMigrationController.class.getName())
                        .warning(
                                LogText.formatModuleLog(
                                        "Database",
                                        "IdentityIndex",
                                        MessageConfig.logText(
                                                "logs.database.migration.unique-index-conflicts",
                                                indexName,
                                                table,
                                                column,
                                                duplicateGroups)));
                return;
            }
        }
        create(
                connection,
                "CREATE UNIQUE INDEX %s ON %s (%s)"
                        .formatted(dialect.quote(indexName), dialect.quote(table), key),
                () -> hasIndex(connection, table, indexName));
    }

    // Migration 3 deliberately leaves a legacy index absent when historical duplicates exist.
    static boolean hasIdentityConstraints(Connection connection) throws SQLException {
        return hasIndex(connection, "players", "uq_players_uuid")
                && hasIndex(connection, "players", "uq_players_username")
                && hasIndex(connection, "team_members", "uq_team_members_uuid")
                && hasIndex(connection, "team_members", "uq_team_members_username");
    }

    private static boolean hasIndex(
            @NotNull Connection connection, @NotNull String table, @NotNull String indexName)
            throws SQLException {
        return hasIndex(connection, table, indexName, true);
    }

    private static boolean hasIndex(
            Connection connection, String table, String indexName, boolean unique)
            throws SQLException {
        try (ResultSet indexes =
                connection
                        .getMetaData()
                        .getIndexInfo(
                                connection.getCatalog(),
                                schema(connection),
                                identifier(connection, table),
                                unique,
                                false)) {
            while (indexes.next()) {
                if (indexName.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) return true;
            }
        }
        return false;
    }

    private static void ensurePrimaryKeyContains(
            @NotNull Connection connection,
            @NotNull String table,
            @NotNull String requiredColumn,
            @NotNull String primaryKeyColumns)
            throws SQLException {
        boolean present = false;
        String constraint = null;
        try (ResultSet keys =
                connection
                        .getMetaData()
                        .getPrimaryKeys(
                                connection.getCatalog(),
                                schema(connection),
                                identifier(connection, table))) {
            while (keys.next()) {
                constraint = keys.getString("PK_NAME");
                if (requiredColumn.equalsIgnoreCase(keys.getString("COLUMN_NAME"))) {
                    present = true;
                    break;
                }
            }
        }
        if (present) return;
        var dialect = SqlDialect.detect(connection);
        if (dialect == SqlDialect.SQLITE) {
            rebuildSQLite(connection, table);
            return;
        }
        String drop =
                dialect.isMySqlFamily()
                        ? "DROP PRIMARY KEY, "
                        : constraint == null
                                ? ""
                                : "DROP CONSTRAINT " + dialect.quote(constraint) + ", ";
        execute(
                connection,
                "ALTER TABLE "
                        + dialect.quote(table)
                        + " "
                        + drop
                        + "ADD PRIMARY KEY ("
                        + dialect.identifiers(primaryKeyColumns)
                        + ")");
    }

    /** Introspection hook used by tests and future admin tooling. */
    public static @NotNull List<DatabaseMigration> registry() {
        return new ArrayList<>(MIGRATIONS);
    }
}
