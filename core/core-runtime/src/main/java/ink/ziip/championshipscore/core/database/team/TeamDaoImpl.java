package ink.ziip.championshipscore.core.database.team;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.SqlDialect;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.team.entry.FormalTeamSnapshot;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.spi.team.TeamEntrantKind;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.*;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TeamDaoImpl implements TeamDao {
    private final ConnectionSource connections;
    private final Logger logger;

    public TeamDaoImpl(RuntimePlugin plugin) {
        this(() -> plugin.getDatabaseManager().getConnection(), plugin.getLogger());
    }

    public TeamDaoImpl(ConnectionSource connections, Logger logger) {
        this.connections = Objects.requireNonNull(connections);
        this.logger = Objects.requireNonNull(logger);
    }

    private static PreparedStatement prepare(Connection connection, String sql)
            throws SQLException {
        return connection.prepareStatement(SqlDialect.detect(connection).identifiers(sql));
    }

    private static PreparedStatement insertTeam(Connection connection) throws SQLException {
        var dialect = SqlDialect.detect(connection);
        return dialect.prepareInsertReturningId(
                connection,
                dialect.identifiers(
                        "INSERT INTO `teams` (`name`, `colorName`, `colorCode`, `entrantKind`)"
                                + " VALUES (?,?,?,?)"));
    }

    @Override
    public List<FormalTeamSnapshot> readRoster() {
        try (Connection connection = connections.open();
                PreparedStatement statement =
                        prepare(
                                connection,
                                """
                                SELECT t.id, t.name, t.colorName, t.colorCode, t.entrantKind, m.uuid, m.username, m.isSubstitute
                                FROM teams t LEFT JOIN team_members m ON m.teamId = t.id
                                ORDER BY t.id, m.uuid
                                """);
                ResultSet rows = statement.executeQuery()) {
            List<FormalTeamSnapshot> roster = new ArrayList<>();
            boolean more = rows.next();
            while (more) {
                int id = rows.getInt("id");
                String name = rows.getString("name");
                String color = rows.getString("colorName");
                String code = rows.getString("colorCode");
                TeamEntrantKind entrantKind = parseEntrantKind(rows.getString("entrantKind"));
                Map<UUID, String> members = new LinkedHashMap<>();
                Set<UUID> substitutes = new HashSet<>();
                do {
                    String uuid = rows.getString("uuid");
                    if (uuid != null) {
                        UUID player = UUID.fromString(uuid);
                        members.put(player, rows.getString("username"));
                        if (rows.getBoolean("isSubstitute")) substitutes.add(player);
                    }
                    more = rows.next();
                } while (more && rows.getInt("id") == id);
                roster.add(
                        new FormalTeamSnapshot(
                                id, name, color, code, entrantKind, members, substitutes));
            }
            return List.copyOf(roster);
        } catch (SQLException failure) {
            throw new IllegalStateException(
                    MessageConfig.logText("logs.database.team.list-query"), failure);
        }
    }

    private static TeamEntrantKind parseEntrantKind(String raw) {
        try {
            return TeamEntrantKind.fromWire(raw);
        } catch (IllegalArgumentException invalid) {
            return TeamEntrantKind.HUMAN;
        }
    }

    @Override
    public int addTeam(@NotNull String name, @NotNull String colorName, @NotNull String colorCode) {
        try (Connection connection = connections.open()) {
            try (PreparedStatement statement = insertTeam(connection)) {
                statement.setString(1, name);
                statement.setString(2, colorName);
                statement.setString(3, colorCode);
                statement.setString(4, TeamEntrantKind.HUMAN.name());

                int affectedRows = statement.executeUpdate();
                if (affectedRows > 0) {
                    try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                        if (generatedKeys.next()) {
                            return generatedKeys.getInt(1);
                        } else {
                            return -1;
                        }
                    }
                } else {
                    return -1;
                }
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.team.creation"), exception);
            return -1;
        }
    }

    @Override
    public boolean deleteTeamCascade(int teamId) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try (PreparedStatement members =
                            prepare(connection, "DELETE FROM `team_members` WHERE `teamId`=?");
                    PreparedStatement team =
                            prepare(connection, "DELETE FROM `teams` WHERE `id`=?")) {
                members.setInt(1, teamId);
                members.executeUpdate();
                team.setInt(1, teamId);
                int deleted = team.executeUpdate();
                if (deleted != 1) {
                    connection.rollback();
                    return false;
                }
                connection.commit();
                return true;
            } catch (SQLException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.team.cascade-deletion"), exception);
            return false;
        }
    }

    @Override
    @Nullable
    public Set<TeamMemberEntry> getTeamMembers(@NotNull String username) {
        try (Connection connection = connections.open()) {
            try (PreparedStatement statement =
                    prepare(
                            connection,
                            """
                            SELECT `id`, `uuid`, `username`, `teamId`, `isSubstitute`
                            FROM `team_members`
                            WHERE LOWER(`username`)=LOWER(?)
                            """)) {
                statement.setString(1, username);
                Set<TeamMemberEntry> members = new HashSet<>();
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        members.add(
                                new TeamMemberEntry(
                                        resultSet.getInt("id"),
                                        UUID.fromString(resultSet.getString("uuid")),
                                        resultSet.getString("username"),
                                        resultSet.getInt("teamId"),
                                        resultSet.getBoolean("isSubstitute")));
                    }
                }
                return members;
            }
        } catch (SQLException | IllegalArgumentException exception) {
            logFailure(MessageConfig.logText("logs.database.team.members-query"), exception);
            return null;
        }
    }

    @Override
    public boolean deleteTeamMember(int teamId, @NotNull UUID uuid) {
        try (Connection connection = connections.open()) {
            try (PreparedStatement statement =
                    prepare(
                            connection,
                            """
                            DELETE FROM `team_members`
                            WHERE `teamId`=? AND `uuid`=?
                            """)) {
                statement.setInt(1, teamId);
                statement.setString(2, uuid.toString());
                return statement.executeUpdate() > 0;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.team.member-removal"), exception);
            return false;
        }
    }

    @Override
    public boolean addTeamMember(int teamId, @NotNull UUID uuid, @NotNull String username) {
        try (Connection connection = connections.open()) {
            try (PreparedStatement statement =
                    prepare(
                            connection,
                            """
                            INSERT INTO `team_members` (`uuid`, `username`, `teamId`)
                            VALUES (?,?,?);
                            """)) {
                statement.setString(1, uuid.toString());
                statement.setString(2, username);
                statement.setInt(3, teamId);

                return statement.executeUpdate() == 1;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.logText("logs.database.team.member-addition"), exception);
            return false;
        }
    }

    @Override
    public boolean moveTeamMember(
            int sourceTeamId, int teamId, @NotNull UUID uuid, @NotNull String username) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock =
                        prepare(
                                connection,
                                """
                                SELECT `uuid`
                                FROM `team_members`
                                WHERE `uuid`=? OR LOWER(`username`)=LOWER(?)
                                """
                                        + SqlDialect.detect(connection).forUpdate())) {
                    lock.setString(1, uuid.toString());
                    lock.setString(2, username);
                    try (ResultSet identities = lock.executeQuery()) {
                        while (identities.next()) {
                            if (!uuid.toString().equalsIgnoreCase(identities.getString("uuid"))) {
                                connection.rollback();
                                return false;
                            }
                        }
                    }
                }
                try (PreparedStatement move =
                        prepare(
                                connection,
                                """
                                UPDATE team_members SET teamId=?,username=?
                                WHERE uuid=? AND teamId=?
                                """)) {
                    move.setInt(1, teamId);
                    move.setString(2, username);
                    move.setString(3, uuid.toString());
                    move.setInt(4, sourceTeamId);
                    if (move.executeUpdate() != 1) {
                        connection.rollback();
                        return false;
                    }
                }
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    exception.addSuppressed(rollbackFailure);
                }
                throw exception;
            } finally {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException | RuntimeException exception) {
            logFailure(MessageConfig.logText("logs.database.team.member-transfer"), exception);
            return false;
        }
    }

    @Override
    public boolean replaceAllTeams(@NotNull List<TeamImportEntry> teams, boolean resetScores) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try (Statement reset = connection.createStatement();
                    PreparedStatement insertTeam = insertTeam(connection);
                    PreparedStatement insertMember =
                            prepare(
                                    connection,
                                    """
                                    INSERT INTO `team_members` (`uuid`, `username`, `teamId`, `isSubstitute`) VALUES (?,?,?,?)
                                    """)) {
                var dialect = SqlDialect.detect(connection);
                Map<TeamImportEntry, Integer> teamIds = new LinkedHashMap<>();
                List<ExistingTeam> removed = List.of();
                if (resetScores) {
                    // A different event starts a fresh score epoch: keep the audit rows, but
                    // prevent a previous championship from contributing to this one.
                    reset.executeUpdate(
                            dialect.isMySqlFamily()
                                    ? "UPDATE `player_points` SET `valid`=0 WHERE `valid`=1 AND"
                                            + " `testRun`=0"
                                    : "UPDATE player_points SET valid=0 WHERE valid=1 AND"
                                            + " testRun=FALSE");
                    reset.executeUpdate(dialect.identifiers("DELETE FROM `game_status`"));
                    reset.executeUpdate(dialect.identifiers("DELETE FROM `team_members`"));
                    reset.executeUpdate(dialect.identifiers("DELETE FROM `teams`"));
                } else {
                    // Same event: roster-only. Team ids stay stable because score rows and live
                    // leaderboards key on them; slots are matched by their fixed wool color.
                    reset.executeUpdate(dialect.identifiers("DELETE FROM `team_members`"));
                    TeamSync sync = planTeamSync(queryTeams(connection), teams);
                    removed = sync.removed();
                    deleteTeams(connection, removed);
                    renameTeams(connection, sync.kept());
                    teamIds.putAll(sync.kept());
                }
                for (TeamImportEntry imported : teams) {
                    if (teamIds.containsKey(imported)) continue;
                    insertTeam.setString(1, imported.name());
                    insertTeam.setString(2, imported.colorName());
                    insertTeam.setString(3, imported.colorCode());
                    insertTeam.setString(4, imported.entrantKind().name());
                    if (insertTeam.executeUpdate() != 1)
                        throw new SQLException(
                                MessageConfig.logText(
                                        "logs.database.team.unexpected-insert-count",
                                        imported.name()));
                    try (ResultSet keys = insertTeam.getGeneratedKeys()) {
                        if (!keys.next())
                            throw new SQLException(
                                    MessageConfig.logText(
                                            "logs.database.team.missing-generated-id",
                                            imported.name()));
                        teamIds.put(imported, keys.getInt(1));
                    }
                }
                for (TeamImportEntry imported : teams) {
                    for (TeamImportEntry.Member member : imported.members()) {
                        insertMember.setString(1, member.uuid().toString());
                        insertMember.setString(2, member.username());
                        insertMember.setInt(3, teamIds.get(imported));
                        insertMember.setBoolean(4, member.isSubstitute());
                        insertMember.addBatch();
                    }
                    int[] inserted = insertMember.executeBatch();
                    if (Arrays.stream(inserted)
                            .anyMatch(count -> count != 1 && count != Statement.SUCCESS_NO_INFO))
                        throw new SQLException(
                                MessageConfig.logText(
                                        "logs.database.team.incomplete-member-batch",
                                        imported.name()));
                }
                connection.commit();
                if (!removed.isEmpty())
                    logger.warning(
                            LogText.formatModuleLog(
                                    "Database",
                                    "Event team import",
                                    "Removed teams no longer in the event, score rows"
                                            + " kept: "
                                            + removed.stream().map(ExistingTeam::name).toList()));
                return true;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            } finally {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException | RuntimeException failure) {
            logFailure(MessageConfig.logText("logs.database.team.roster-import"), failure);
            return false;
        }
    }

    /** A persisted team row as seen by a same-event roster import. */
    record ExistingTeam(int id, @NotNull String name, @NotNull String colorName) {}

    /** Imported teams keeping their row id, and rows whose color slot left the event. */
    record TeamSync(
            @NotNull Map<TeamImportEntry, Integer> kept, @NotNull List<ExistingTeam> removed) {}

    /** Matches imported teams to existing rows by their unique, fixed wool color. */
    static @NotNull TeamSync planTeamSync(
            @NotNull List<ExistingTeam> existing, @NotNull List<TeamImportEntry> imported) {
        Map<String, ExistingTeam> byColor = new LinkedHashMap<>();
        for (ExistingTeam team : existing)
            byColor.put(team.colorName().toLowerCase(Locale.ROOT), team);
        Map<TeamImportEntry, Integer> kept = new LinkedHashMap<>();
        for (TeamImportEntry team : imported) {
            ExistingTeam match = byColor.remove(team.colorName().toLowerCase(Locale.ROOT));
            if (match != null) kept.put(team, match.id());
        }
        return new TeamSync(kept, List.copyOf(byColor.values()));
    }

    private static List<ExistingTeam> queryTeams(Connection connection) throws SQLException {
        List<ExistingTeam> teams = new ArrayList<>();
        try (PreparedStatement statement =
                        prepare(
                                connection,
                                "SELECT `id`, `name`, `colorName` FROM `teams`"
                                        + SqlDialect.detect(connection).forUpdate());
                ResultSet rows = statement.executeQuery()) {
            while (rows.next())
                teams.add(
                        new ExistingTeam(
                                rows.getInt("id"),
                                rows.getString("name"),
                                rows.getString("colorName")));
        }
        return teams;
    }

    private static void deleteTeams(Connection connection, List<ExistingTeam> teams)
            throws SQLException {
        if (teams.isEmpty()) return;
        try (PreparedStatement delete = prepare(connection, "DELETE FROM `teams` WHERE `id`=?")) {
            for (ExistingTeam team : teams) {
                delete.setInt(1, team.id());
                delete.executeUpdate();
            }
        }
    }

    /**
     * Updates kept rows in two passes so swapped names never collide with the unique name index.
     * The temporary names contain a control character, which imported names cannot.
     */
    private static void renameTeams(Connection connection, Map<TeamImportEntry, Integer> kept)
            throws SQLException {
        if (kept.isEmpty()) return;
        try (PreparedStatement park =
                        prepare(connection, "UPDATE `teams` SET `name`=? WHERE `id`=?");
                PreparedStatement update =
                        prepare(
                                connection,
                                "UPDATE `teams` SET `name`=?, `colorName`=?, `colorCode`=?,"
                                        + " `entrantKind`=? WHERE `id`=?")) {
            for (int id : kept.values()) {
                park.setString(1, "\u0001import-" + id);
                park.setInt(2, id);
                if (park.executeUpdate() != 1)
                    throw new SQLException("Team row disappeared during import: " + id);
            }
            for (Map.Entry<TeamImportEntry, Integer> entry : kept.entrySet()) {
                update.setString(1, entry.getKey().name());
                update.setString(2, entry.getKey().colorName());
                update.setString(3, entry.getKey().colorCode());
                update.setString(4, entry.getKey().entrantKind().name());
                update.setInt(5, entry.getValue());
                if (update.executeUpdate() != 1)
                    throw new SQLException(
                            "Team row disappeared during import: " + entry.getKey().name());
            }
        }
    }

    private void logFailure(String operation, Throwable exception) {
        logger.log(
                Level.SEVERE,
                LogText.formatModuleLog(
                        "Database",
                        MessageConfig.logText("logs.database.team.tag"),
                        MessageConfig.logText("logs.database.team.operation-failed", operation)),
                exception);
    }
}
