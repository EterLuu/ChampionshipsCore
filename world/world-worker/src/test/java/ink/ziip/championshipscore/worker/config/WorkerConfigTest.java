package ink.ziip.championshipscore.worker.config;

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
    void movesLegacySeedOnceAndKeepsNewerSeed(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var folder = Files.createDirectories(dir.resolve("plugins/ChampionshipsWorldWorker"));
        var file =
                Files.writeString(
                        folder.resolve("config.yml"),
                        """
                        dont-edit-this: {version: 2}
                        worlds: {seed-filter: {seed-file: .bingo-seed}}
                        """);
        var old = Files.writeString(dir.resolve(".bingo-seed"), "123");
        var current = dir.resolve(".world-seed");
        WorkerConfig.migrateIfNeeded(file);
        assertTrue(Files.notExists(old));
        assertEquals("123", Files.readString(current));
        Files.writeString(old, "456");
        WorkerConfig.migrateIfNeeded(file, dir);
        assertTrue(Files.notExists(old));
        assertEquals("123", Files.readString(current));
    }

    @Test
    void protectsSeedSymlinksAndCustomConfiguration(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var file = Files.writeString(dir.resolve("config.yml"), "dont-edit-this: {version: 2}\n");
        var target = Files.writeString(dir.resolve("target"), "987");
        var old = Files.createSymbolicLink(dir.resolve(".bingo-seed"), target);
        WorkerConfig.migrateIfNeeded(file);
        assertTrue(Files.isSymbolicLink(old));
        Files.delete(old);
        Files.writeString(old, "456");
        var current = Files.createSymbolicLink(dir.resolve(".world-seed"), target);
        WorkerConfig.migrateIfNeeded(file);
        assertTrue(Files.isSymbolicLink(current));
        assertEquals("987", Files.readString(target));
        assertEquals("456", Files.readString(old));
        Files.delete(current);
        Files.writeString(
                file,
                """
                dont-edit-this: {version: 2}
                seed-filter: {seed-file: custom}
                """);
        WorkerConfig.migrateIfNeeded(file);
        assertEquals("456", Files.readString(old));
        assertTrue(Files.notExists(current));
    }

    @Test
    void importOncePreservesLegacyConfigAndProofs(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var folder = dir.resolve("ChampionshipsWorldWorker");
        var legacy = dir.resolve("ChampionshipsBingoWorker");
        for (var name :
                java.util.List.of(
                        "matches/record", "outbox/event", "test-releases/proof", "config.yml")) {
            var file = legacy.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "original-" + name);
        }
        WorkerConfig.importLegacy(folder);
        for (var name :
                java.util.List.of(
                        "matches/record", "outbox/event", "test-releases/proof", "config.yml")) {
            assertEquals(-1L, Files.mismatch(legacy.resolve(name), folder.resolve(name)));
        }
        Files.writeString(folder.resolve("config.yml"), "custom");
        WorkerConfig.importLegacy(folder);
        assertEquals("custom", Files.readString(folder.resolve("config.yml")));
        assertEquals("original-config.yml", Files.readString(legacy.resolve("config.yml")));
    }

    @Test
    void legacyConflictCannotPublishConfig(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var folder = dir.resolve("ChampionshipsWorldWorker");
        var legacy = dir.resolve("ChampionshipsBingoWorker");
        Files.createDirectories(legacy.resolve("matches"));
        Files.createDirectories(folder.resolve("matches"));
        Files.writeString(legacy.resolve("config.yml"), "original");
        Files.writeString(legacy.resolve("matches/proof"), "old");
        Files.writeString(folder.resolve("matches/proof"), "new");
        assertThrows(java.io.IOException.class, () -> WorkerConfig.importLegacy(folder));
        assertFalse(Files.exists(folder.resolve("config.yml")));
        assertEquals("new", Files.readString(folder.resolve("matches/proof")));
    }

    @Test
    void preservesAllSettingsOnFirstLoad(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var file = dir.resolve("config.yml");
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            Files.copy(in, file);
        }
        var config = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(2, config.get("dont-edit-this.version"));
        assertEquals("world-1", WorkerConfig.load(config).workerId());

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
        assertEquals(2, result.get("dont-edit-this.version"));
        assertEquals("custom", WorkerConfig.load(result).workerId());
        for (String key : config.getKeys(true))
            if (!config.isConfigurationSection(key) && !key.startsWith("worlds."))
                assertEquals(config.get(key), result.get(key), key);
        assertFalse(result.contains("worlds"));
        var once = Files.readString(file);
        WorkerConfig.migrateIfNeeded(file);
        assertEquals(once, Files.readString(file));
    }

    @Test
    void rejectsMalformedSlotBeforePublishingDefaults(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        var original = "dont-edit-this: {version: 2}\nslots: {bingo: {world: invalid}}\n";
        var file = Files.writeString(dir.resolve("config.yml"), original);
        assertThrows(IllegalArgumentException.class, () -> WorkerConfig.migrateIfNeeded(file));
        assertEquals(original, Files.readString(file));
    }

    @Test
    void rejectsUnsupportedVersions(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        for (String version : java.util.List.of("null", "0", "1", "3", "1.5", "'1'")) {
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

    @Test
    void migratesBothSlotsWithoutChangingOperatorSettings(
            @org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        Path file =
                Files.writeString(
                        dir.resolve("config.yml"),
                        """
                        dont-edit-this:
                          version: 2
                        redis: {consumer-group: bingo-workers}
                        worlds:
                          overworld: bingo
                          seed-filter: {enabled: true, candidates: 27, seed-file: .bingo-seed}
                        slots:
                          bingo: {diameters: [18000, 16000, 14000], pregen-radii: [300, 110, 10]}
                          minehunt:
                            world:
                              end: {border: 4800}
                        """);
        WorkerConfig.migrateIfNeeded(file);
        var yaml = YamlConfiguration.loadConfiguration(file.toFile());
        assertFalse(yaml.contains("worlds"));
        assertFalse(yaml.contains("slots.bingo.diameters"));
        assertFalse(yaml.contains("slots.bingo.pregen-radii"));
        assertEquals("world-workers", yaml.getString("redis.consumer-group"));
        assertEquals(".world-seed", yaml.getString("seed-filter.seed-file"));
        assertEquals(27, yaml.getInt("seed-filter.candidates"));
        assertEquals(110, yaml.getInt("slots.bingo.world.nether.pregen-radius"));
        assertEquals(18000, yaml.getInt("slots.bingo.world.overworld.border"));
        assertEquals(6000, yaml.getInt("slots.minehunt.world.overworld.border"));
        assertEquals(4800, yaml.getInt("slots.minehunt.world.end.border"));
        String once = Files.readString(file);
        WorkerConfig.migrateIfNeeded(file);
        assertEquals(once, Files.readString(file));
    }
}
