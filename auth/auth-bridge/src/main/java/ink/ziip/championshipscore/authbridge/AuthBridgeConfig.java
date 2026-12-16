package ink.ziip.championshipscore.authbridge;

import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Path;

public final class AuthBridgeConfig {
    private AuthBridgeConfig() {}

    public static void migrateIfNeeded(Path configFile) throws IOException {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(configFile.toFile());
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid config.yml", invalid);
        }
        // Append future v1 -> v2 edits here. Current files are never re-emitted.
        if (!ConfigUpgrade.upgrade(
                yaml.get(ConfigUpgrade.VERSION),
                1,
                version -> yaml.set(ConfigUpgrade.VERSION, version))) return;
        ConfigUpgrade.replace(configFile, yaml.saveToString());
    }
}
