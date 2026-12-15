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
        assertEquals(1, yaml.get("dont-edit-this.version"));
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
    void movesLegacyTextOnceAndKeepsCustomPoliciesAndSecrets() throws Exception {
        var file =
                Files.writeString(
                        dir.resolve("config.yml"),
                        """
                        api: {base-url: 'https://example.org/api', hmac-secret: '00112233'}
                        forwarding-ticket: {mode: REQUIRED, hmac-secret: 'ticket', ttl-seconds: 40}
                        ban-presentation: {default-reason: 'custom'}
                        bot: {allowed-cidrs: ['127.0.0.1/32']}
                        access:
                          admission-owner: BRIDGE
                          fail-closed-before-first-sync: false
                          unbound-message: ''
                          banned-message: '&c%reason%'
                          maintenance-message: maint
                          unavailable-message: offline
                          uuid-mismatch-message: mismatch
                        messages: {access-revoked: revoked!, username-updated: 'old %old%'}
                        """);
        AuthBridgeConfig.migrateIfNeeded(file);
        var yaml = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(1, yaml.get("dont-edit-this.version"));
        assertEquals("https://example.org/api", yaml.get("api.base-url"));
        assertEquals("00112233", yaml.get("api.hmac-secret"));
        assertEquals("ticket", yaml.get("forwarding-ticket.hmac-secret"));
        assertEquals("custom", yaml.get("ban-presentation.default-reason"));
        assertEquals(java.util.List.of("127.0.0.1/32"), yaml.get("bot.allowed-cidrs"));
        assertEquals(
                java.util.Map.of(
                        "admission-owner", "BRIDGE", "fail-closed-before-first-sync", false),
                yaml.getConfigurationSection("access").getValues(false));
        assertEquals(
                java.util.Map.of(
                        "unbound",
                        "",
                        "banned",
                        "&c%reason%",
                        "revoked",
                        "revoked!",
                        "maintenance",
                        "maint",
                        "unavailable",
                        "offline",
                        "uuid-mismatch",
                        "mismatch",
                        "username-updated",
                        "old %old%"),
                yaml.getConfigurationSection("messages").getValues(false));
        var once = Files.readString(file);
        AuthBridgeConfig.migrateIfNeeded(file);
        assertEquals(once, Files.readString(file));
    }

    @Test
    void rejectsUnsupportedVersionsWithoutRewriting() throws Exception {
        for (String version : java.util.List.of("0", "2", "1.5", "'1'")) {
            String original = "dont-edit-this: {version: " + version + "}";
            var file = Files.writeString(dir.resolve("config.yml"), original);
            assertThrows(
                    IllegalArgumentException.class, () -> AuthBridgeConfig.migrateIfNeeded(file));
            assertEquals(original, Files.readString(file));
        }
    }
}
