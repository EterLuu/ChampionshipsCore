package ink.ziip.championshipscore.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

class WorkerConfigTest {
    @Test
    void preservesAllSettingsOnFirstLoad(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var file = dir.resolve("config.yml");
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            Files.copy(in, file);
        }
        var config = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(1, config.get("dont-edit-this.version"));
        assertEquals("bingo-1", WorkerConfig.load(config).workerId());
        config.set("dont-edit-this", null);
        config.set("worker-id", "custom");
        config.set("world-pool", java.util.List.of("alpha", "beta"));
        config.set("worlds.overworld", "match");
        config.set("lobby-location.x", 12.5);
        config.set("redis.uri", "redis://redis.example:6379/1");
        config.set("redis.block-timeout-ms", 7890);
        config.set("forwarding-ticket.hmac-secret", "00123456");
        config.set("forwarding-ticket.rejected-message", "custom text");
        config.save(file.toFile());
        WorkerConfig.migrateIfNeeded(file);
        var result = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(1, result.get("dont-edit-this.version"));
        assertEquals("custom", WorkerConfig.load(result).workerId());
        for (String key : config.getKeys(true))
            if (!config.isConfigurationSection(key))
                assertEquals(config.get(key), result.get(key), key);
        var once = Files.readString(file);
        WorkerConfig.migrateIfNeeded(file);
        assertEquals(once, Files.readString(file));
    }

    @Test
    void rejectsUnsupportedVersions(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        for (String version : java.util.List.of("0", "2", "1.5", "'1'")) {
            String original = "dont-edit-this: {version: " + version + "}";
            var file = Files.writeString(dir.resolve("config.yml"), original);
            assertThrows(IllegalArgumentException.class, () -> WorkerConfig.migrateIfNeeded(file));
            assertEquals(original, Files.readString(file));
            var yaml = YamlConfiguration.loadConfiguration(file.toFile());
            assertThrows(IllegalArgumentException.class, () -> WorkerConfig.load(yaml));
        }
    }

    @Test
    void testOptInDefaultsOffAndOnlyExplicitBooleanTrueEnablesTests() throws Exception {
        YamlConfiguration config;
        try (var input = WorkerConfigTest.class.getResourceAsStream("/config.yml")) {
            config =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(input), StandardCharsets.UTF_8));
        }
        config.set("enabled", true);
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test", null);
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test.enabled", "true");
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test.enabled", true);
        assertTrue(WorkerConfig.load(config).testEnabled());
    }

    @Test
    void forwardingDefaultsOffAndInvalidRequiredSecretKeepsLoginClosed() throws Exception {
        try (var input = WorkerConfigTest.class.getResourceAsStream("/config.yml")) {
            var config =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(input), StandardCharsets.UTF_8));
            assertFalse(WorkerConfig.load(config).forwardingVerifier().enabled());
            config.set("forwarding-ticket", null);
            assertFalse(WorkerConfig.load(config).forwardingVerifier().enabled());
            config.set("forwarding-ticket.mode", "REQUIRED");
            var verifier = WorkerConfig.load(config).forwardingVerifier();
            assertTrue(verifier.enabled());
            assertFalse(
                    verifier.verify(
                            "host",
                            "Player",
                            java.util.UUID.randomUUID(),
                            java.net.InetAddress.getLoopbackAddress()));
        }
    }
}
