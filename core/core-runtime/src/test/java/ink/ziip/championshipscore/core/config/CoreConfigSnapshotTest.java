package ink.ziip.championshipscore.core.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class CoreConfigSnapshotTest {
    @Test
    void savingAndReloadingUsesOneCoreSecret(@TempDir Path folder) throws Exception {
        var config = new CCConfig(allocate(TestPlugin.class));
        config.configurationPath = folder.resolve("config.yml");
        var doc = BundledYaml.load("config.yml");
        var overrides =
                List.of(
                        "leaderboard-sync.key-id",
                        "test.identity.key-id",
                        "test.identity.hmac-secret",
                        "test.auth");
        assertTrue(doc.contains("leaderboard-sync.hmac-secret"));
        for (String path : overrides) assertFalse(doc.contains(path));
        config.loadFromConfiguration(doc);
        assertTrue(config.saveOptions());
        var saved = YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        for (String path : overrides) assertFalse(saved.contains(path));
        saved.set("leaderboard-sync.hmac-secret", "s".repeat(32));
        config.loadFromConfiguration(saved);
        assertEquals("s".repeat(32), config.snapshot().webSync().hmacSecret());
        assertEquals("s".repeat(32), CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET);
    }

    @Test
    void onlyCompleteRevisionsReplaceTheImmutableSnapshot() throws Exception {
        var config = new CCConfig(allocate(TestPlugin.class));
        var doc =
                YamlConfiguration.loadConfiguration(
                        new InputStreamReader(
                                getClass().getResourceAsStream("/config.yml"),
                                StandardCharsets.UTF_8));
        String secret = "&c#123456&#abcdef";
        doc.set("database.password", secret);
        doc.set("database.ssl-root-cert", secret);
        doc.set("redis.uri", "redis://host/" + secret);
        config.loadFromConfiguration(doc);
        var first = config.snapshot();
        assertEquals(secret, first.database().password());
        assertEquals(secret, first.database().sslRootCert());
        assertEquals("redis://host/" + secret, first.redis().uri());
        assertFalse(first.toString().contains(secret));
        assertThrows(
                UnsupportedOperationException.class, () -> first.gameplay().enabledGames().clear());
        assertThrows(
                UnsupportedOperationException.class, () -> first.gameplay().dailyGames().clear());
        doc.set("database.password", "second");
        doc.set("weighted-score.round-multipliers", List.of(-1D));
        assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(doc));
        assertSame(first, config.snapshot());
        assertEquals(secret, CCConfig.DATABASE_PASSWORD);
        doc.set("weighted-score.round-multipliers", List.of(2D));
        config.loadFromConfiguration(doc);
        assertNotSame(first, config.snapshot());
        assertEquals(secret, first.database().password());
        assertEquals("second", config.snapshot().database().password());
        assertEquals("second", CCConfig.DATABASE_PASSWORD);
    }
}
