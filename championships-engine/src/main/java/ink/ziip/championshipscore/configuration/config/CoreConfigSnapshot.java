package ink.ziip.championshipscore.configuration.config;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.player.identity.PlayerUuidSource;
import ink.ziip.championshipscore.configuration.location.ConfiguredLocation;

import java.util.List;
import java.util.Map;

/**
 * A single validated revision. No Bukkit world, mutable document or credential-bearing log text.
 */
public record CoreConfigSnapshot(
        DatabaseConfig database,
        RedisConfig redis,
        WebSyncConfig webSync,
        WorldVirtualizationConfig worldVirtualization,
        IdentityConfig identity,
        TestConfig test,
        BingoConfig bingo,
        GameplayConfig gameplay) {
    public record DatabaseConfig(
            String type,
            String sqliteFile,
            String schema,
            String sslMode,
            String sslRootCert,
            int connectTimeoutSeconds,
            int socketTimeoutSeconds,
            String address,
            int port,
            String name,
            String username,
            String password,
            boolean tls,
            int poolSize) {
        @Override
        public String toString() {
            return "DatabaseConfig[redacted]";
        }
    }

    public record RedisConfig(
            Boolean enabled,
            String instanceId,
            String uri,
            String namespace,
            String consumerGroupPrefix,
            long streamMaxLength,
            long blockTimeoutMillis,
            long reclaimIdleMillis,
            int maxDeliveries,
            long reconciliationSeconds) {
        @Override
        public String toString() {
            return "RedisConfig[redacted]";
        }
    }

    public record WebSyncConfig(
            List<String> enabledGames,
            Boolean enabled,
            String baseUrl,
            String keyId,
            String hmacSecret,
            Boolean allowInsecurePrivateHttp,
            long intervalSeconds,
            long connectTimeoutSeconds,
            long requestTimeoutSeconds) {
        public WebSyncConfig {
            enabledGames = enabledGames == null ? List.of() : List.copyOf(enabledGames);
        }

        @Override
        public String toString() {
            return "WebSyncConfig[redacted]";
        }
    }

    public record WorldVirtualizationConfig(
            boolean lazyArenaLoading, int idleUnloadSeconds, boolean ephemeralCowCloning) {}

    public record IdentityConfig(
            String mode,
            String profileApiBaseUrl,
            long connectTimeoutSeconds,
            long requestTimeoutSeconds) {
        public IdentityConfig {
            PlayerUuidSource.parse(mode).validateConfiguration(profileApiBaseUrl);
        }

        @Override
        public String toString() {
            return "IdentityConfig[redacted]";
        }
    }

    public record TestConfig(
            Boolean enabled,
            String authServerId,
            String authHmacSecret,
            String identityBaseUrl,
            String identityKeyId,
            String identityHmacSecret,
            Boolean identityAllowInsecurePrivateHttp,
            int identityConnectTimeoutSeconds,
            int identityRequestTimeoutSeconds) {
        @Override
        public String toString() {
            return "TestConfig[redacted]";
        }
    }

    public record BingoConfig(
            String executionMode,
            String workerId,
            String workerServer,
            String proxyChannel,
            int readyTimeoutSeconds,
            int arrivalTimeoutSeconds,
            int heartbeatTimeoutSeconds) {}

    public record GameplayConfig(
            List<String> enabledGames,
            String mode,
            List<String> dailyEnabledGames,
            int maxPlayers,
            List<String> whitelist,
            Boolean weightedScore,
            List<Double> weightedScoreRoundMultipliers,
            Boolean strictSpectatorRule,
            String chatRefugee,
            String chatPlayer,
            String chatSpectator,
            String chatDaily,
            int teamMaxMembers,
            int teamMaxEventRosterMembers,
            ConfiguredLocation lobbyLocation,
            Integer parkourTagMaxChaserTimes,
            Map<GameTypeEnum, DailyGameSettings> dailyGames,
            Map<GameTypeEnum, List<String>> formalMaps) {
        public GameplayConfig {
            enabledGames = enabledGames == null ? List.of() : List.copyOf(enabledGames);
            dailyEnabledGames =
                    dailyEnabledGames == null ? List.of() : List.copyOf(dailyEnabledGames);
            whitelist = whitelist == null ? List.of() : List.copyOf(whitelist);
            weightedScoreRoundMultipliers =
                    CCConfig.validateRoundMultipliers(weightedScoreRoundMultipliers);
            dailyGames = Map.copyOf(dailyGames);
            formalMaps =
                    formalMaps.entrySet().stream()
                            .collect(
                                    java.util.stream.Collectors.toUnmodifiableMap(
                                            Map.Entry::getKey,
                                            entry -> List.copyOf(entry.getValue())));
        }
    }

    @SuppressWarnings("unchecked")
    static CoreConfigSnapshot from(
            Map<String, Object> values,
            ConfiguredLocation lobby,
            Map<GameTypeEnum, DailyGameSettings> dailyGames,
            Map<GameTypeEnum, List<String>> formalMaps) {
        return new CoreConfigSnapshot(
                new DatabaseConfig(
                        (String) values.get("database.type"),
                        (String) values.get("database.sqlite-file"),
                        (String) values.get("database.schema"),
                        (String) values.get("database.ssl-mode"),
                        (String) values.get("database.ssl-root-cert"),
                        (int) values.get("database.connect-timeout-seconds"),
                        (int) values.get("database.socket-timeout-seconds"),
                        (String) values.get("database.address"),
                        (int) values.get("database.port"),
                        (String) values.get("database.name"),
                        (String) values.get("database.username"),
                        (String) values.get("database.password"),
                        (boolean) values.get("database.tls"),
                        (int) values.get("database.pool-size")),
                new RedisConfig(
                        (Boolean) values.get("redis.enabled"),
                        (String) values.get("redis.instance-id"),
                        (String) values.get("redis.uri"),
                        (String) values.get("redis.namespace"),
                        (String) values.get("redis.consumer-group-prefix"),
                        (long) values.get("redis.stream-max-length"),
                        (long) values.get("redis.block-timeout-ms"),
                        (long) values.get("redis.reclaim-idle-ms"),
                        (int) values.get("redis.max-deliveries"),
                        (long) values.get("redis.reconciliation-seconds")),
                new WebSyncConfig(
                        (List<String>) values.get("leaderboard-sync.enabled-games"),
                        (Boolean) values.get("leaderboard-sync.enabled"),
                        (String) values.get("leaderboard-sync.base-url"),
                        (String) values.get("leaderboard-sync.key-id"),
                        (String) values.get("leaderboard-sync.hmac-secret"),
                        (Boolean) values.get("leaderboard-sync.allow-insecure-private-http"),
                        (long) values.get("leaderboard-sync.interval-seconds"),
                        (long) values.get("leaderboard-sync.connect-timeout-seconds"),
                        (long) values.get("leaderboard-sync.request-timeout-seconds")),
                new WorldVirtualizationConfig(
                        (boolean) values.get("world-virtualization.lazy-arena-loading"),
                        (int) values.get("world-virtualization.idle-unload-seconds"),
                        (boolean) values.get("world-virtualization.ephemeral-cow-cloning")),
                new IdentityConfig(
                        (String) values.get("identity.mode"),
                        (String) values.get("identity.profile-api-base-url"),
                        (long) values.get("identity.connect-timeout-seconds"),
                        (long) values.get("identity.request-timeout-seconds")),
                new TestConfig(
                        (Boolean) values.get("test.enabled"),
                        (String) values.get("test.auth.server-id"),
                        (String) values.get("test.auth.hmac-secret"),
                        (String) values.get("test.identity.base-url"),
                        (String) values.get("test.identity.key-id"),
                        (String) values.get("test.identity.hmac-secret"),
                        (Boolean) values.get("test.identity.allow-insecure-private-http"),
                        (int) values.get("test.identity.connect-timeout-seconds"),
                        (int) values.get("test.identity.request-timeout-seconds")),
                new BingoConfig(
                        (String) values.get("bingo.execution-mode"),
                        (String) values.get("bingo.worker-id"),
                        (String) values.get("bingo.worker-server"),
                        (String) values.get("bingo.proxy-channel"),
                        (int) values.get("bingo.ready-timeout-seconds"),
                        (int) values.get("bingo.arrival-timeout-seconds"),
                        (int) values.get("bingo.heartbeat-timeout-seconds")),
                new GameplayConfig(
                        (List<String>) values.get("enabled-games"),
                        (String) values.get("mode"),
                        (List<String>) values.get("daily.enabled-games"),
                        (int) values.get("max-players"),
                        (List<String>) values.get("whitelist"),
                        (Boolean) values.get("weighted-score.enabled"),
                        (List<Double>) values.get("weighted-score.round-multipliers"),
                        (Boolean) values.get("strict-spectator-rule"),
                        (String) values.get("chat.refugee"),
                        (String) values.get("chat.player"),
                        (String) values.get("chat.spectator"),
                        (String) values.get("chat.daily"),
                        (int) values.get("team.max-members"),
                        (int) values.get("team.max-event-roster-members"),
                        lobby,
                        (Integer) values.get("parkourtag.max-chaser-times"),
                        dailyGames,
                        formalMaps));
    }
}
