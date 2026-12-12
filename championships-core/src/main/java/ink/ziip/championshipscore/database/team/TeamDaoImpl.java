package ink.ziip.championshipscore.database.team;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.entry.TeamEntry;
import ink.ziip.championshipscore.api.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.api.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.*;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TeamDaoImpl implements TeamDao {
    @FunctionalInterface
    interface Connections {
        Connection open() throws SQLException;
    }

    private final ChampionshipsCore plugin = ChampionshipsCore.getInstance();
    private final Connections connections;
    private final @Nullable Logger logger;

    public TeamDaoImpl() {
        this.connections = () -> plugin.getDatabaseManager().getConnection();
        this.logger = null;
    }

    /** Test seam for the transactional roster import. */
    TeamDaoImpl(@NotNull Connections connections, @NotNull Logger logger) {
        this.connections = connections;
        this.logger = logger;
    }

    @Override
    public List<TeamEntry> getTeamList() {
        return getTeamListIfAvailable().orElseGet(Collections::emptyList);
    }

    /** Distinguishes a valid empty championship from a failed reconciliation query. */
    public Optional<List<TeamEntry>> getTeamListIfAvailable() {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            SELECT `id`, `name`, `colorName`, `colorCode`
                            FROM `teams`
                            """)) {

                List<TeamEntry> teamEntries = new ArrayList<>();

                final ResultSet resultSet = statement.executeQuery();
                while (resultSet.next()) {
                    int id = resultSet.getInt("id");
                    String name = resultSet.getString("name");
                    String colorName = resultSet.getString("colorName");
                    String colorCode = resultSet.getString("colorCode");
                    teamEntries.add(new TeamEntry(id, name, colorName, colorCode));
                }
                return Optional.of(List.copyOf(teamEntries));
            }
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.codeText("team-dao-impl.get-team-list-if-available-1"),
                    exception);
            return Optional.empty();
        }
    }

    @Override
    public int addTeam(@NotNull String name, @NotNull String colorName, @NotNull String colorCode) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            INSERT INTO `teams` (`name`, `colorName`, `colorCode`)
                            VALUES (?,?,?);
                            """,
                            Statement.RETURN_GENERATED_KEYS)) {
                statement.setString(1, name);
                statement.setString(2, colorName);
                statement.setString(3, colorCode);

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
            logFailure(MessageConfig.codeText("team-dao-impl.add-team-1"), exception);
            return -1;
        }
    }

    @Override
    public void deleteTeam(int teamId) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            DELETE
                            FROM `teams`
                            WHERE `id`=?
                            """)) {
                statement.setInt(1, teamId);

                statement.executeUpdate();
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.codeText("team-dao-impl.delete-team-1"), exception);
        }
    }

    @Override
    public boolean deleteTeamCascade(int teamId) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement members =
                            connection.prepareStatement(
                                    "DELETE FROM `team_members` WHERE `teamId`=?");
                    PreparedStatement team =
                            connection.prepareStatement("DELETE FROM `teams` WHERE `id`=?")) {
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
            logFailure(MessageConfig.codeText("team-dao-impl.delete-team-cascade-1"), exception);
            return false;
        }
    }

    @Override
    public Set<TeamMemberEntry> getTeamMembers(int teamId) {
        return getTeamMembersIfAvailable(teamId).orElseGet(Collections::emptySet);
    }

    /** Distinguishes a team with no members from a failed reconciliation query. */
    public Optional<Set<TeamMemberEntry>> getTeamMembersIfAvailable(int teamId) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            SELECT `id`, `uuid`, `username`, `teamId`, `isSubstitute`
                            FROM `team_members`
                            WHERE `teamId`=?
                            """)) {
                statement.setInt(1, teamId);

                Set<TeamMemberEntry> members = new HashSet<>();

                final ResultSet resultSet = statement.executeQuery();
                while (resultSet.next()) {
                    int id = resultSet.getInt("id");
                    UUID uuid = UUID.fromString(resultSet.getString("uuid"));
                    String username = resultSet.getString("username");

                    TeamMemberEntry teamMemberEntry =
                            new TeamMemberEntry(
                                    id,
                                    uuid,
                                    username,
                                    teamId,
                                    resultSet.getBoolean("isSubstitute"));
                    members.add(teamMemberEntry);
                }

                return Optional.of(Set.copyOf(members));
            }
        } catch (SQLException exception) {
            logFailure(
                    MessageConfig.codeText("team-dao-impl.get-team-members-if-available-1"),
                    exception);
            return Optional.empty();
        }
    }

    @Override
    @Nullable
    public Set<TeamMemberEntry> getTeamMembers(@NotNull String username) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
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
            logFailure(MessageConfig.codeText("team-dao-impl.get-team-members-1"), exception);
            return null;
        }
    }

    @Override
    public void deleteTeamMembers(int teamId) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            DELETE
                            FROM `team_members`
                            WHERE `teamId`=?
                            """)) {
                statement.setInt(1, teamId);

                statement.executeUpdate();
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.codeText("team-dao-impl.delete-team-members-1"), exception);
        }
    }

    @Override
    public void deleteTeamMember(UUID uuid) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            DELETE
                            FROM `team_members`
                            WHERE `uuid`=?
                            """)) {
                statement.setString(1, uuid.toString());

                statement.executeUpdate();
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.codeText("team-dao-impl.delete-team-member-1"), exception);
        }
    }

    @Override
    public boolean deleteTeamMember(int teamId, @NotNull UUID uuid) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            """
                            DELETE FROM `team_members`
                            WHERE `teamId`=? AND `uuid`=?
                            """)) {
                statement.setInt(1, teamId);
                statement.setString(2, uuid.toString());
                return statement.executeUpdate() > 0;
            }
        } catch (SQLException exception) {
            logFailure(MessageConfig.codeText("team-dao-impl.delete-team-members-2"), exception);
            return false;
        }
    }

    @Override
    public boolean addTeamMember(int teamId, @NotNull UUID uuid, @NotNull String username) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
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
            logFailure(MessageConfig.codeText("team-dao-impl.add-team-member-1"), exception);
            return false;
        }
    }

    @Override
    public boolean moveTeamMember(int teamId, @NotNull UUID uuid, @NotNull String username) {
        try (Connection connection = plugin.getDatabaseManager().getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock =
                        connection.prepareStatement(
                                """
                                SELECT `uuid`
                                FROM `team_members`
                                WHERE `uuid`=? OR LOWER(`username`)=LOWER(?)
                                FOR UPDATE
                                """)) {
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
                try (PreparedStatement delete =
                        connection.prepareStatement(
                                """
                                DELETE FROM `team_members`
                                WHERE `uuid`=?
                                """)) {
                    delete.setString(1, uuid.toString());
                    delete.executeUpdate();
                }
                try (PreparedStatement insert =
                        connection.prepareStatement(
                                """
                                INSERT INTO `team_members` (`uuid`, `username`, `teamId`)
                                VALUES (?,?,?)
                                """)) {
                    insert.setString(1, uuid.toString());
                    insert.setString(2, username);
                    insert.setInt(3, teamId);
                    if (insert.executeUpdate() != 1)
                        throw new SQLException(
                                MessageConfig.codeText("team-dao-impl.move-team-member-2"));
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
            logFailure(MessageConfig.codeText("team-dao-impl.move-team-member-1"), exception);
            return false;
        }
    }

    @Override
    public boolean replaceAllTeams(@NotNull List<TeamImportEntry> teams, boolean resetScores) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try (Statement reset = connection.createStatement();
                    PreparedStatement insertTeam =
                            connection.prepareStatement(
                                    """
                                    INSERT INTO `teams` (`name`, `colorName`, `colorCode`) VALUES (?,?,?)
                                    """,
                                    Statement.RETURN_GENERATED_KEYS);
                    PreparedStatement insertMember =
                            connection.prepareStatement(
                                    """
                                    INSERT INTO `team_members` (`uuid`, `username`, `teamId`, `isSubstitute`) VALUES (?,?,?,?)
                                    """)) {
                Map<TeamImportEntry, Integer> teamIds = new LinkedHashMap<>();
                List<ExistingTeam> removed = List.of();
                if (resetScores) {
                    // A different event starts a fresh score epoch: keep the audit rows, but
                    // prevent a previous championship from contributing to this one.
                    reset.executeUpdate(
                            "UPDATE `player_points` SET `valid`=0 WHERE `valid`=1 AND `testRun`=0");
                    reset.executeUpdate("DELETE FROM `game_status`");
                    reset.executeUpdate("DELETE FROM `team_members`");
                    reset.executeUpdate("DELETE FROM `teams`");
                } else {
                    // Same event: roster-only. Team ids stay stable because score rows and live
                    // leaderboards key on them; slots are matched by their fixed wool color.
                    reset.executeUpdate("DELETE FROM `team_members`");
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
                    if (insertTeam.executeUpdate() != 1)
                        throw new SQLException(
                                MessageConfig.codeText(
                                        "team-dao-impl.replace-all-teams-2", imported.name()));
                    try (ResultSet keys = insertTeam.getGeneratedKeys()) {
                        if (!keys.next())
                            throw new SQLException(
                                    MessageConfig.codeText(
                                            "team-dao-impl.replace-all-teams-3", imported.name()));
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
                                MessageConfig.codeText(
                                        "team-dao-impl.replace-all-teams-4", imported.name()));
                }
                connection.commit();
                if (!removed.isEmpty())
                    logger().warning(
                                    LogText.formatModuleLog(
                                            "Database",
                                            "Event team import",
                                            "Removed teams no longer in the event, score rows"
                                                    + " kept: "
                                                    + removed.stream()
                                                            .map(ExistingTeam::name)
                                                            .toList()));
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
            logFailure(MessageConfig.codeText("team-dao-impl.replace-all-teams-1"), failure);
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
                        connection.prepareStatement(
                                "SELECT `id`, `name`, `colorName` FROM `teams` FOR UPDATE");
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
        try (PreparedStatement delete =
                connection.prepareStatement("DELETE FROM `teams` WHERE `id`=?")) {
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
                        connection.prepareStatement("UPDATE `teams` SET `name`=? WHERE `id`=?");
                PreparedStatement update =
                        connection.prepareStatement(
                                "UPDATE `teams` SET `name`=?, `colorName`=?, `colorCode`=?"
                                        + " WHERE `id`=?")) {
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
                update.setInt(4, entry.getValue());
                if (update.executeUpdate() != 1)
                    throw new SQLException(
                            "Team row disappeared during import: " + entry.getKey().name());
            }
        }
    }

    private Logger logger() {
        return logger != null ? logger : plugin.getLogger();
    }

    private void logFailure(String operation, Throwable exception) {
        logger().log(
                        Level.SEVERE,
                        LogText.formatModuleLog(
                                "Database",
                                MessageConfig.codeText("team-dao-impl.log-failure-1"),
                                MessageConfig.codeText("team-dao-impl.log-failure-2", operation)),
                        exception);
    }
}
