package ink.ziip.championshipscore.core.database.player;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;

import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.database.DatabaseMigrationController;
import ink.ziip.championshipscore.spi.player.entry.PlayerUuidMigration;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

class PlayerIdentityMaintenanceTest {
    private final HikariDataSource pool = new HikariDataSource();
    private final UUID target = UUID.fromString("1234abcd-1234-1234-1234-123456789abc");
    private final PlayerUuidMigration migration =
            new PlayerUuidMigration("Alice", UUID.randomUUID(), target);
    private PlayerDaoImpl dao;

    @BeforeEach
    void open() throws Exception {
        pool.setJdbcUrl("jdbc:sqlite::memory:");
        pool.setMaximumPoolSize(1);
        var plugin = allocate(TestPlugin.class);
        var database = new DatabaseManager(plugin);
        set(database, "dataSource", pool);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "databaseManager", database);
        dao = new PlayerDaoImpl(plugin);
        try (var db = pool.getConnection()) {
            DatabaseMigrationController.registry().getFirst().body().apply(db);
        }
    }

    @AfterEach
    void close() {
        pool.close();
    }

    private void insert(String key, String name) throws Exception {
        try (var db = pool.getConnection();
                var insert =
                        db.prepareStatement("INSERT INTO players(uuid, username) VALUES (?,?)")) {
            insert.setString(1, key);
            insert.setString(2, name);
            insert.executeUpdate();
        }
    }

    @Test
    void rejectsAnUnrelatedTargetAndLeavesTheBatchUntouched() throws Exception {
        insert(target.toString(), "Other");
        var first = new PlayerUuidMigration("First", UUID.randomUUID(), UUID.randomUUID());
        insert(first.fromUuid().toString(), "First");
        var conflict =
                assertThrows(
                        IllegalStateException.class,
                        () -> dao.migrateIdentities(List.of(first, migration)));
        assertTrue(conflict.getMessage().startsWith("Player identity conflict"));
        assertEquals("Other", dao.getPlayer(target).getName());
        assertEquals("First", dao.getPlayer(first.fromUuid()).getName());
        assertNull(dao.getPlayer(first.toUuid()));
    }

    @Test
    void sameTargetAndNameCanBeRetried() throws Exception {
        insert(target.toString(), "ALICE");
        dao.migrateIdentities(List.of(migration));
        assertEquals("Alice", dao.getPlayer(target).getName());
        assertEquals(0, dao.migrateIdentities(List.of(migration)));
    }

    @Test
    void legacyUppercaseTargetIsNormalizedInPlaceOnRetry() throws Exception {
        insert(target.toString().toUpperCase(java.util.Locale.ROOT), "Alice");
        assertEquals(1, dao.migrateIdentities(List.of(migration)));
        assertEquals("Alice", dao.getPlayer(target).getName());
        assertEquals(0, dao.migrateIdentities(List.of(migration)));
        assertEquals(1, dao.removeUnknown(Set.of()).removedRows());
    }

    private void insertMember(String name) throws Exception {
        try (var db = pool.getConnection();
                var insert =
                        db.prepareStatement(
                                "INSERT INTO team_members(uuid, username, teamId) VALUES (?, ?,"
                                        + " 1)")) {
            insert.setString(1, target.toString());
            insert.setString(2, name);
            insert.executeUpdate();
        }
    }

    @Test
    void aTargetMembershipNeedsAMatchingPlayerAndTeamIdentity() throws Exception {
        insertMember("Other");
        assertThrows(IllegalStateException.class, () -> dao.migrateIdentities(List.of(migration)));
        insert(target.toString(), "Alice");
        assertThrows(IllegalStateException.class, () -> dao.migrateIdentities(List.of(migration)));
    }

    @Test
    void removesEveryRawSpellingOfAnUnknownUuid() throws Exception {
        insert(target.toString().toUpperCase(java.util.Locale.ROOT), "Alice");
        insertMember("Alice");
        var result = dao.removeUnknown(Set.of());
        assertEquals(Set.of(target), result.removedUuids());
        assertEquals(2, result.removedRows());
        assertEquals(0, dao.removeUnknown(Set.of()).examinedUuids());
    }
}
