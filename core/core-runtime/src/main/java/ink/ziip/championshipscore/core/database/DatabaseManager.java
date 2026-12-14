package ink.ziip.championshipscore.core.database;

import com.zaxxer.hikari.HikariDataSource;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * Connection pool plus the single entry point for schema provisioning.
 *
 * <p>Schema changes must append a new version to DatabaseMigrationController.MIGRATIONS and update
 * database/schema.sql. Never modify or remove historical migrations, or execute schema changes
 * directly in this manager or a DAO.
 */
public class DatabaseManager extends BaseManager {
    private static final String DATA_POOL_NAME = "ChampionshipsCoreHikariPool";
    private volatile SqlDialect dialect = SqlDialect.MARIADB;
    private volatile HikariDataSource dataSource;
    private volatile boolean shuttingDown;
    private volatile boolean identityConstraints;
    private final LifecycleTasks bootstrapTasks = new LifecycleTasks("cc-database-bootstrap", 1);

    private final LifecycleTasks queries = new LifecycleTasks("cc-database-queries", 512);

    @FunctionalInterface
    public interface DatabaseCall<T> {
        T run() throws java.sql.SQLException;
    }

    public <T> java.util.concurrent.CompletableFuture<T> submit(DatabaseCall<T> call) {
        return query(
                () -> {
                    try {
                        return call.run();
                    } catch (java.sql.SQLException failure) {
                        throw new java.util.concurrent.CompletionException(failure);
                    }
                });
    }

    public <T> java.util.concurrent.CompletableFuture<T> query(
            java.util.function.Supplier<T> action) {
        return queries.supply(action);
    }

    public java.util.concurrent.CompletableFuture<Void> execute(Runnable action) {
        return queries.submit(action);
    }

