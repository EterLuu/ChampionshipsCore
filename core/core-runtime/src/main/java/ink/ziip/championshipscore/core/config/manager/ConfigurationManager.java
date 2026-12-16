package ink.ziip.championshipscore.core.config.manager;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class ConfigurationManager extends BaseConfigurationManager {

    public ConfigurationManager(RuntimePlugin plugin) {
        super(plugin);
        getConfigs().add(new MessageConfig(plugin));
        getConfigs().add(new GuiConfig(plugin));
        // Publish the core snapshot only after all presentation documents validate.
        getConfigs().add(new CCConfig(plugin));
    }

    private volatile GameIntroductions introductions;
    private GameIntroductions pendingIntroductions;

    public GamesConfig getGamesConfig() {
        return getCCConfig().getGamesConfig();
    }

    public GameIntroductions getGameIntroductions() {
        return introductions();
    }

    public GameIntroductions introductions() {
        return introductions;
    }

    @Override
    public synchronized boolean reload() {
        try {
            if (!super.reload()) return false;
            introductions = pendingIntroductions;
            return true;
        } finally {
            pendingIntroductions = null;
        }
    }

    @Override
    protected boolean loadConfiguration(BaseConfigurationFile file) {
        if (!super.loadConfiguration(file)) return false;
        // Width checks must use the incoming brand and prefixes within the same rollback scope.
        if (file instanceof MessageConfig) {
            try {
                pendingIntroductions = GameIntroductions.load(plugin);
            } catch (java.io.IOException
                    | org.bukkit.configuration.InvalidConfigurationException
                    | RuntimeException error) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Invalid rules.yml", error);
                return false;
            }
        }
        return true;
    }

    public CCConfig getCCConfig() {
        for (BaseConfigurationFile configurationFile : getConfigs()) {
            if (configurationFile instanceof CCConfig) return (CCConfig) configurationFile;
        }
        throw new IllegalStateException("No configuration file found.");
    }
}
