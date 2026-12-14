package ink.ziip.championshipscore.core.config.message;

import org.bukkit.configuration.file.YamlConfiguration;

import java.util.List;

public final class GuiConfigFixture {
    private GuiConfigFixture() {}

    public static List<String> validate(YamlConfiguration config) {
        return GuiConfig.validate(config);
    }
}
