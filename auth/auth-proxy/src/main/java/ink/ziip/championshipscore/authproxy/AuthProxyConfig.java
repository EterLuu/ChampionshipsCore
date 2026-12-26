package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;

public final class AuthProxyConfig {
    private AuthProxyConfig() {}

    static String forwardingSecret(Configuration config) {
        return config.getBoolean("forwarding-ticket.enabled", false)
                ? config.getString("api.hmac-secret")
                : "";
    }

    public static void migrateIfNeeded(Path configFile) throws IOException {
        var provider = ConfigurationProvider.getProvider(YamlConfiguration.class);
        var yaml = provider.load(configFile.toFile());
        // Append future v1 -> v2 edits here. Current files are never re-emitted.
        if (!ConfigUpgrade.upgrade(
                yaml.get(ConfigUpgrade.VERSION),
                2,
                version -> yaml.set(ConfigUpgrade.VERSION, version))) return;
        var output = new StringWriter();
        provider.save(yaml, output);
        ConfigUpgrade.replace(configFile, output.toString());
    }
}
