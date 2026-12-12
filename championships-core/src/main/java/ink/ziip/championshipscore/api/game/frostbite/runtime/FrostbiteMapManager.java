package ink.ziip.championshipscore.api.game.frostbite.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.concurrent.CompletableFuture;

public abstract class FrostbiteMapManager<C extends BaseGameConfig, A extends BaseGameInstance>
        extends BaseGameInstanceManager<A> {
    private final String directory;

    protected FrostbiteMapManager(ChampionshipsCore plugin, String directory) {
        super(plugin);
        this.directory = directory;
    }

    protected abstract C newConfig(String name);

    protected abstract A createArea(C config, boolean draft);

    @Override
    public final void load() {
        deferMapLoad(
                () ->
                        loadMapDefinitions(
                                new File(plugin.getDataFolder(), directory),
                                (name, file) -> registerExisting(name)));
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        C config = newConfig(name);
        if (!config.initializeConfigurationChecked(plugin.getFolder())) return false;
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
        if (!config.createDraft(plugin.getFolder(), worldName)) return false;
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
