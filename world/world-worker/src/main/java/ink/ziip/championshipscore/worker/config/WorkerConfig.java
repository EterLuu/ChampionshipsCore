package ink.ziip.championshipscore.worker.config;

import ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier;
import ink.ziip.championshipscore.platform.bukkit.world.generation.WorldBorderConfig;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.redis.RedisConsumerConfig;
import ink.ziip.championshipscore.redis.RedisTransportConfig;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import org.bukkit.configuration.file.FileConfiguration;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

public record WorkerConfig(
        boolean enabled,
        String workerId,
        RedisTransportConfig redis,
        RedisConsumerConfig consumer,
        String proxyChannel,
        String returnServer,
        SeedFilterConfig seedFilter,
        boolean testEnabled,
        Verifier forwardingVerifier,
        String ticketRejectedMessage) {
    public String slotId() {
        return redis == null ? GameType.BINGO.slotId() : redis.slotId();
    }

    public WorkerConfig forGame(GameType game) {
        String base = game.slotId();
        return new WorkerConfig(
                enabled,
                workerId,
                redis.withSlot(base),
                consumer,
                proxyChannel,
                returnServer,
                seedFilter,
                testEnabled,
                forwardingVerifier,
                ticketRejectedMessage);
    }

    public static WorldBorderSpec borders(FileConfiguration yaml, GameType game) {
        return WorldBorderConfig.read(
                yaml.getConfigurationSection("slots." + game.slotId() + ".world"));
    }

    public static void importLegacy(Path folder) throws IOException {
        WorkerConfigMigration.importLegacy(folder);
    }

    public static void migrateIfNeeded(Path configFile) throws IOException {
        Path folder = configFile.toAbsolutePath().normalize().getParent();
        Path plugins = folder.getParent();
        Path container =
                plugins != null && plugins.endsWith("plugins") ? plugins.getParent() : folder;
        migrateIfNeeded(configFile, container);
    }

    public static void migrateIfNeeded(Path configFile, Path worldContainer) throws IOException {
        WorkerConfigMigration.migrateIfNeeded(configFile, worldContainer);
    }

    public static WorkerConfig load(FileConfiguration config) {
        ConfigUpgrade.requireVersion(config.get(ConfigUpgrade.VERSION), 2);
        for (var game : GameType.values()) borders(config, game);
        String workerId = text(config, "worker-id");
        RedisTransportConfig redis =
                new RedisTransportConfig(
                        text(config, "redis.uri"),
                        text(config, "redis.namespace"),
                        workerId,
                        config.getLong("redis.stream-max-length", 100_000),
                        Duration.ofSeconds(5));
        RedisConsumerConfig consumer =
                new RedisConsumerConfig(
                        text(config, "redis.consumer-group"),
                        workerId,
                        32,
                        Duration.ofMillis(positive(config, "redis.block-timeout-ms", 2_000)),
                        Duration.ofMillis(positive(config, "redis.reclaim-idle-ms", 15_000)),
                        positive(config, "redis.max-deliveries", 8));
        SeedFilterConfig seedFilter = SeedFilterConfig.load(config);
        return new WorkerConfig(
                config.getBoolean("enabled", false),
                workerId,
                redis,
                consumer,
                text(config, "proxy.channel"),
                text(config, "proxy.return-server"),
                seedFilter,
                config.getBoolean("test.enabled", false),
                Verifier.configured(
                        config.getString("forwarding-ticket.mode", "DISABLED"),
                        config.getString("forwarding-ticket.hmac-secret", ""),
                        config.getLong("forwarding-ticket.ttl-seconds", 60)),
                config.getString(
                        "forwarding-ticket.rejected-message",
                        "Invalid or expired proxy forwarding ticket."));
    }

    private static int positive(FileConfiguration config, String path, int fallback) {
        int value = config.getInt(path, fallback);
        if (value < 1) throw new IllegalArgumentException(path + " must be positive");
        return value;
    }

    private static String text(FileConfiguration config, String path) {
        String value = config.getString(path);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(path + " must not be blank");
        return value.trim();
    }

    public record SeedFilterConfig(
            boolean enabled,
            boolean required,
            String seedFile,
            int radiusBlocks,
            int candidates,
            int sampleStepBlocks,
            Duration timeout) {
        static SeedFilterConfig load(FileConfiguration config) {
            String path = "seed-filter";
            boolean enabled = config.getBoolean(path + ".enabled", false);
            boolean required = config.getBoolean(path + ".required", false);
            String seedFile = config.getString(path + ".seed-file", ".world-seed");
            if (seedFile == null || seedFile.isBlank())
                throw new IllegalArgumentException(path + ".seed-file must not be blank");
            int radius = positive(config, path + ".radius-blocks", 2_000);
            int candidates = positive(config, path + ".candidates", 128);
            int step = positive(config, path + ".sample-step-blocks", 32);
            if (radius % 4 != 0 || step % 4 != 0) {
                throw new IllegalArgumentException(
                        path + ".radius-blocks and sample-step-blocks must be divisible by 4");
            }
            int timeoutMs = positive(config, path + ".timeout-ms", 14_000);
            return new SeedFilterConfig(
                    enabled,
                    required,
                    seedFile,
                    radius,
                    candidates,
                    step,
                    Duration.ofMillis(timeoutMs));
        }
    }
}
