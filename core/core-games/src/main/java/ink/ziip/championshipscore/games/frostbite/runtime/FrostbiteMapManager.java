package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public abstract class FrostbiteMapManager<C extends BaseGameConfig, A extends BaseGameInstance>
        extends BaseGameInstanceManager<A> {
    private final GameTypeEnum game;

    protected FrostbiteMapManager(RuntimePlugin plugin, GameTypeEnum game) {
        super(plugin);
        this.game = game;
    }

    protected abstract C newConfig(String name);

    protected abstract A createArea(C config, boolean draft);

    @Override
    public final void load() {
        loadTemplateDefinitions(game, this::registerExisting);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        C config = newConfig(name);
        config.initializeActiveTemplate(game);
        config.setAreaName(name);
        A area = createArea(config, false);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(World.Environment.NORMAL);
        return true;
    }

    @Override
    protected final boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        return registerExisting(name);
    }

    @Override
    protected final boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        C config = newConfig(name);
        if (!createTemplateDraft(game, config, worldName)) return false;
        areas.put(name, createArea(config, true));
        return true;
    }

    public final CompletableFuture<Boolean> saveArea(String name) {
        A area = areas.get(name);
        if (area == null || area.getGameStageEnum() != GameStageEnum.WAITING)
            return CompletableFuture.completedFuture(false);
        return area.saveMap(World.Environment.NORMAL);
    }
}
