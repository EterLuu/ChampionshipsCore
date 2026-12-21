package ink.ziip.championshipscore.core.game.setup;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

/** Read-only discovery for the hub and command completion. Browsing never loads a disabled game. */
public final class StudioMapCatalog {
    private StudioMapCatalog() {}

    public record Counts(int ready, int drafts) {}

    public static List<String> names(RuntimePlugin plugin, GameTypeEnum game) {
        if (!ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(game))
            return List.of();
        var games = plugin.getGameManager();
        if (games.isGameManagerLoaded(game)) return games.getAreaManager(game).getAreaNameList();
        try {
            return plugin.getWorldManager().templates().listMaps(game);
        } catch (IOException error) {
            plugin.getLogger().warning(error.getMessage());
            return List.of();
        }
    }

    public static Counts counts(RuntimePlugin plugin, GameTypeEnum game) {
        int ready = 0, drafts = 0;
        var games = plugin.getGameManager();
        for (String name : names(plugin, game)) {
            try {
                var id = new MapTemplateId(game, name);
                var config =
                        games.isGameManagerLoaded(game)
                                ? games.getAreaManager(game).getMapConfig(name)
                                : null;
                boolean playable;
                if (config != null) playable = config.isPrepareReady();
                else {
                    var file = plugin.getWorldManager().templates().activeConfigFile(id);
                    var document = YamlConfiguration.loadConfiguration(file.toFile());
                    playable =
                            document.getBoolean("prepare.published")
                                    && !document.getBoolean("prepare.dirty");
                }
                if (playable) ready++;
                if (!playable || plugin.getWorldManager().templates().hasDraft(id)) drafts++;
            } catch (IOException error) {
                plugin.getLogger().warning(error.getMessage());
            }
        }
        return new Counts(ready, drafts);
    }
}
