package ink.ziip.championshipscore.database.player;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.database.DatabaseManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Runs against an initialized, isolated Core schema with the identity unique keys installed. */
@EnabledIfSystemProperty(named = "test.mariadb.uri", matches = ".+")
class PlayerIdentityConcurrencyTest {
    private final HikariDataSource pool = new HikariDataSource();
    private final Set<UUID> identities = new HashSet<>();
    private Object previous;
    private PlayerDaoImpl dao;

    @BeforeEach
    void open() throws Exception {
        var singleton = field(ChampionshipsCore.class, "instance");
        previous = singleton.get(null);
        pool.setJdbcUrl(System.getProperty("test.mariadb.uri"));
        pool.setUsername(System.getenv("CC_TEST_DB_USER"));
        pool.setPassword(System.getenv("CC_TEST_DB_PASSWORD"));
        pool.setMaximumPoolSize(16);
        var plugin = allocate(ChampionshipsCore.class);
        var database = new DatabaseManager(plugin);
        set(database, "dataSource", pool);
        set(database, "identityConstraints", true);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "databaseManager", database);
        singleton.set(null, plugin);
        dao = new PlayerDaoImpl();
    }

    private UUID identity() {
        var id = UUID.randomUUID();
        identities.add(id);
        return id;
    }

    @AfterEach
    void close() throws Exception {
        field(ChampionshipsCore.class, "instance").set(null, previous);
        try (pool;
                var c = pool.getConnection()) {
            for (String table : List.of("team_members", "players", "player_points")) {
                try (var remove = c.prepareStatement("DELETE FROM " + table + " WHERE uuid=?")) {
                    for (UUID id : identities) {
                        remove.setString(1, id.toString());
                        remove.addBatch();
                    }
                    remove.executeBatch();
                }
            }
        }
    }

    private static String name(UUID id) {
        return "cc" + id.toString().replace("-", "").substring(0, 14);
    }

    private void registerSubstitute(UUID id, String name) throws Exception {
        try (var c = pool.getConnection();
                var insert =
                        c.prepareStatement(
                                "INSERT INTO team_members(uuid, username, teamId, isSubstitute)"
                                        + " VALUES (?,?,17,1)")) {
            insert.setString(1, id.toString());
            insert.setString(2, name);
            assertEquals(1, insert.executeUpdate());
        }
    }

    private void assertSubstitute(UUID id, String name) throws Exception {
        try (var c = pool.getConnection();
                var read =
                        c.prepareStatement(
                                "SELECT teamId, username, isSubstitute FROM team_members WHERE"
                                        + " uuid=?")) {
            read.setString(1, id.toString());
            try (var rows = read.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(17, rows.getInt(1));
                assertEquals(name, rows.getString(2));
                assertTrue(rows.getBoolean(3));
                assertFalse(rows.next());
            }
        }
    }

    @Test
    void transferPreservesTheSubstituteRoleInTheSameRow() throws Exception {
        var id = identity();
        String name = name(id);
        registerSubstitute(id, name);
        var teams =
                new ink.ziip.championshipscore.database.team.TeamDaoImpl(
                        pool::getConnection, Logger.getAnonymousLogger());
        var before = teams.getTeamMembers(name).iterator().next();
        assertFalse(teams.moveTeamMember(18, 19, id, name));
        assertSubstitute(id, name);
        assertTrue(teams.moveTeamMember(17, 19, id, name));
        var member = teams.getTeamMembers(name).iterator().next();
        assertEquals(before.getId(), member.getId());
        assertEquals(19, member.getTeamId());
        assertTrue(member.isSubstitute());
    }

    @Test
    void rejectedRenameCannotRemoveTheTargetOrOriginIdentity() throws Exception {
        var id = identity();
        var other = identity();
        registerSubstitute(id, name(id));
        assertTrue(dao.synchronizeIdentity(name(id), id).successful());
        assertTrue(dao.synchronizeIdentity(name(other), other).successful());
        assertFalse(dao.migrateNameChange(name(id), name(other), other).successful());
        assertSubstitute(id, name(id));
        assertEquals(name(id), dao.getPlayer(id).getName());
        assertEquals(name(other), dao.getPlayer(other).getName());
    }

    @Test
    void frozenUuidMigrationPreservesMembershipAndIsIdempotent() throws Exception {
        var id = identity();
        var target = identity();
        registerSubstitute(id, name(id));
        assertTrue(dao.synchronizeIdentity(name(id), id).successful());
        var mapping =
                new ink.ziip.championshipscore.api.player.entry.PlayerUuidMigration(
                        name(id), id, target);
        assertTrue(dao.migrateIdentities(List.of(mapping)) > 0);
        assertEquals(0, dao.migrateIdentities(List.of(mapping)));
        assertNull(dao.getPlayer(id));
        assertSubstitute(target, name(id));
        var login = dao.synchronizeIdentity(name(id), target);
        assertTrue(login.successful());
        assertTrue(login.membership().substitute());
        assertEquals(17, login.membership().teamId());
    }

    @Test
    void sameNameNeverAuthorizesTakingAnotherUuidOrItsTeam() throws Exception {
        var id = identity();
        var user = name(id);
        var other = identity();
        registerSubstitute(id, user);
        assertFalse(dao.synchronizeIdentity(user, other).successful());
        assertSubstitute(id, user);
        assertTrue(dao.synchronizeIdentity(user, id).successful());
        assertFalse(dao.synchronizeIdentity(user, other).successful());
        assertTrue(dao.hasIdentity(id, user));
        assertNull(dao.getPlayer(other));
        assertSubstitute(id, user);
    }

    @Test
    void approvedRenameKeepsSubstituteRoleAndReplaysSafely() throws Exception {
        var id = identity();
        var user = name(id);
        var updated = identity();
        var renamed = name(updated);
        registerSubstitute(id, user);
        assertTrue(dao.synchronizeIdentity(user, id).successful());
        assertTrue(dao.migrateNameChange(user, renamed, updated).successful());
        assertSubstitute(updated, renamed);
        assertTrue(dao.migrateNameChange(user, renamed, updated).successful());
        assertSubstitute(updated, renamed);
        assertNull(dao.getPlayer(id));
    }

    @Test
    void caseChangeDoesNotResetSubstituteOrTakeForeignPoints() throws Exception {
        var id = identity();
        var user = name(id);
        var unrelated = identity();
        registerSubstitute(id, user);
        try (var c = pool.getConnection();
                var insert =
                        c.prepareStatement(
                                "INSERT INTO"
                                    + " player_points(uuid,username,teamId,team,rivalId,rival,game,area,`round`,points,`time`)"
                                    + " VALUES(?,?,17,'t',0,'','AceRace','trial','r',7,'0')")) {
            insert.setString(1, unrelated.toString());
            insert.setString(2, user);
            insert.executeUpdate();
        }
        var changed = user.toUpperCase(java.util.Locale.ROOT);
        assertTrue(dao.synchronizeIdentity(changed, id).successful());
        assertSubstitute(id, changed);
        try (var c = pool.getConnection();
                var read = c.prepareStatement("SELECT username FROM player_points WHERE uuid=?")) {
            read.setString(1, unrelated.toString());
            try (var rows = read.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(user, rows.getString(1));
            }
        }
    }

    @Test
    void simultaneousNewAndDuplicateLoginsProduceOneRowPerIdentity() throws Exception {
        UUID[] ids = new UUID[8];
        String[] names = new String[ids.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = identity();
            names[i] = name(ids[i]);
        }
        var gate = new CyclicBarrier(16);
        try (var executor = Executors.newFixedThreadPool(16)) {
            var attempts = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 16; i++) {
                int slot = i % ids.length;
                attempts.add(
                        executor.submit(
                                () -> {
                                    gate.await(10, TimeUnit.SECONDS);
                                    return dao.synchronizeIdentity(names[slot], ids[slot])
                                            .successful();
                                }));
            }
            for (var attempt : attempts) assertTrue(attempt.get(30, TimeUnit.SECONDS));
        }
        try (var c = pool.getConnection();
                var find = c.prepareStatement("SELECT username FROM players WHERE uuid=?")) {
            for (int i = 0; i < ids.length; i++) {
                find.setString(1, ids[i].toString());
                try (var rows = find.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(names[i], rows.getString(1));
                    assertFalse(rows.next());
                }
                assertFalse(dao.synchronizeIdentity(names[i], ids[i]).changed());
            }
        }
    }
}