    public DatabaseManager(@NotNull RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadAsync()
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(Level.SEVERE, "Database bootstrap failed", failure);
                        });
    }

    private void configureAndInitialize() {
        initialize(SqlDialect.configured(CCConfig.DATABASE_TYPE));
    }

    public SqlDialect dialect() {
        return dialect;
    }

    public boolean isInitialized() {
        var pool = dataSource;
        return !shuttingDown && pool != null && !pool.isClosed();
    }

    /** Establishes the pool and applies schema migrations without blocking the server thread. */
    public CompletionStage<Void> loadAsync() {
        bootstrapTasks.start();
        queries.start();
        shuttingDown = false;
        return bootstrapTasks.submit(this::configureAndInitialize);
    }

    private void preloadClass(String className) {
        try {
            Class.forName(className);
        } catch (ClassNotFoundException | LinkageError failure) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Unable to preload optional database class "
                                    + className
                                    + "; shutdown may report a driver class-loading error.",
                            failure);
        } catch (SecurityException failure) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Database class preloading was blocked for " + className + ".",
                            failure);
        }
    }

    @Override
    public void unload() {
        shuttingDown = true;
        queries.close();
        bootstrapTasks.close();
        HikariDataSource current = dataSource;
        dataSource = null;
        if (current != null) current.close();
    }

    private void initialize(SqlDialect type) throws IllegalStateException {
        var token = bootstrapTasks.token();
        if (shuttingDown) throw new IllegalStateException("Database is shutting down");
        HikariDataSource candidate = new HikariDataSource();
        try {
            candidate.setPoolName(DATA_POOL_NAME);
            String driver =
                    switch (type) {
                        case MARIADB -> {
                            // Hikari may load the close packet after plugin classloader shutdown.
                            preloadClass("org.mariadb.jdbc.message.client.QuitPacket");
                            yield "org.mariadb.jdbc.Driver";
                        }
                        case MYSQL -> "com.mysql.cj.jdbc.Driver";
                        case POSTGRESQL -> "org.postgresql.Driver";
                        case SQLITE -> "org.sqlite.JDBC";
                    };
            preloadClass(driver);
            candidate.setDriverClassName(driver);
            int connect = Math.max(1, CCConfig.DATABASE_CONNECT_TIMEOUT_SECONDS);
            if (type == SqlDialect.SQLITE) configureSQLite(candidate, connect);
            else configureServer(candidate, type, connect);

            boolean indexedIdentities;
            try (Connection connection = candidate.getConnection()) {
                // Schema upgrades are version-controlled; see DatabaseMigrationController.
                new DatabaseMigrationController(plugin).migrate(connection);
                indexedIdentities = DatabaseMigrationController.hasIdentityConstraints(connection);
            }
            token.publish(
                    () -> {
                        HikariDataSource previous = dataSource;
                        dialect = type;
                        identityConstraints = indexedIdentities;
                        dataSource = candidate;
                        if (previous != null) previous.close();
                    });
        } catch (SQLException | RuntimeException failure) {
            try {
                candidate.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            if (failure instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("Failed to initialize " + type + " database.", failure);
        }
    }

    private void configureSQLite(HikariDataSource pool, int connect) {
        Path file = Path.of(CCConfig.DATABASE_SQLITE_FILE);
        if (!file.isAbsolute()) file = plugin.getDataFolder().toPath().resolve(file);
        file = file.toAbsolutePath().normalize();
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot create SQLite database directory", failure);
        }
        pool.setJdbcUrl("jdbc:sqlite:" + file);
        pool.setMaximumPoolSize(1);
        pool.setMinimumIdle(1);
        pool.setMaxLifetime(0);
        pool.setKeepaliveTime(0);
        pool.setConnectionTimeout(Math.max(30_000L, connect * 1000L));
        pool.addDataSourceProperty("journal_mode", "WAL");
        pool.addDataSourceProperty("synchronous", "NORMAL");
        pool.addDataSourceProperty("foreign_keys", "ON");
        pool.addDataSourceProperty("busy_timeout", "30000");
        pool.addDataSourceProperty("temp_store", "MEMORY");
        pool.addDataSourceProperty("transaction_mode", "IMMEDIATE");
    }

    private static void configureServer(HikariDataSource pool, SqlDialect type, int connect) {
        pool.setJdbcUrl(
                "jdbc:"
                        + type.name().toLowerCase(Locale.ROOT)
                        + "://"
                        + CCConfig.DATABASE_ADDRESS
                        + ":"
                        + CCConfig.DATABASE_PORT
                        + "/"
                        + CCConfig.DATABASE_NAME);
        pool.setUsername(CCConfig.DATABASE_USERNAME);
        pool.setPassword(CCConfig.DATABASE_PASSWORD);
        pool.setMaximumPoolSize(CCConfig.DATABASE_POOL_SIZE);
        pool.setMaxLifetime(1800000);
        pool.setKeepaliveTime(30000);
        pool.setConnectionTimeout(connect * 1000L);
        pool.setDataSourceProperties(
                getProperties(
                        type, connect, Math.max(1, CCConfig.DATABASE_SOCKET_TIMEOUT_SECONDS)));
    }

    static Properties getProperties(SqlDialect type, int connect, int socket) {
        Properties properties = new Properties();
        String mode = CCConfig.DATABASE_SSL_MODE.strip().toLowerCase(Locale.ROOT);
        if (mode.isEmpty()) mode = CCConfig.DATABASE_TLS ? "verify-full" : "disable";
        if (!Set.of("disable", "prefer", "require", "verify-ca", "verify-full").contains(mode))
            throw new IllegalArgumentException("Invalid database.ssl-mode");
        String cert = CCConfig.DATABASE_SSL_ROOT_CERT;
        if (type == SqlDialect.POSTGRESQL) {
            if (!CCConfig.DATABASE_SCHEMA.matches("[A-Za-z_][A-Za-z0-9_]{0,62}"))
                throw new IllegalArgumentException("Invalid database.schema");
            properties.setProperty("currentSchema", CCConfig.DATABASE_SCHEMA);
            properties.setProperty("sslmode", mode);
            if (!mode.equals("disable")) properties.setProperty("ssl", "true");
            if (!cert.isBlank()) properties.setProperty("sslrootcert", cert);
            properties.setProperty("connectTimeout", Integer.toString(connect));
            properties.setProperty("socketTimeout", Integer.toString(socket));
            properties.setProperty("tcpKeepAlive", "true");
            properties.setProperty("reWriteBatchedInserts", "true");
            properties.setProperty("ApplicationName", "ChampionshipsCore");
            return properties;
        }
        boolean maria = type == SqlDialect.MARIADB;
        properties.setProperty(
                "connectTimeout", Long.toString(Math.min(Integer.MAX_VALUE, connect * 1000L)));
        properties.setProperty(
                "socketTimeout", Long.toString(Math.min(Integer.MAX_VALUE, socket * 1000L)));
        properties.setProperty(
                "sslMode",
                switch (mode) {
                    case "disable" -> maria ? "disable" : "DISABLED";
                    case "prefer" -> maria ? "allow" : "PREFERRED";
                    case "require" -> maria ? "trust" : "REQUIRED";
                    case "verify-ca" -> maria ? "verify-ca" : "VERIFY_CA";
                    default -> maria ? "verify-full" : "VERIFY_IDENTITY";
                });
        if (!cert.isBlank()) {
            if (maria) properties.setProperty("serverSslCert", cert);
            else {
                properties.setProperty(
                        "trustCertificateKeyStoreUrl", Path.of(cert).toUri().toString());
                properties.setProperty("trustCertificateKeyStoreType", "PKCS12");
            }
        }
        properties.setProperty("useServerPrepStmts", "true");
        if (maria) return properties;
        properties.put("cachePrepStmts", "true");
        properties.put("prepStmtCacheSize", "250");
        properties.put("prepStmtCacheSqlLimit", "2048");
        properties.put("useLocalSessionState", "true");
        properties.put("useLocalTransactionState", "true");

        properties.put("rewriteBatchedStatements", "true");
        properties.put("cacheResultSetMetadata", "true");
        properties.put("cacheServerConfiguration", "true");
        properties.put("elideSetAutoCommits", "true");
        properties.put("maintainTimeStats", "false");
        return properties;
    }

    public int identityTransactionIsolation() {
        if (dialect == SqlDialect.SQLITE) return Connection.TRANSACTION_SERIALIZABLE;
        // Unique keys arbitrate concurrent first inserts. Older schemas still need gap locks.
        return identityConstraints
                ? Connection.TRANSACTION_READ_COMMITTED
                : Connection.TRANSACTION_REPEATABLE_READ;
    }

    public Connection getConnection() throws SQLException {
        if (shuttingDown) throw new SQLException("ChampionshipsCore database is shutting down");
        HikariDataSource current = dataSource;
        if (current == null)
            throw new SQLException("ChampionshipsCore database has not been initialized");
        if (current.isClosed())
            throw new SQLException("ChampionshipsCore database connection pool is closed");
        return current.getConnection();
    }
}
