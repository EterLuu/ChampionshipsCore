package ink.ziip.championshipscore.authproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.auth.BanPresentation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

class ChampionshipsAuthProxyPluginTest {
    @TempDir Path tempDirectory;

    @Test
    void ticketsRequireExplicitOptInAndAlwaysUseAuthSecret() throws Exception {
        var file = tempDirectory.resolve("config.yml");
        String api = "a".repeat(32);
        String legacy = "l".repeat(32);
        for (String override : java.util.List.of("", legacy)) {
            Files.writeString(
                    file,
                    "dont-edit-this: {version: 2}\napi: {hmac-secret: '"
                            + api
                            + "'}\nforwarding-ticket: {hmac-secret: '"
                            + override
                            + "'}\n");
            try (var defaults = getClass().getResourceAsStream("/config.yml")) {
                var config =
                        ChampionshipsAuthProxyPlugin.loadConfiguration(file.toFile(), defaults);
                assertEquals("", AuthProxyConfig.forwardingSecret(config));
                config.set("forwarding-ticket.enabled", true);
                assertEquals(api, AuthProxyConfig.forwardingSecret(config));
                config.set("forwarding-ticket.enabled", false);
                assertEquals("", AuthProxyConfig.forwardingSecret(config));
            }
        }
    }

    @Test
    void versionedConfigurationInheritsNewDefaultsAndPreservesExplicitMessages() throws Exception {
        Path file = tempDirectory.resolve("config.yml");
        String original =
                "dont-edit-this: {version: 2}\n"
                        + "messages:\n"
                        + "  banned: '<danger>%reason%/%expires%'\n"
                        + "  unbound: ''\n";
        Files.writeString(file, original);
        try (var defaults = getClass().getResourceAsStream("/config.yml")) {
            var config = ChampionshipsAuthProxyPlugin.loadConfiguration(file.toFile(), defaults);
            assertEquals("<danger>%reason%/%expires%", config.getString("messages.banned"));
            assertEquals("", config.getString("messages.unbound"));
            assertFalse(config.contains("messages.not-bound"));
            assertEquals(2, config.get("dont-edit-this.version"));
            var presentation = BanPresentation.from(config::getString, "messages.banned");
            assertEquals("<danger>违反服务器规则/请查看账号页面", presentation.render(null, null));
            assertTrue(config.getString("messages.unavailable").contains("账号服务"));
            var once = Files.readString(file);
            AuthProxyConfig.migrateIfNeeded(file);
            assertEquals(once, Files.readString(file));
        }
    }

    @Test
    void bundledHeaderAndMessages() throws Exception {
        var file = tempDirectory.resolve("config.yml");
        try (var defaults = getClass().getResourceAsStream("/config.yml")) {
            Files.copy(defaults, file);
        }
        var original = Files.readString(file);
        assertTrue(original.contains("<accent><bold>"));
        assertFalse(original.contains("key-id:"));
        assertEquals(1, original.lines().filter(line -> line.contains("hmac-secret:")).count());
        assertFalse(
                java.util.regex.Pattern.compile("(?i)§|&[#0-9a-fklmnorx]")
                        .matcher(original)
                        .find());
        try (var defaults = getClass().getResourceAsStream("/config.yml")) {
            var config = ChampionshipsAuthProxyPlugin.loadConfiguration(file.toFile(), defaults);
            assertEquals(2, config.get("dont-edit-this.version"));
            assertEquals(
                    java.util.Set.of("unbound", "banned", "revoked", "maintenance", "unavailable"),
                    java.util.Set.copyOf(config.getSection("messages").getKeys()));
        }
        assertEquals(original, Files.readString(file));
    }

    @Test
    void preservesProxyRoutingCredentialsAndCustomText() throws Exception {
        var file =
                Files.writeString(
                        tempDirectory.resolve("config.yml"),
                        """
                        dont-edit-this: {version: 2}
                        api: {base-url: 'https://example.org/', hmac-secret: '0123456'}
                        forwarding-ticket: {enabled: true}
                        offline-cache: {max-stale-hours: 18}
                        backend-routing: {resolve-on-connect: [cc, bingo]}
                        messages: {unbound: 'unbound!', maintenance: 'CUSTOM'}
                        """);
        AuthProxyConfig.migrateIfNeeded(file);
        var config =
                net.md_5.bungee.config.ConfigurationProvider.getProvider(
                                net.md_5.bungee.config.YamlConfiguration.class)
                        .load(file.toFile());
        assertEquals(2, config.get("dont-edit-this.version"));
        assertEquals("https://example.org/", config.get("api.base-url"));
        assertEquals("0123456", config.get("api.hmac-secret"));
        assertTrue(config.getBoolean("forwarding-ticket.enabled"));
        assertEquals(18, config.get("offline-cache.max-stale-hours"));
        assertEquals(
                java.util.List.of("cc", "bingo"), config.get("backend-routing.resolve-on-connect"));
        assertEquals("unbound!", config.get("messages.unbound"));
        assertEquals("CUSTOM", config.get("messages.maintenance"));
        assertFalse(config.contains("messages.not-bound"));
    }

    @Test
    void unsupportedVersionsCannotInheritBundledVersion() throws Exception {
        for (String version : java.util.List.of("null", "0", "1", "3", "1.5", "'1'")) {
            String original = "dont-edit-this: {version: " + version + "}";
            var file = Files.writeString(tempDirectory.resolve("config.yml"), original);
            try (var defaults = getClass().getResourceAsStream("/config.yml")) {
                org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                ChampionshipsAuthProxyPlugin.loadConfiguration(
                                        file.toFile(), defaults));
            }
            assertEquals(original, Files.readString(file));
        }
    }

    @Test
    void rejectionLogsRetainFieldsAndNormalizeMissingOrUnsafeText() {
        String[][] examples = {
            {
                "BlockedPlayer",
                "BANNED",
                "Repeated cheating",
                "Rejected login: player=BlockedPlayer, status=BANNED, reason=Repeated cheating"
            },
            {null, " ", "", "Rejected login: player=unknown, status=UNKNOWN, reason=not provided"},
            {
                "Player\nForgedEntry",
                "UNBOUND\r\nWARNING",
                "line one\tline two\u0000tail",
                "Rejected login: player=Player ForgedEntry, status=UNBOUND WARNING, reason=line one"
                        + " line two tail"
            }
        };
        for (String[] example : examples) {
            assertEquals(
                    example[3],
                    ChampionshipsAuthProxyPlugin.rejectionLog(example[0], example[1], example[2]),
                    "player=" + example[0]);
        }
    }

    @Test
    void serializesExactHexAndLeavesUserTagsLiteral() {
        var ban =
                new BanPresentation(
                        "<accent>%reason% %expires%", "default", "unknown", "raw", "UTC");
        assertEquals(
                "§x§f§f§6§b§2§6<red> <brand>", ProxyText.format(ban.render("<red>", "<brand>")));
        assertTrue(ProxyText.format("<prefix:admin>").contains("管理"));
    }
}
