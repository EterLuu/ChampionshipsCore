package ink.ziip.championshipscore.core.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

class DatabaseMigrationControllerTest {
    @Test
    void anotherNodeWinsTheColumnAndIndexRaces() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
                var ddl = db.createStatement()) {
            ddl.execute("CREATE TABLE teams (id INTEGER)");
            ddl.execute("CREATE TABLE team_members (teamId INTEGER)");
            var racing = mock(Connection.class, delegatesTo(db));
            var statement = mock(Statement.class, delegatesTo(ddl));
            doReturn(statement).when(racing).createStatement();
            doAnswer(
                            invocation -> {
                                String sql = invocation.getArgument(0);
                                ddl.execute(sql);
                                return ddl.execute(sql);
                            })
                    .when(statement)
                    .execute(anyString());
            for (int version : new int[] {22, 18})
                DatabaseMigrationController.registry().get(version - 1).body().apply(racing);
            verify(statement, times(2)).execute(anyString());
            ddl.executeQuery("SELECT entrantKind FROM teams").close();
            ddl.executeQuery("SELECT teamId FROM team_members INDEXED BY idx_team_members_team_id")
                    .close();
        }
    }

    @Test
    void unrelatedDdlFailureStillBlocksMigration() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
                var ddl = db.createStatement()) {
            ddl.execute("CREATE TABLE ccXactiveXevent (finaleJson TEXT)");
            var migration = DatabaseMigrationController.registry().get(22);
            assertThrows(SQLException.class, () -> migration.body().apply(db));
        }
    }

    @Test
    void registryVersionsAreGaplessUniqueAndAscending() {
        int previous = 0;
        for (DatabaseMigration migration : DatabaseMigrationController.registry()) {
            assertEquals(
                    previous + 1,
                    migration.version(),
                    "versions must be appended without gaps: " + migration);
            assertFalse(migration.name().isBlank());
            previous = migration.version();
        }
        assertTrue(previous >= 7, "baseline plus post-controller migrations expected");
    }
}
