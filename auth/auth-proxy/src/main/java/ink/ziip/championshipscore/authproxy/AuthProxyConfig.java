package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;

public final class AuthProxyConfig {
    private AuthProxyConfig() {}

    public static void migrateIfNeeded(Path configFile) throws IOException {
        var provider = ConfigurationProvider.getProvider(YamlConfiguration.class);
        var yaml = provider.load(configFile.toFile());
        if (yaml.contains(ConfigUpgrade.VERSION)) {
            ConfigUpgrade.requireVersion(yaml.get(ConfigUpgrade.VERSION), 1);
            return;
        }
        if (yaml.contains("messages.not-bound")) {
            if (!yaml.contains("messages.unbound"))
                yaml.set("messages.unbound", yaml.get("messages.not-bound"));
            yaml.set("messages.not-bound", null);
        }
        yaml.set(ConfigUpgrade.VERSION, 1);
        var output = new StringWriter();
        provider.save(yaml, output);
        ConfigUpgrade.replace(configFile, output.toString());
    }
}
