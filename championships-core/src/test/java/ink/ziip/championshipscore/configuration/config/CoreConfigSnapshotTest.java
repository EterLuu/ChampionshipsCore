package ink.ziip.championshipscore.configuration.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class CoreConfigSnapshotTest {
    @Test
    void onlyCompleteRevisionsReplaceTheImmutableSnapshot() throws Exception {
        var config = new CCConfig(allocate(ChampionshipsCore.class));
        var doc =
                YamlConfiguration.loadConfiguration(
                        new InputStreamReader(
                                getClass().getResourceAsStream("/config.yml"),
                                StandardCharsets.UTF_8));
        doc.set("lobby.location.world", null);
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
