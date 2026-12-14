package ink.ziip.championshipscore.configuration.manager;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.configuration.config.BaseConfigurationFile;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.GuiConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;

public class ConfigurationManager extends BaseConfigurationManager {

    public ConfigurationManager(CorePlugin plugin) {
        super(plugin);
        getConfigs().add(new MessageConfig(plugin));
        getConfigs().add(new ScheduleMessageConfig(plugin));
        getConfigs().add(new GuiConfig(plugin));
        // Publish the core snapshot only after all presentation documents validate.
        getConfigs().add(new CCConfig(plugin));
    }

    private volatile GameIntroductions introductions;

    public GameIntroductions introductions() {
        return introductions;
    }

    @Override
    public boolean reload() {
        GameIntroductions candidate;
        try {
            candidate = GameIntroductions.load(plugin);
        } catch (java.io.IOException
                | org.bukkit.configuration.InvalidConfigurationException
                | RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Invalid rules.yml", e);
            return false;
        }
        if (!super.reload()) return false;
        introductions = candidate;
        return true;
    }

    public CCConfig getCCConfig() {
        for (BaseConfigurationFile configurationFile : getConfigs()) {
            if (configurationFile instanceof CCConfig) return (CCConfig) configurationFile;
        }
        throw new IllegalStateException("No configuration file found.");
    }
}
