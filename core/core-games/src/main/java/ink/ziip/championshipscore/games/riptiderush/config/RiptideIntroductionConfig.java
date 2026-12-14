package ink.ziip.championshipscore.games.riptiderush.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;

import lombok.Getter;

import org.bukkit.Location;

/** A single teaching arena shared by every Riptide map, outside the published race worlds. */
@Getter
public final class RiptideIntroductionConfig extends BaseConfigurationFile {
    private final String fileName = PluginPaths.RELATIVE.riptideIntroductionFile().toString();
    private final String resourceName = "riptiderush/introduction/arena.yml";

    @ConfigOption(path = "enabled")
    private boolean enabled = true;

    @ConfigOption(path = "spawn")
    private ConfiguredLocation spawn;

    public Location getSpawn() {
        return resolveLocation(spawn);
    }

    public RiptideIntroductionConfig(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public int getLatestVersion() {
        return 1;
    }
}
