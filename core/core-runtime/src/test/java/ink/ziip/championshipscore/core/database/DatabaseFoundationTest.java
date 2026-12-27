package ink.ziip.championshipscore.core.database;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.chat.PublicChatMute;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.daily.entry.*;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.core.daily.stats.LaserShowdownStats;
import ink.ziip.championshipscore.core.database.chat.PublicChatMuteDaoImpl;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDaoImpl;
import ink.ziip.championshipscore.core.database.event.ActiveEventDaoImpl;
import ink.ziip.championshipscore.core.database.event.VotePoolDaoImpl;
import ink.ziip.championshipscore.core.database.map.MapRecordRenameMigration;
import ink.ziip.championshipscore.core.database.map.MapRegistryDao;
import ink.ziip.championshipscore.core.database.player.PlayerDaoImpl;
import ink.ziip.championshipscore.core.database.rank.RankDaoImpl;
import ink.ziip.championshipscore.core.database.team.TeamDaoImpl;
import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.core.event.EventStateStore.*;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

class DatabaseFoundationTest {
    private final Map<Field, Object> settings = new HashMap<>();
    private final RuntimePlugin plugin = mock(RuntimePlugin.class);
    private final DatabaseManager database = new DatabaseManager(plugin);
    private final UUID player = UUID.randomUUID();
    private static final GameTypeEnum GAME = GameTypeEnum.Bingo;
    @TempDir Path folder;

    @BeforeEach
    void configure() throws Exception {
        for (var field : CCConfig.class.getFields())
            if (field.getName().startsWith("DATABASE_")) settings.put(field, field.get(null));
        when(plugin.paths())
                .thenReturn(ink.ziip.championshipscore.core.config.PluginPaths.of(folder));
        when(plugin.getDatabaseManager()).thenReturn(database);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        CCConfig.DATABASE_POOL_SIZE = 2;
        CCConfig.DATABASE_SSL_MODE = "disable";
    }

    @AfterEach
    void close() throws Exception {
        database.unload();
        for (var entry : settings.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test
    void verifiesServerPropertiesAndRejectsSchemaLists() {
        CCConfig.DATABASE_SSL_ROOT_CERT = "/tmp/certs/a&b.crt";
        CCConfig.DATABASE_SSL_MODE = "verify-full";
        var pg = DatabaseManager.getProperties(SqlDialect.POSTGRESQL, 2, 3);
        assertEquals("verify-full", pg.getProperty("sslmode"));
        assertEquals("true", pg.getProperty("ssl"));
        assertEquals("3", pg.getProperty("socketTimeout"));
        assertEquals("/tmp/certs/a&b.crt", pg.getProperty("sslrootcert"));
        CCConfig.DATABASE_SCHEMA = "public,untrusted";
        assertThrows(
                IllegalArgumentException.class,
                () -> DatabaseManager.getProperties(SqlDialect.POSTGRESQL, 2, 3));
        CCConfig.DATABASE_SSL_MODE = "require";
        var maria = DatabaseManager.getProperties(SqlDialect.MARIADB, 2, 3);
        assertEquals("trust", maria.getProperty("sslMode"));
        assertEquals("2000", maria.getProperty("connectTimeout"));
        assertEquals("/tmp/certs/a&b.crt", maria.getProperty("serverSslCert"));
        assertEquals(
                "REQUIRED",
                DatabaseManager.getProperties(SqlDialect.MYSQL, 2, 3).getProperty("sslMode"));
    }

    @Test
    void upgradesUnversionedSQLiteKeysAndReleaseState() throws Exception {
        CCConfig.DATABASE_TYPE = "SQLITE";
        CCConfig.DATABASE_SQLITE_FILE = folder.resolve("legacy.db").toString();
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + CCConfig.DATABASE_SQLITE_FILE);
                var sql = db.createStatement()) {
            sql.execute(
                    """
                    CREATE TABLE daily_player_records (
                        uuid TEXT, username TEXT, game TEXT, map TEXT, mapRevision TEXT, rulesHash TEXT,
                        recordType TEXT, durationMs INTEGER, matchId TEXT, achievedBy TEXT, achievedAt INTEGER,
                        PRIMARY KEY (uuid,game,map,mapRevision,rulesHash,recordType))
                    """);
            sql.execute(
                    "INSERT INTO daily_player_records VALUES"
                        + " ('a','Runner','Bingo','Test','v1','h','BINGO_FIRST_LINE',100,'m',null,20)");
            sql.execute(
                    """
                    CREATE TABLE remote_bingo_matches (
                        matchId TEXT, epoch INTEGER, workerId TEXT, ownerInstance TEXT, state TEXT,
                        manifest BLOB, updatedAt INTEGER, PRIMARY KEY (matchId,epoch))
                    """);
            sql.execute(
                    "INSERT INTO remote_bingo_matches VALUES"
                            + " ('m',1,'worker','core','FINISHED',X'00',1)");
        }
        database.loadAsync().toCompletableFuture().get(45, TimeUnit.SECONDS);
        try (var db = database.getConnection()) {
            assertEquals("1", scalar(db, "SELECT workerReleased FROM remote_bingo_matches"));
            assertEquals("1", scalar(db, "SELECT recordRank FROM daily_player_records"));
            assertEquals(
                    "7",
                    scalar(
                            db,
                            "SELECT pk FROM pragma_table_info('daily_player_records') WHERE"
                                    + " name='recordRank'"));
        }
    }

