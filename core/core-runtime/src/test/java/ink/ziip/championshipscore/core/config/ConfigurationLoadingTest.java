package ink.ziip.championshipscore.core.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ServerMessages;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@ExtendWith(ConfigurationStateExtension.class)
class ConfigurationLoadingTest {
    @Test
    void modeSavePreservesLiteralConnectionSettingsAndSecrets(@TempDir Path folder)
            throws Exception {
        var config = new CCConfig(plugin());
        config.configurationPath = folder.resolve("config.yml");
        var yaml = bundled("config.yml");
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
        yaml.save(config.configurationPath.toFile());
        config.configuration =
                YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        config.loadFileOptions();
        assertEquals(raw, CCConfig.DATABASE_PASSWORD);
        assertEquals(redis, CCConfig.REDIS_URI);
        assertEquals(raw, CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET);
        assertEquals(raw, CCConfig.TEST_AUTH_HMAC_SECRET);
        assertEquals(raw, CCConfig.TEST_IDENTITY_HMAC_SECRET);
        CCConfig.MODE = "DAILY";
        assertTrue(config.saveOptions());
        var saved = YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        assertEquals("DAILY", saved.getString("mode"));
        assertFalse(Files.readString(config.configurationPath).contains("§"));
        assertFalse(saved.contains("chat"));
        assertFalse(saved.contains("enabled-games"));
        assertFalse(saved.contains("daily"));
        settings.forEach((path, value) -> assertEquals(value, saved.getString(path), path));
    }

    private static final class Vectors extends Globals {
        @ConfigOption(path = "position")
        Vector position;

        @ConfigOption(path = "positions")
        List<Vector> positions;

        Vectors(TestPlugin plugin) {
            super(plugin);
        }
    }

    @Test
    void vectorOptionsReadStructuredListsAndSaveOnlyPlainCoordinates(@TempDir Path root)
            throws Exception {
        var config = new Vectors(plugin());
        var doc = new YamlConfiguration();
        var v = new Vector(1.25, 2, 3);
        doc.createSection("position", v.serialize());
        doc.set("positions", List.of(v.serialize(), Map.of("x", 1, "y", 2, "z", 3)));
        config.configuration = doc;
        config.configurationPath = root.resolve("vectors.yml");
        config.loadFileOptions();
        assertNotSame(v, config.position);
        assertNotSame(v, config.positions.getFirst());
        var block = new Vector(1, 2, 3);
        assertEquals(List.of(v, block), config.positions);
        assertTrue(config.saveOptions());
        assertFalse(Files.readString(config.configurationPath).contains("=="));
        var saved = YamlConfiguration.loadConfiguration(config.configurationPath.toFile());
        assertEquals(2, saved.get("position.y"));
        var copy = new Vectors(plugin());
        copy.loadFromConfiguration(saved);
        assertEquals(v, copy.position);
        assertEquals(config.positions, copy.positions);
    }

    @Test
    void messageFieldsStillTranslateLegacyColors() throws Exception {
        var yaml = bundled("message.yml");
        yaml.set("server.full", "&cFull &dnow");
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
        assertEquals(20D, Globals.spawn.y());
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
        public static ink.ziip.championshipscore.core.config.location.ConfiguredLocation spawn;

        Globals(TestPlugin plugin) {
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
            return 2;
        }
    }

    private static final class InstanceOptions extends Globals {
        @ConfigOption(path = "seconds")
        private int seconds = 5;

        private InstanceOptions(TestPlugin plugin) {
            super(plugin);
        }
    }

    private static TestPlugin plugin() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var loader = org.bukkit.plugin.java.JavaPlugin.class.getDeclaredField("classLoader");
        loader.setAccessible(true);
        loader.set(plugin, ConfigurationLoadingTest.class.getClassLoader());
        return plugin;
    }

    @Test
    void savePreservesMiniMessageAndInvalidPaletteCannotReplaceTheLiveTheme(@TempDir Path folder)
            throws Exception {
        BaseConfigurationFile config = new MessageConfig(plugin());
        config.configurationPath = folder.resolve("message.yml");
        var yaml = bundled("message.yml");
        yaml.set("palette.primary", "#123abc");
        yaml.set("prefixes.local", "<primary>Local ");
        String raw = "<prefix:local><primary>%player%";
        yaml.set("server.full", raw);
        config.configuration = yaml;
        config.loadFileOptions();
        assertEquals("§x§1§2§3§a§b§cLocal %player%", ServerMessages.SERVER_FULL);
        assertTrue(config.saveOptions());
        assertEquals(
                raw,
                YamlConfiguration.loadConfiguration(config.configurationPath.toFile())
                        .getString("server.full"));
        yaml.set("palette.primary", "invalid");
        assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(yaml));
        assertEquals("#123abc", MessageConfig.theme().palette().get("primary"));
        config.loadFromConfiguration(bundled("message.yml"));
        assertEquals(
                ink.ziip.championshipscore.shared.presentation.ThemePalette.DEFAULT,
                MessageConfig.theme());
    }
}
