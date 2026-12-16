package ink.ziip.championshipscore.core.config.manager;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;

import lombok.Getter;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

@Getter
public abstract class BaseConfigurationManager extends BaseManager {
    private final List<BaseConfigurationFile> configs = new ArrayList<>();

    public BaseConfigurationManager(@NotNull RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        if (!reload()) throw new IllegalStateException("Configuration initialization failed");
    }

    @Override
    public void unload() {}

    protected boolean loadConfiguration(BaseConfigurationFile file) {
        return file.initializeConfigurationChecked(plugin.getFolder());
    }

    public boolean reload() {
        Map<BaseConfigurationFile, String> snapshots = new IdentityHashMap<>();
        for (BaseConfigurationFile configurationFile : configs)
            snapshots.put(configurationFile, configurationFile.captureRuntimeConfiguration());

        for (BaseConfigurationFile baseConfigurationFile : configs) {
            if (loadConfiguration(baseConfigurationFile)) continue;
            snapshots.forEach(BaseConfigurationFile::restoreRuntimeConfiguration);
            return false;
        }
        return true;
    }
}