    @Test
    void sqliteWal() throws Exception {
        CCConfig.DATABASE_TYPE = "SQLITE";
        CCConfig.DATABASE_SQLITE_FILE = "sub/cc.db";
        exercise(SqlDialect.SQLITE);
        assertEquals(Connection.TRANSACTION_SERIALIZABLE, database.identityTransactionIsolation());
        try (var connection = database.getConnection();
                var other =
                        DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("sub/cc.db"));
                var statement = other.createStatement()) {
            statement.execute("PRAGMA busy_timeout=1");
            // No writes yet. BEGIN IMMEDIATE must already exclude a second writer.
            connection.setAutoCommit(false);
            var busy = assertThrows(SQLException.class, () -> statement.execute("BEGIN IMMEDIATE"));
            assertTrue(SqlDialect.SQLITE.isRetryableConflict(busy));
            connection.rollback();
        }
    }

    /** Uses only a fresh, randomly named database on the explicitly supplied local test port. */
    @ParameterizedTest
    @ValueSource(strings = {"public", "cc_core_test"})
    @EnabledIfSystemProperty(named = "test.postgres.port", matches = "[0-9]+")
    void postgres18(String schema) throws Exception {
        CCConfig.DATABASE_TYPE = "POSTGRES";
        CCConfig.DATABASE_SCHEMA = schema;
        CCConfig.DATABASE_ADDRESS = "127.0.0.1";
        CCConfig.DATABASE_PORT = Integer.getInteger("test.postgres.port");
        CCConfig.DATABASE_USERNAME = System.getProperty("user.name");
        CCConfig.DATABASE_PASSWORD = "";
        String name = "cc_" + UUID.randomUUID().toString().replace("-", "");
        CCConfig.DATABASE_NAME = name;
        String base = "jdbc:postgresql://127.0.0.1:" + CCConfig.DATABASE_PORT + "/";
        try (var admin =
                        DriverManager.getConnection(
                                base + "postgres", CCConfig.DATABASE_USERNAME, "");
                var statement = admin.createStatement()) {
            assertEquals(18, admin.getMetaData().getDatabaseMajorVersion());
            statement.execute("CREATE DATABASE " + name);
            try {
                try (var db =
                                DriverManager.getConnection(
                                        base + name, CCConfig.DATABASE_USERNAME, "");
                        var create = db.createStatement()) {
                    create.execute("CREATE SCHEMA IF NOT EXISTS " + schema);
                }
                exercise(SqlDialect.POSTGRESQL);
            } finally {
                database.unload();
                statement.execute("DROP DATABASE " + name);
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.mariadb.port", matches = "[0-9]+")
    void mariaDB() throws Exception {
        exerciseServer(SqlDialect.MARIADB, Integer.getInteger("test.mariadb.port"));
    }

    @Test
    @EnabledIfSystemProperty(named = "test.mysql.port", matches = "[0-9]+")
    void mysql() throws Exception {
        exerciseServer(SqlDialect.MYSQL, Integer.getInteger("test.mysql.port"));
    }

    private void exerciseServer(SqlDialect type, int port) throws Exception {
        CCConfig.DATABASE_TYPE = type.name();
        CCConfig.DATABASE_ADDRESS = "127.0.0.1";
        CCConfig.DATABASE_PORT = port;
        CCConfig.DATABASE_USERNAME = System.getenv("CC_TEST_DB_USER");
        CCConfig.DATABASE_PASSWORD = System.getenv("CC_TEST_DB_PASSWORD");
        String name = "cc_" + UUID.randomUUID().toString().replace("-", "");
        CCConfig.DATABASE_NAME = name;
        String adminUrl =
                "jdbc:"
                        + type.name().toLowerCase(Locale.ROOT)
                        + "://127.0.0.1:"
                        + port
                        + "/?sslMode="
                        + (type == SqlDialect.MYSQL ? "DISABLED" : "disable");
        try (var admin =
                        DriverManager.getConnection(
                                adminUrl, CCConfig.DATABASE_USERNAME, CCConfig.DATABASE_PASSWORD);
                var statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
            try {
                exercise(type);
            } finally {
                database.unload();
                statement.execute("DROP DATABASE " + name);
            }
        }
    }

    private void exercise(SqlDialect dialect) throws Exception {
        for (int boot = 0; boot < 2; boot++) {
            database.loadAsync().toCompletableFuture().get(45, TimeUnit.SECONDS);
            assertEquals(dialect, database.dialect());
            try (var connection = database.getConnection()) {
                assertEquals(dialect, SqlDialect.detect(connection));
                assertTrue(DatabaseMigrationController.hasIdentityConstraints(connection));
                if (dialect == SqlDialect.SQLITE) {
                    assertEquals("wal", scalar(connection, "PRAGMA journal_mode"));
                    assertEquals("1", scalar(connection, "PRAGMA foreign_keys"));
                    assertEquals("30000", scalar(connection, "PRAGMA busy_timeout"));
                    assertEquals("1", scalar(connection, "PRAGMA synchronous"));
                    assertEquals("2", scalar(connection, "PRAGMA temp_store"));
                } else if (dialect == SqlDialect.POSTGRESQL)
                    assertEquals(CCConfig.DATABASE_SCHEMA, connection.getSchema());
                assertEquals(
                        Integer.toString(DatabaseMigrationController.registry().size()),
                        scalar(connection, "SELECT COUNT(*) FROM cc_schema_migrations"));
            }
            if (boot == 0) database.unload();
        }
        // Exercise upgrades independently of the current baseline and preserve existing rows.
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute("DELETE FROM cc_schema_migrations WHERE version > 17");
            statement.execute("DROP TABLE cc_maps");
            statement.execute("DROP TABLE cc_active_event");
            statement.execute("DROP TABLE cc_public_chat_mutes");
            statement.execute(
                    "DROP INDEX idx_team_members_team_id"
                            + (dialect.isMySqlFamily() ? " ON team_members" : ""));
            statement.execute("ALTER TABLE daily_map_player_stats DROP COLUMN metricsJson");
            statement.execute(
                    "INSERT INTO daily_map_player_stats (uuid, username, game, map, updatedAt)"
                            + " VALUES ('legacy','Legacy','Bingo','legacy',1)");
            new DatabaseMigrationController(plugin).migrate(connection);
            assertEquals(
                    "{}",
                    scalar(
                            connection,
                            "SELECT COALESCE(metricsJson,'{}') FROM daily_map_player_stats"));
            statement.execute("DELETE FROM daily_map_player_stats WHERE uuid='legacy'");
            // Also exercise an already-installed v22 table, independently of the new baseline.
            statement.execute("DELETE FROM cc_schema_migrations WHERE version=23");
            statement.execute("ALTER TABLE cc_active_event DROP COLUMN finaleJson");
            new DatabaseMigrationController(plugin).migrate(connection);
            statement.execute("DELETE FROM cc_schema_migrations WHERE version=24");
            statement.execute("DROP TABLE cc_vote_pool");
            new DatabaseMigrationController(plugin).migrate(connection);
            assertEquals(
                    "vote-pool-state",
                    scalar(connection, "SELECT name FROM cc_schema_migrations WHERE version=24"));
            // Stored names follow the renamed enum, including JSON that would decode to null.
            statement.execute("DELETE FROM cc_schema_migrations WHERE version=25");
            statement.execute(
                    "INSERT INTO daily_map_player_stats (uuid, username, game, map, updatedAt)"
                            + " VALUES ('legacy','Legacy','FrostbiteFrenzy','legacy',1)");
            statement.execute(
                    "INSERT INTO cc_vote_pool (id,restricted,gamesJson,updatedAt) VALUES"
                            + " (1,TRUE,'[\"FrostbiteFrenzy\",\"FrostbiteConquest\"]',1)");
            new DatabaseMigrationController(plugin).migrate(connection);
            assertEquals(
                    "FrostbiteShowdown",
                    scalar(connection, "SELECT game FROM daily_map_player_stats"));
            assertEquals(
                    "[\"FrostbiteShowdown\",\"FrostbiteConquest\"]",
                    scalar(connection, "SELECT gamesJson FROM cc_vote_pool"));
            statement.execute("DELETE FROM daily_map_player_stats WHERE uuid='legacy'");
            statement.execute("DELETE FROM cc_vote_pool");
        }
        votePool();
        roster();
        scoringAndMaps();
        eventAndChat();
        bingo();
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            return rows.getString(1);
        }
    }

    private void roster() {
        var players = new PlayerDaoImpl(plugin);
        assertTrue(players.synchronizeIdentity("runner", player).successful());
        var teams = new TeamDaoImpl(plugin);
        int red = teams.addTeam("Red", "red", "#ff0000");
        int blue = teams.addTeam("Blue", "blue", "#0000ff");
        assertTrue(red > 0 && blue > red);
        assertTrue(teams.addTeamMember(red, player, "runner"));
        assertTrue(teams.moveTeamMember(red, blue, player, "runner"));
        assertTrue(players.migrateNameChange("runner", "Runner", null).successful());
        assertEquals("Runner", players.getPlayer("runner").getName());
        assertEquals(blue, teams.getTeamMembers("Runner").iterator().next().getTeamId());
        assertTrue(
                teams.replaceAllTeams(
                        List.of(
                                new TeamImportEntry(
                                        "Azure",
                                        "blue",
                                        "#0000ff",
                                        List.of(
                                                new TeamImportEntry.Member(
                                                        player, "Runner", true)))),
                        false));
        var roster = teams.readRoster().getFirst();
        assertEquals(blue, roster.id());
        assertEquals(Set.of(player), roster.substitutes());
        players.removeUnknown(Set.of(player));
        assertTrue(players.hasIdentity(player, "Runner"));
    }

    private void scoringAndMaps() throws Exception {
        var ranks = new RankDaoImpl(plugin);
        UUID run = UUID.randomUUID();
        ranks.addGameStatus(
                GameStatusEntry.builder().game(GAME).time("now").runId(run).order(1).build());
        var status = ranks.getGameStatusList().orElseThrow().getFirst();
        var score =
                PlayerPointEntry.builder()
                        .transactionId(UUID.randomUUID())
                        .uuid(player)
                        .username("Runner")
                        .runId(run)
                        .teamId(1)
                        .team("Azure")
                        .rival("")
                        .area("Original")
                        .game(GAME)
                        .points(10)
                        .round("1")
                        .time("now")
                        .build();
        assertTrue(ranks.addPlayerPoints(List.of(score, score)));
        assertEquals(1, ranks.getAllValidPlayerPoints().orElseThrow().size());
        var maps = new MapRegistryDao(database::getConnection);
        long key = maps.ensureRegistered(GAME, "old", "Original");
        var daily = new DailyStatsDaoImpl(plugin);
        var result =
                new DailyMatchResultEntry(
                        UUID.randomUUID(),
                        player,
                        "Runner",
                        GAME,
                        "old",
                        "blue",
                        1,
                        true,
                        2,
                        5,
                        100);
        var stats =
                new DailyMapStatEntry(
                        player,
                        "Runner",
                        GAME,
                        "old",
                        1,
                        1,
                        5,
                        2,
                        1,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        100,
                        LaserShowdownStats.EMPTY,
                        Map.of("bonus", 3L));
        var batch = List.of(new DailyMatchAward(result, stats, List.of()));
        assertEquals(batch, daily.saveMatch(batch));
        assertTrue(daily.saveMatch(batch).isEmpty());
        assertEquals(1, daily.getPlayerStats().getFirst().wins());
        assertEquals(1, daily.getMatchResultMapAggregates().getFirst().wins());
        var record =
                new DailyRecordEntry(
                        player,
                        "Runner",
                        GAME,
                        "old",
                        "r1",
                        "hash",
                        DailyRecordType.BINGO_FIRST_LINE,
                        500,
                        result.matchId(),
                        player,
                        200);
        daily.saveRecords(List.of(record));
        assertEquals(List.of(record), daily.getPlayerRecords());
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            var counts =
                    MapRecordRenameMigration.migrate(
                            connection, GAME, "old", "new", "Original", "Final");
            assertEquals(4, counts.total());
            connection.commit();
        }
        assertEquals(key, maps.ensureRegistered(GAME, "new", "Final"));
        assertEquals("new", daily.getPlayerRecords().getFirst().map());
        assertEquals(stats.metrics(), daily.getPlayerMapStats().getFirst().metrics());
        assertEquals("Final", ranks.getAllValidPlayerPoints().orElseThrow().getFirst().getArea());
        ranks.undoGame(status, List.of(score));
        assertTrue(ranks.addPlayerPoint(score));
        assertTrue(ranks.getAllValidPlayerPoints().orElseThrow().isEmpty());
    }

    private void votePool() {
        var dao = new VotePoolDaoImpl(database::getConnection);
        var redis = mock(RedisManager.class);
        when(plugin.getRedisManager()).thenReturn(redis);
        var store = new VotePoolStore(plugin);
        assertNull(dao.load());
        assertNull(store.load());
        var games = List.of(GameTypeEnum.LaserBox, GAME);
        store.saveRestricted(games);
        assertEquals(new VotePoolOverride(true, games), dao.load());
        var other = new VotePoolStore(plugin);
        assertEquals(store.load(), other.load());
        other.saveAll();
        assertEquals(VotePoolOverride.ALL, new VotePoolStore(plugin).load());
        assertTrue(store.load().restricted());
        store.reloadFromDatabase();
        assertEquals(VotePoolOverride.ALL, store.load());
        store.clear();
        assertNull(dao.load());
        verify(redis, times(3))
                .publishDatabaseChange("vote-pool-changed", DatabaseSyncDomain.EVENT);
    }

    private void eventAndChat() {
        var events = new ActiveEventDaoImpl(database::getConnection);
        var event =
                new ActiveEvent(
                        UUID.randomUUID().toString(),
                        "cup",
                        "Cup",
                        false,
                        List.of(new EventGame(GAME, "", "Bingo")),
                        List.of(1.5));
        assertNull(events.load());
        assertTrue(events.insertIfAbsent(event));
        assertFalse(events.insertIfAbsent(event));
        events.save(event);
        assertEquals(event, events.load());
        var outcome =
                new FinaleOutcome(GameTypeEnum.Dodgebolt, "Red", FinaleResolution.FORCE_WIN, 1);
        assertFalse(events.updateFinale("other-event", outcome));
        assertTrue(events.updateFinale(event.id(), outcome));
        assertEquals(outcome, events.load().finale());
        assertTrue(events.markArchived(event.id()));
        assertTrue(events.load().archived());
        var chat = new PublicChatMuteDaoImpl(database::getConnection);
        var mute = new PublicChatMute(player, "Runner", "spam", "mod", 100, 200);
        assertTrue(chat.importIfEmpty(List.of(mute)));
        assertFalse(chat.importIfEmpty(List.of(mute)));
        chat.save(mute);
        assertEquals(Map.of(player, mute), chat.load());
        assertTrue(chat.delete(player));
        assertTrue(chat.load().isEmpty());
    }

    private void bingo() throws SQLException {
        var id = UUID.randomUUID();
        var manifest =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        id,
                        1,
                        1,
                        "worker",
                        MatchRunMode.EVENT,
                        60,
                        1,
                        "test",
                        new BingoScoringRules(1, List.of(1), 0, 0, 0),
                        new BingoRuntimeRules(
                                new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                                false,
                                45,
                                List.of(),
                                BingoIntroductionMode.ADVENTURE,
                                null,
                                null,
                                new WorldMatchPresentation(Map.of())),
                        BingoDeck.shared(
                                List.of(
                                        new BingoTaskSpec(
                                                0, "stone", "item", Map.of("material", "STONE")))),
                        List.of(),
                        List.of());
        var store = new RemoteWorldStore(database::getConnection, () -> "Core-A");
        store.create(manifest);
        store.create(manifest);
        assertEquals(1, store.outstandingMatches().size());
        assertTrue(
                new RemoteWorldStore(database::getConnection, () -> "core-a")
                        .outstandingMatches()
                        .isEmpty());
        var event =
                MatchMessages.event(id, 1, 1, MatchEventType.READY, Map.of(), Clock.systemUTC());
        assertTrue(store.recordProcessed(event, MatchState.READY));
        assertFalse(store.recordProcessed(event, MatchState.READY));
        assertTrue(
                store.reconcileRelease(
                        MatchMessages.event(
                                id,
                                1,
                                2,
                                MatchEventType.RELEASED,
                                Map.of("worlds", "reset"),
                                Clock.systemUTC())));
        assertTrue(store.outstandingMatches().isEmpty());
    }
}
