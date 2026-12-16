package ink.ziip.championshipscore.authbridge;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

class AuthBridgeConfigTest {
    @TempDir Path dir;

    @Test
    void bundledVersionAndMessages() throws Exception {
        var file = dir.resolve("config.yml");
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            Files.copy(in, file);
        }
        var original = Files.readString(file);
        AuthBridgeConfig.migrateIfNeeded(file);
        assertEquals(original, Files.readString(file));
        var yaml = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(2, yaml.get("dont-edit-this.version"));
        assertEquals(
                Set.of("admission-owner", "fail-closed-before-first-sync"),
                yaml.getConfigurationSection("access").getKeys(false));
        assertEquals(
                Set.of(
                        "unbound",
                        "banned",
                        "revoked",
                        "maintenance",
                        "unavailable",
                        "uuid-mismatch",
                        "username-updated"),
                yaml.getConfigurationSection("messages").getKeys(false));
    }

    @Test
    void rejectsUnsupportedVersionsWithoutRewriting() throws Exception {
        for (String version : java.util.List.of("null", "0", "1", "3", "1.5", "'1'")) {
            String original = "dont-edit-this: {version: " + version + "}";
            var file = Files.writeString(dir.resolve("config.yml"), original);
            assertThrows(
                    IllegalArgumentException.class, () -> AuthBridgeConfig.migrateIfNeeded(file));
            assertEquals(original, Files.readString(file));
        }
    }
}
