package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@Getter
public class CCConfig extends BaseConfigurationFile {
    private final String fileName = PluginPaths.RELATIVE.configFile().toString();
    private final String resourceName = "config.yml";

    public CCConfig(RuntimePlugin plugin) {
        super(plugin);
        gamesConfig = new GamesConfig(plugin, this);
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    static final List<Double> DEFAULT_ROUND_MULTIPLIERS = List.of(1D, 1.2D, 1.2D, 1.5D, 1.5D, 1.8D);

    private final GamesConfig gamesConfig;

    @Getter(lombok.AccessLevel.NONE)
    private GamesConfig stagedGames;

    // Only the final, validated pair is published. A failed root load discards the staged catalog.
    @Override
    public synchronized boolean initializeConfigurationChecked(java.nio.file.Path folder) {
        var candidate = new GamesConfig(plugin);
        if (!candidate.initializeConfigurationChecked(folder)) return false;
        stagedGames = candidate;
        try {
            if (!super.initializeConfigurationChecked(folder)) return false;
            gamesConfig.adopt(candidate);
            return true;
        } finally {
            stagedGames = null;
        }
    }

    boolean loaded() {
        return active.get() != null;
    }

    synchronized void updateGames(GamesConfigSnapshot games) {
        publish(readSnapshot(configuration, games));
    }

    synchronized void persistGames(YamlConfiguration document, GamesConfigSnapshot games)
            throws IOException {
        var next = readSnapshot(configuration, games);
        gamesConfig.saveAtomically(document, true);
        publish(next);
    }

    public @NotNull List<String> formalEventMaps(@NotNull GameTypeEnum game) {
        return gamesConfig.snapshot().entry(game).formalMaps();
    }

    static @NotNull List<Double> validateRoundMultipliers(List<Double> configured) {
        if (configured == null || configured.isEmpty()) {
            throw new IllegalArgumentException(
                    "weighted-score.round-multipliers must not be empty");
        }
        for (int index = 0; index < configured.size(); index++) {
            Double multiplier = configured.get(index);
            if (multiplier == null || !Double.isFinite(multiplier) || multiplier < 0D) {
                throw new IllegalArgumentException(
                        "Invalid weighted-score multiplier for round " + (index + 1));
            }
        }
        return List.copyOf(configured);
    }

    // Games
    public static volatile List<String> ENABLED_GAMES;

    // Mode
    @ConfigOption(path = "mode")
    public static volatile String MODE;

    /** Explicit opt-in for unattended game tests; permissions alone cannot enable them. */
    @ConfigOption(path = "test.enabled")
    public static volatile Boolean TEST_ENABLED = false;

    @ConfigOption(path = "test.auth.server-id")
    public static volatile String TEST_AUTH_SERVER_ID = "";

    @ConfigOption(path = "test.auth.hmac-secret")
    public static volatile String TEST_AUTH_HMAC_SECRET = "";

    @ConfigOption(path = "test.identity.base-url")
    public static volatile String TEST_IDENTITY_BASE_URL = "";

    @ConfigOption(path = "test.identity.key-id")
    public static volatile String TEST_IDENTITY_KEY_ID = "";

    @ConfigOption(path = "test.identity.hmac-secret")
    public static volatile String TEST_IDENTITY_HMAC_SECRET = "";

    @ConfigOption(path = "test.identity.allow-insecure-private-http")
    public static volatile Boolean TEST_IDENTITY_ALLOW_INSECURE_PRIVATE_HTTP = false;

    @ConfigOption(path = "test.identity.connect-timeout-seconds")
    public static volatile int TEST_IDENTITY_CONNECT_TIMEOUT_SECONDS = 5;

    @ConfigOption(path = "test.identity.request-timeout-seconds")
    public static volatile int TEST_IDENTITY_REQUEST_TIMEOUT_SECONDS = 15;

    // Daily public-play mode. Only games with a registered DailyGameAdapter are admitted.
    public static volatile List<String> DAILY_ENABLED_GAMES;

    @Getter(lombok.AccessLevel.NONE)
    private final AtomicReference<CoreConfigSnapshot> active = new AtomicReference<>();

    public CoreConfigSnapshot snapshot() {
        return java.util.Objects.requireNonNull(active.get(), "Core configuration has not loaded");
    }

    public static boolean lazyArenaLoading(RuntimePlugin plugin) {
        var configs = plugin.getConfigurationManager();
        return configs != null
                && configs.getCCConfig().snapshot().worldVirtualization().lazyArenaLoading();
    }

    public DailyGameSettings dailyGame(GameTypeEnum game) {
        return java.util.Objects.requireNonNull(
                snapshot().gameplay().dailyGames().get(game), "Missing daily settings for " + game);
    }

    @Override
    public synchronized void loadFromConfiguration(@NotNull YamlConfiguration document) {
        if (loadingDefaults) return;
        var next =
                readSnapshot(
                        document, (stagedGames == null ? gamesConfig : stagedGames).snapshot());
        configuration = document;
        publish(next);
    }

    private CoreConfigSnapshot readSnapshot(YamlConfiguration document, GamesConfigSnapshot games) {
        var values = new HashMap<String, Object>();
        readValues(document)
                .forEach(
                        (field, value) ->
                                values.put(field.getAnnotation(ConfigOption.class).path(), value));
        return CoreConfigSnapshot.from(
                values, LocationConfig.lobby(values.get("lobby.location")), games);
    }

    @Override
    protected void beforeSaveDocument(YamlConfiguration document) {
        LocationConfig.writeCoordinates(
                document, "lobby.location", LocationConfig.lobby(document.get("lobby.location")));
    }

    public void setMaxPlayers(int count) {
        changeSetting("max-players", count);
    }

    public void setMode(String mode) {
        changeSetting("mode", mode);
    }

    private synchronized void changeSetting(String path, Object value) {
        var previous = configuration.get(path);
        configuration.set(path, value);
        try {
            var next = readSnapshot(configuration, gamesConfig.snapshot());
            saveRuntimeConfiguration();
            publish(next);
        } catch (java.io.IOException | RuntimeException error) {
            configuration.set(path, previous);
            throw new IllegalStateException("Cannot persist " + path, error);
        }
    }

    private void publish(CoreConfigSnapshot next) {
        // Legacy fields remain available to existing consumers. Snapshot readers see one revision.
        DATABASE_TYPE = next.database().type();
        DATABASE_SQLITE_FILE = next.database().sqliteFile();
        DATABASE_SCHEMA = next.database().schema();
        DATABASE_SSL_MODE = next.database().sslMode();
        DATABASE_SSL_ROOT_CERT = next.database().sslRootCert();
        DATABASE_CONNECT_TIMEOUT_SECONDS = next.database().connectTimeoutSeconds();
        DATABASE_SOCKET_TIMEOUT_SECONDS = next.database().socketTimeoutSeconds();
        DATABASE_ADDRESS = next.database().address();
        DATABASE_PORT = next.database().port();
        DATABASE_NAME = next.database().name();
        DATABASE_USERNAME = next.database().username();
        DATABASE_PASSWORD = next.database().password();
        DATABASE_POOL_SIZE = next.database().poolSize();
        REDIS_ENABLED = next.redis().enabled();
        REDIS_INSTANCE_ID = next.redis().instanceId();
        REDIS_URI = next.redis().uri();
        REDIS_NAMESPACE = next.redis().namespace();
        REDIS_CONSUMER_GROUP_PREFIX = next.redis().consumerGroupPrefix();
        REDIS_STREAM_MAX_LENGTH = next.redis().streamMaxLength();
        REDIS_BLOCK_TIMEOUT_MILLIS = next.redis().blockTimeoutMillis();
        REDIS_RECLAIM_IDLE_MILLIS = next.redis().reclaimIdleMillis();
        REDIS_MAX_DELIVERIES = next.redis().maxDeliveries();
        REDIS_RECONCILIATION_SECONDS = next.redis().reconciliationSeconds();
        WEB_LEADERBOARD_SYNC_ENABLED_GAMES = next.webSync().enabledGames();
        WEB_LEADERBOARD_SYNC_ENABLED = next.webSync().enabled();
        WEB_LEADERBOARD_SYNC_BASE_URL = next.webSync().baseUrl();
        WEB_LEADERBOARD_SYNC_KEY_ID = next.webSync().keyId();
        WEB_LEADERBOARD_SYNC_HMAC_SECRET = next.webSync().hmacSecret();
        WEB_LEADERBOARD_SYNC_ALLOW_INSECURE_PRIVATE_HTTP =
                next.webSync().allowInsecurePrivateHttp();
        WEB_LEADERBOARD_SYNC_INTERVAL_SECONDS = next.webSync().intervalSeconds();
        WEB_LEADERBOARD_SYNC_CONNECT_TIMEOUT_SECONDS = next.webSync().connectTimeoutSeconds();
        WEB_LEADERBOARD_SYNC_REQUEST_TIMEOUT_SECONDS = next.webSync().requestTimeoutSeconds();
        lazyArenaLoading = next.worldVirtualization().lazyArenaLoading();
        idleUnloadSeconds = next.worldVirtualization().idleUnloadSeconds();
        ephemeralCowCloning = next.worldVirtualization().ephemeralCowCloning();
        IDENTITY_MODE = next.identity().mode();
        IDENTITY_PROFILE_API_BASE_URL = next.identity().profileApiBaseUrl();
        IDENTITY_CONNECT_TIMEOUT_SECONDS = next.identity().connectTimeoutSeconds();
        IDENTITY_REQUEST_TIMEOUT_SECONDS = next.identity().requestTimeoutSeconds();
        TEST_ENABLED = next.test().enabled();
        TEST_AUTH_SERVER_ID = next.test().authServerId();
        TEST_AUTH_HMAC_SECRET = next.test().authHmacSecret();
        TEST_IDENTITY_BASE_URL = next.test().identityBaseUrl();
        TEST_IDENTITY_KEY_ID = next.test().identityKeyId();
        TEST_IDENTITY_HMAC_SECRET = next.test().identityHmacSecret();
        TEST_IDENTITY_ALLOW_INSECURE_PRIVATE_HTTP = next.test().identityAllowInsecurePrivateHttp();
        TEST_IDENTITY_CONNECT_TIMEOUT_SECONDS = next.test().identityConnectTimeoutSeconds();
        TEST_IDENTITY_REQUEST_TIMEOUT_SECONDS = next.test().identityRequestTimeoutSeconds();
        BINGO_EXECUTION_MODE = next.worldGames().bingoExecutionMode();
        MINEHUNT_EXECUTION_MODE = next.worldGames().mineHuntExecutionMode();
        WORLD_WORKER_ID = next.worldGames().workerId();
        WORLD_WORKER_SERVER = next.worldGames().workerServer();
        WORLD_PROXY_CHANNEL = next.worldGames().proxyChannel();
        WORLD_READY_TIMEOUT_SECONDS = next.worldGames().readyTimeoutSeconds();
        WORLD_ARRIVAL_TIMEOUT_SECONDS = next.worldGames().arrivalTimeoutSeconds();
        WORLD_HEARTBEAT_TIMEOUT_SECONDS = next.worldGames().heartbeatTimeoutSeconds();
        var transfer = next.worldGames().formalTransfer();
        WORLD_FORMAL_MAX_IN_FLIGHT = transfer.maxInFlight();
        WORLD_FORMAL_ATTEMPT_TIMEOUT_SECONDS = transfer.attemptTimeoutSeconds();
        WORLD_FORMAL_MAX_ATTEMPTS = transfer.maxAttempts();
        WORLD_FORMAL_STALL_TIMEOUT_SECONDS = transfer.stallTimeoutSeconds();
        WORLD_FORMAL_HARD_TIMEOUT_SECONDS = transfer.hardTimeoutSeconds();
        WORLD_FORMAL_MIN_ARRIVAL_SHARE = transfer.minArrivalShare();
        ENABLED_GAMES = next.gameplay().enabledGames();
        MODE = next.gameplay().mode();
        DAILY_ENABLED_GAMES = next.gameplay().dailyEnabledGames();
        MAX_PLAYERS = next.gameplay().maxPlayers();
        WHITELIST = next.gameplay().whitelist();
        WEIGHTED_SCORE = next.gameplay().weightedScore();
        WEIGHTED_SCORE_ROUND_MULTIPLIERS = next.gameplay().weightedScoreRoundMultipliers();
        STRICT_SPECTATOR_RULE = next.gameplay().strictSpectatorRule();

        TEAM_MAX_MEMBERS = next.gameplay().teamMaxMembers();
        TEAM_MAX_EVENT_ROSTER_MEMBERS = next.gameplay().teamMaxEventRosterMembers();
        lobbyCoordinates = next.gameplay().lobbyLocation();
        PARKOUR_TAG_MAX_CHASER_TIMES = next.gameplay().parkourTagMaxChaserTimes();
        active.set(next);
    }

    @Override
    public boolean saveOptions() {
        if (!super.saveOptions()) return false;
        loadFromConfiguration(configuration);
        return true;
    }

    // Optional cc-web DAILY leaderboard cache publisher.
    public static volatile List<String> WEB_LEADERBOARD_SYNC_ENABLED_GAMES;

    @ConfigOption(path = "leaderboard-sync.enabled")
    public static volatile Boolean WEB_LEADERBOARD_SYNC_ENABLED;

    @ConfigOption(path = "leaderboard-sync.base-url")
    public static volatile String WEB_LEADERBOARD_SYNC_BASE_URL;

    @ConfigOption(path = "leaderboard-sync.key-id")
    public static volatile String WEB_LEADERBOARD_SYNC_KEY_ID;

    @ConfigOption(path = "leaderboard-sync.hmac-secret")
    public static volatile String WEB_LEADERBOARD_SYNC_HMAC_SECRET;

    @ConfigOption(path = "leaderboard-sync.allow-insecure-private-http")
    public static volatile Boolean WEB_LEADERBOARD_SYNC_ALLOW_INSECURE_PRIVATE_HTTP;

    @ConfigOption(path = "leaderboard-sync.interval-seconds")
    public static volatile long WEB_LEADERBOARD_SYNC_INTERVAL_SECONDS;

    @ConfigOption(path = "leaderboard-sync.connect-timeout-seconds")
    public static volatile long WEB_LEADERBOARD_SYNC_CONNECT_TIMEOUT_SECONDS;

    @ConfigOption(path = "leaderboard-sync.request-timeout-seconds")
    public static volatile long WEB_LEADERBOARD_SYNC_REQUEST_TIMEOUT_SECONDS;

    // Players
    @ConfigOption(path = "max-players")
    public static volatile int MAX_PLAYERS;

    @ConfigOption(path = "whitelist")
    public static volatile List<String> WHITELIST;

    // OFFLINE derives OfflinePlayer UUIDs. PROFILE_UUID queries the authoritative
    // Mojang-compatible name-profile API which must return the UUID forwarded by the proxy at
    // login.
    @ConfigOption(path = "identity.mode")
    public static volatile String IDENTITY_MODE;

    @ConfigOption(path = "identity.profile-api-base-url")
    public static volatile String IDENTITY_PROFILE_API_BASE_URL;

    @ConfigOption(path = "identity.connect-timeout-seconds")
    public static volatile long IDENTITY_CONNECT_TIMEOUT_SECONDS;

    @ConfigOption(path = "identity.request-timeout-seconds")
    public static volatile long IDENTITY_REQUEST_TIMEOUT_SECONDS;

    // Score
    @ConfigOption(path = "weighted-score.enabled")
    public static volatile Boolean WEIGHTED_SCORE;

    @ConfigOption(path = "weighted-score.round-multipliers")
    public static volatile List<Double> WEIGHTED_SCORE_ROUND_MULTIPLIERS;

    // Spectator
    @ConfigOption(path = "strict-spectator-rule")
    public static volatile Boolean STRICT_SPECTATOR_RULE;

    // Database
    @ConfigOption(path = "database.type")
    public static volatile String DATABASE_TYPE = "MARIADB";

    @ConfigOption(path = "database.sqlite-file")
    public static volatile String DATABASE_SQLITE_FILE =
            PluginPaths.RELATIVE.sqliteFile().toString();

    @ConfigOption(path = "database.schema")
    public static volatile String DATABASE_SCHEMA = "public";

    @ConfigOption(path = "database.ssl-mode")
    public static volatile String DATABASE_SSL_MODE = "disable";

    @ConfigOption(path = "database.ssl-root-cert")
    public static volatile String DATABASE_SSL_ROOT_CERT = "";

    @ConfigOption(path = "database.connect-timeout-seconds")
    public static volatile int DATABASE_CONNECT_TIMEOUT_SECONDS = 20;

    @ConfigOption(path = "database.socket-timeout-seconds")
    public static volatile int DATABASE_SOCKET_TIMEOUT_SECONDS = 30;

    @ConfigOption(path = "database.address")
    public static volatile String DATABASE_ADDRESS;

    @ConfigOption(path = "database.port")
    public static volatile int DATABASE_PORT;

    @ConfigOption(path = "database.name")
    public static volatile String DATABASE_NAME;

    @ConfigOption(path = "database.username")
    public static volatile String DATABASE_USERNAME;

    @ConfigOption(path = "database.password")
    public static volatile String DATABASE_PASSWORD;

    @ConfigOption(path = "database.pool-size")
    public static volatile int DATABASE_POOL_SIZE = 12;

    // Shared Redis infrastructure. Remote world games and cross-server database invalidation use
    // one
    // owner.
    @ConfigOption(path = "redis.enabled")
    public static volatile Boolean REDIS_ENABLED;

    @ConfigOption(path = "redis.instance-id")
    public static volatile String REDIS_INSTANCE_ID;

    @ConfigOption(path = "redis.uri")
    public static volatile String REDIS_URI;

    @ConfigOption(path = "redis.namespace")
    public static volatile String REDIS_NAMESPACE;

    @ConfigOption(path = "redis.consumer-group-prefix")
    public static volatile String REDIS_CONSUMER_GROUP_PREFIX;

    @ConfigOption(path = "redis.stream-max-length")
    public static volatile long REDIS_STREAM_MAX_LENGTH;

    @ConfigOption(path = "redis.block-timeout-ms")
    public static volatile long REDIS_BLOCK_TIMEOUT_MILLIS;

    @ConfigOption(path = "redis.reclaim-idle-ms")
    public static volatile long REDIS_RECLAIM_IDLE_MILLIS;

    @ConfigOption(path = "redis.max-deliveries")
    public static volatile int REDIS_MAX_DELIVERIES;

    @ConfigOption(path = "redis.reconciliation-seconds")
    public static volatile long REDIS_RECONCILIATION_SECONDS;

    // Team
    @ConfigOption(path = "team.max-members")
    public static volatile int TEAM_MAX_MEMBERS;

    @ConfigOption(path = "team.max-event-roster-members")
    public static volatile int TEAM_MAX_EVENT_ROSTER_MEMBERS;

    @ConfigOption(path = "world-virtualization.lazy-arena-loading")
    @Getter(lombok.AccessLevel.NONE)
    private boolean lazyArenaLoading;

    @ConfigOption(path = "world-virtualization.idle-unload-seconds")
    @Getter(lombok.AccessLevel.NONE)
    private int idleUnloadSeconds = 300;

    @ConfigOption(path = "world-virtualization.ephemeral-cow-cloning")
    @Getter(lombok.AccessLevel.NONE)
    private boolean ephemeralCowCloning = true;

    // Lobby
    @ConfigOption(path = "lobby.location")
    private static volatile ConfiguredLocation lobbyCoordinates;

    public static Location lobbyLocation() {
        var point = lobbyCoordinates;
        return point == null
                ? null
                : point.resolve(
                        id ->
                                ink.ziip.championshipscore.core.config.location.LocationConfig
                                        .resolveWorld(org.bukkit.Bukkit.getServer(), id));
    }

    // ParkourTag
    public static volatile Integer PARKOUR_TAG_MAX_CHASER_TIMES;

    // Independent execution modes, shared worker transport
    @ConfigOption(path = "world-games.minehunt.execution-mode")
    public static volatile String MINEHUNT_EXECUTION_MODE;

    @ConfigOption(path = "world-games.bingo.execution-mode")
    public static volatile String BINGO_EXECUTION_MODE;

    @ConfigOption(path = "world-games.worker-id")
    public static volatile String WORLD_WORKER_ID;

    @ConfigOption(path = "world-games.worker-server")
    public static volatile String WORLD_WORKER_SERVER;

    @ConfigOption(path = "world-games.proxy-channel")
    public static volatile String WORLD_PROXY_CHANNEL;

    @ConfigOption(path = "world-games.ready-timeout-seconds")
    public static volatile int WORLD_READY_TIMEOUT_SECONDS;

    @ConfigOption(path = "world-games.arrival-timeout-seconds")
    public static volatile int WORLD_ARRIVAL_TIMEOUT_SECONDS;

    @ConfigOption(path = "world-games.formal-transfer.max-in-flight")
    public static volatile int WORLD_FORMAL_MAX_IN_FLIGHT;

    @ConfigOption(path = "world-games.formal-transfer.attempt-timeout-seconds")
    public static volatile int WORLD_FORMAL_ATTEMPT_TIMEOUT_SECONDS;

    @ConfigOption(path = "world-games.formal-transfer.max-attempts")
    public static volatile int WORLD_FORMAL_MAX_ATTEMPTS;

    @ConfigOption(path = "world-games.formal-transfer.stall-timeout-seconds")
    public static volatile int WORLD_FORMAL_STALL_TIMEOUT_SECONDS;

    @ConfigOption(path = "world-games.formal-transfer.hard-timeout-seconds")
    public static volatile int WORLD_FORMAL_HARD_TIMEOUT_SECONDS;

    @ConfigOption(path = "world-games.formal-transfer.min-arrival-share")
    public static volatile double WORLD_FORMAL_MIN_ARRIVAL_SHARE;

    @ConfigOption(path = "world-games.heartbeat-timeout-seconds")
    public static volatile int WORLD_HEARTBEAT_TIMEOUT_SECONDS;
}
