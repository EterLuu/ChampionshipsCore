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
        if (yaml.isSet(ConfigUpgrade.VERSION)) {
            ConfigUpgrade.requireVersion(yaml.get(ConfigUpgrade.VERSION), 1);
            return;
        }
        for (String key :
                java.util.List.of(
                        "unbound", "banned", "maintenance", "unavailable", "uuid-mismatch"))
            move(yaml, "access." + key + "-message", "messages." + key);
        move(yaml, "access.uuid-maintenance-message", "messages.maintenance");
        move(yaml, "messages.access-revoked", "messages.revoked");
        yaml.set(ConfigUpgrade.VERSION, 1);
        ConfigUpgrade.replace(configFile, yaml.saveToString());
    }

    private static void move(YamlConfiguration yaml, String oldKey, String key) {
        if (!yaml.isSet(oldKey)) return;
        if (!yaml.isSet(key)) yaml.set(key, yaml.get(oldKey));
        yaml.set(oldKey, null);
    }
}
