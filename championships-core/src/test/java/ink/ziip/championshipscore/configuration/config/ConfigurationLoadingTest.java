package ink.ziip.championshipscore.configuration.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.configuration.ConfigOption;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ServerMessages;
import ink.ziip.championshipscore.configuration.location.LocationConfig;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

@ExtendWith(ConfigurationStateExtension.class)
class ConfigurationLoadingTest {
    @Test
    void modeSavePreservesLiteralConnectionSettingsAndSecrets(@TempDir Path folder)
            throws Exception {
        var config = new CCConfig(plugin());
        config.configurationPath = folder.resolve("config.yml");
        var yaml = bundled("config.yml");
        yaml.set("lobby.location.world", null);
        String raw = "token&c&d#abcdef&#123456";
        String redis = "redis://host/0?param=" + raw + "&clientName=cc&db=0";
        var settings =
                Map.of(
                        "database.password", raw,
                        "redis.uri", redis,
                        "leaderboard-sync.hmac-secret", raw,
                        "test.auth.hmac-secret", raw,
                        "test.identity.hmac-secret", raw);
        settings.forEach(yaml::set);
        yaml.set("chat.player", "&cPlayer");
        yaml.save(config.configurationPath.toFile());
        config.configuration =
                YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        config.loadFileOptions();
        assertEquals(raw, CCConfig.DATABASE_PASSWORD);
        assertEquals(redis, CCConfig.REDIS_URI);
        assertEquals(raw, CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET);
        assertEquals(raw, CCConfig.TEST_AUTH_HMAC_SECRET);
        assertEquals(raw, CCConfig.TEST_IDENTITY_HMAC_SECRET);
        assertEquals("§cPlayer", CCConfig.CHAT_PLAYER);
        CCConfig.MODE = "DAILY";
        assertTrue(config.saveOptions());
        var saved = YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        assertEquals("DAILY", saved.getString("mode"));
        settings.forEach((path, value) -> assertEquals(value, saved.getString(path), path));
    }

    @Test
    void messageFieldsStillTranslateLegacyColors() throws Exception {
        var yaml = bundled("message.yml");
        yaml.set("server-full", "&cFull &dnow");
        new MessageConfig(plugin()).loadFromConfiguration(yaml);
        assertEquals("§cFull §dnow", ServerMessages.SERVER_FULL);
    }

    private static YamlConfiguration bundled(String name) throws Exception {
        try (var reader =
                new InputStreamReader(
                        ConfigurationLoadingTest.class.getResourceAsStream("/" + name),
                        StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        }
    }

    @BeforeEach
    void resetGlobals() {
        Globals.note = null;
        Globals.spawn = null;
    }

    @Test
    void removingAnOptionalScalarClearsItsPreviousValue() throws Exception {
        var config = new Globals(plugin());
        var yaml = new YamlConfiguration();
        yaml.set("note", "first");
        config.loadFromConfiguration(yaml);
        assertEquals("first", Globals.note);
        yaml.set("note", null);
        config.loadFromConfiguration(yaml);
        assertNull(Globals.note);
    }

    @Test
    void removingAnOptionalSpawnDoesNotKeepThePreviousTeleportTarget() throws Exception {
        var config = new Globals(plugin());
        var yaml = new YamlConfiguration();
        LocationConfig.write(yaml, "spawn", new Location(null, 10, 20, 30));
        config.loadFromConfiguration(yaml);
        assertEquals(20D, Globals.spawn.getY());
        yaml.set("spawn", null);
        config.loadFromConfiguration(yaml);
        assertNull(Globals.spawn);
    }

    @Test
    void missingOverridesUseTheBundledUtf8Default() throws Exception {
        var config = new Globals(plugin());
        config.loadDefaultOptions();
        assertEquals("模板说明", Globals.note);
        var yaml = new YamlConfiguration();
        yaml.set("note", "custom");
        config.loadFromConfiguration(yaml);
        yaml.set("note", null);
        config.loadFromConfiguration(yaml);
        assertEquals("模板说明", Globals.note);
    }

    @Test
    void privateInstanceAndInheritedGlobalOptionsShareTheLoader() throws Exception {
        var config = new InstanceOptions(plugin());
        var yaml = new YamlConfiguration();
        yaml.set("seconds", 12);
        yaml.set("note", "inherited");
        config.loadFromConfiguration(yaml);
        assertEquals(12, config.seconds);
        assertEquals("inherited", Globals.note);
        yaml.set("seconds", null);
        config.loadFromConfiguration(yaml);
        assertEquals(5, config.seconds);
    }

    @Test
    void invalidFieldDoesNotPublishOtherFieldsFromTheSameDocument() throws Exception {
        var config = new InstanceOptions(plugin());
        var yaml = new YamlConfiguration();
        yaml.set("note", "first");
        yaml.set("seconds", 12);
        config.loadFromConfiguration(yaml);
        yaml.set("note", "second");
        yaml.set("seconds", "invalid");
        var error =
                assertThrows(
                        IllegalArgumentException.class, () -> config.loadFromConfiguration(yaml));
        assertTrue(error.getMessage().contains("seconds"));
        assertEquals("first", Globals.note);
        assertEquals(12, config.seconds);
    }

    public static class Globals extends BaseConfigurationFile {
        @ConfigOption(path = "note", nullable = true)
        public static String note;

        @ConfigOption(path = "spawn", nullable = true)
        public static Location spawn;

        Globals(ChampionshipsCore plugin) {
            super(plugin);
        }

        @Override
        public String getFileName() {
            return "loading-test.yml";
        }

        @Override
        public String getResourceName() {
            return "loading-test.yml";
        }

        @Override
        public int getLatestVersion() {
            return 1;
        }
    }

    private static final class InstanceOptions extends Globals {
        @ConfigOption(path = "seconds")
        private int seconds = 5;

        private InstanceOptions(ChampionshipsCore plugin) {
            super(plugin);
        }
    }

    private static ChampionshipsCore plugin() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var loader = org.bukkit.plugin.java.JavaPlugin.class.getDeclaredField("classLoader");
        loader.setAccessible(true);
        loader.set(plugin, ConfigurationLoadingTest.class.getClassLoader());
        return plugin;
    }
}
