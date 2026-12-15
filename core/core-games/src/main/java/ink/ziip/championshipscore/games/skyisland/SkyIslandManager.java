package ink.ziip.championshipscore.games.skyisland;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.skyisland.runtime.SkyIslandSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

public class SkyIslandManager
        extends ArenaSlotManager<SkyIslandConfig, ArenaSlot<SkyIslandConfig>> {
    private final GameTypeEnum game;

    public SkyIslandManager(RuntimePlugin plugin, GameTypeEnum game) {
        super(plugin);
        this.game = game;
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                game,
                name -> {
                    var config = new SkyIslandConfig(plugin, game, name);
                    config.initializeActiveTemplate(game);
                    register(config, false);
                });
    }

    private void register(SkyIslandConfig config, boolean draft) {
        config.setAreaName(config.getConfigName());
        var area = new ArenaSlot<>(plugin, game, config, SkyIslandSession::new);
        areas.put(config.getConfigName(), area);
        if (!draft) area.loadPublishedMapOrDraft(org.bukkit.World.Environment.NORMAL);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        if (!createTemplateDraft(game, config, "")) return false;

        register(config, true);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        config.initializeActiveTemplate(game);
        register(config, false);
        return true;
    }
}
