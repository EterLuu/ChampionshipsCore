package ink.ziip.championshipscore.core.database.team;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Logger;

class TeamDaoImplTest {
    private static final TeamImportEntry RED =
            new TeamImportEntry(
                    "红队",
                    "red",
                    "#B02E26",
                    List.of(new TeamImportEntry.Member(UUID.randomUUID(), "RedOne")));
    private static final TeamImportEntry BLUE =
            new TeamImportEntry(
                    "蓝队",
                    "blue",
                    "#3C44AA",
                    List.of(new TeamImportEntry.Member(UUID.randomUUID(), "BlueOne", true)));

    @Test
    void plansSameEventImportsByFixedColorSlot() {
        TeamDaoImpl.TeamSync sync =
                TeamDaoImpl.planTeamSync(
                        List.of(
                                new TeamDaoImpl.ExistingTeam(4, "Old Red", "RED"),
                                new TeamDaoImpl.ExistingTeam(7, "绿队", "green")),
                        List.of(RED, BLUE));
        assertEquals(Map.of(RED, 4), sync.kept());
        assertEquals(List.of(new TeamDaoImpl.ExistingTeam(7, "绿队", "green")), sync.removed());
    }

    @Test
    void differentEventInvalidatesScoresAndRecreatesTeams() {
        Jdbc jdbc = new Jdbc(List.of(new TeamDaoImpl.ExistingTeam(4, "红队", "red")));
        assertTrue(jdbc.dao().replaceAllTeams(List.of(RED, BLUE), true));

        assertTrue(
                jdbc.sql.contains(
                        "UPDATE `player_points` SET `valid`=0 WHERE `valid`=1 AND `testRun`=0"));
        assertTrue(jdbc.sql.contains("DELETE FROM `game_status`"));
        assertTrue(jdbc.sql.contains("DELETE FROM `teams`"));
        assertEquals(2, count(jdbc, "INSERT INTO `teams`"));
        assertEquals(List.of(100, 101), jdbc.memberTeamIds);
        assertTrue(jdbc.calls.contains("commit"));
        assertFalse(jdbc.calls.contains("rollback"));
    }

    @Test
    void sameEventKeepsScoresGameOrderAndTeamIds() {
        Jdbc jdbc =
                new Jdbc(
                        List.of(
                                new TeamDaoImpl.ExistingTeam(4, "蓝队", "red"),
                                new TeamDaoImpl.ExistingTeam(7, "绿队", "green")));
        assertTrue(jdbc.dao().replaceAllTeams(List.of(RED, BLUE), false));

        assertFalse(jdbc.sql.stream().anyMatch(sql -> sql.contains("player_points")));
        assertFalse(jdbc.sql.stream().anyMatch(sql -> sql.contains("game_status")));
        assertFalse(jdbc.sql.contains("DELETE FROM `teams`"));
        assertTrue(jdbc.sql.contains("DELETE FROM `team_members`"));
        // Removed slot deleted by id, red renamed in place (parked first), blue inserted.
        assertTrue(jdbc.sql.contains("DELETE FROM `teams` WHERE `id`=? [7]"));
        int park = jdbc.sql.indexOf("UPDATE `teams` SET `name`=? WHERE `id`=? [\u0001import-4, 4]");
        int rename =
                jdbc.sql.indexOf(
                        "UPDATE `teams` SET `name`=?, `colorName`=?, `colorCode`=?,"
                                + " `entrantKind`=? WHERE `id`=?"
                                + " [红队, red, #B02E26, HUMAN, 4]");
        assertTrue(park >= 0 && rename > park);
        assertEquals(1, count(jdbc, "INSERT INTO `teams`"));
        assertEquals(List.of(4, 100), jdbc.memberTeamIds);
        assertTrue(jdbc.calls.contains("commit"));
        assertFalse(jdbc.calls.contains("rollback"));
    }

    @Test
    void failedSameEventImportRollsBack() {
        Jdbc jdbc = new Jdbc(List.of(new TeamDaoImpl.ExistingTeam(4, "红队", "red")));
        jdbc.renameCount = 0;
        assertFalse(jdbc.dao().replaceAllTeams(List.of(RED), false));
        assertTrue(jdbc.calls.contains("rollback"));
        assertFalse(jdbc.calls.contains("commit"));
    }

    private static long count(Jdbc jdbc, String prefix) {
        return jdbc.sql.stream().filter(sql -> sql.startsWith(prefix)).count();
    }

    private static final class Jdbc {
        final List<TeamDaoImpl.ExistingTeam> existing;
        final List<String> calls = new ArrayList<>();
        final List<String> sql = new ArrayList<>();
        final List<Integer> memberTeamIds = new ArrayList<>();
        int nextId = 100;
        int renameCount = 1;

        Jdbc(List<TeamDaoImpl.ExistingTeam> existing) {
            this.existing = existing;
        }

        TeamDaoImpl dao() {
            return new TeamDaoImpl(this::connection, Logger.getAnonymousLogger());
        }

        private Connection connection() {
            return proxy(
                    Connection.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "createStatement" -> statement();
                                case "getMetaData" -> null;
                                case "prepareStatement" -> prepared(((String) a[0]).strip());
                                case "setAutoCommit", "commit", "rollback", "close" -> {
                                    calls.add(m.getName());
                                    yield null;
                                }
                                default -> throw new AssertionError(m.getName());
                            });
        }

        private Statement statement() {
            return proxy(
                    Statement.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "executeUpdate" -> {
                                    sql.add((String) a[0]);
                                    yield 1;
                                }
                                case "close" -> null;
                                default -> throw new AssertionError(m.getName());
                            });
        }

        private PreparedStatement prepared(String text) {
            Map<Integer, Object> parameters = new TreeMap<>();
            List<Integer> batch = new ArrayList<>();
            return proxy(
                    PreparedStatement.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "setString", "setInt", "setBoolean" -> {
                                    parameters.put((Integer) a[0], a[1]);
                                    yield null;
                                }
                                case "executeUpdate" -> {
                                    sql.add(text + " " + parameters.values());
                                    yield text.startsWith("UPDATE `teams` SET `name`=?, ")
                                            ? renameCount
                                            : 1;
                                }
                                case "executeQuery" -> rows(existing);
                                case "getGeneratedKeys" -> keys(nextId++);
                                case "addBatch" -> {
                                    memberTeamIds.add((Integer) parameters.get(3));
                                    batch.add(1);
                                    yield null;
                                }
                                case "executeBatch" -> {
                                    int[] result = new int[batch.size()];
                                    Arrays.fill(result, 1);
                                    batch.clear();
                                    yield result;
                                }
                                case "close" -> null;
                                default -> throw new AssertionError(m.getName());
                            });
        }

        private static ResultSet rows(List<TeamDaoImpl.ExistingTeam> teams) {
            int[] index = {-1};
            return proxy(
                    ResultSet.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "next" -> ++index[0] < teams.size();
                                case "getInt" -> teams.get(index[0]).id();
                                case "getString" ->
                                        a[0].equals("name")
                                                ? teams.get(index[0]).name()
                                                : teams.get(index[0]).colorName();
                                case "close" -> null;
                                default -> throw new AssertionError(m.getName());
                            });
        }

        private static ResultSet keys(int id) {
            boolean[] read = {false};
            return proxy(
                    ResultSet.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "next" -> {
                                    boolean first = !read[0];
                                    read[0] = true;
                                    yield first;
                                }
                                case "getInt" -> id;
                                case "close" -> null;
                                default -> throw new AssertionError(m.getName());
                            });
        }
    }
}
