package ink.ziip.championshipscore.games.laserbox;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxIntroductionArena;

import lombok.Getter;

import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.List;

/** Loads configured LaserBox maps and exposes their arena copies as paired-game instances. */
public final class LaserBoxManager extends BaseGameInstanceManager<LaserBoxArea> {

    @Getter private LaserBoxIntroductionArena introductionArena;

    public LaserBoxManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        deferMapLoad(
                () -> {
                    if (!loadArenaWorld("laserbox")) return;
                    introductionArena = new LaserBoxIntroductionArena(plugin);
                    introductionArena.readDefinitions();
                    if (!CCConfig.lazyArenaLoading(plugin)) demandIntroduction();

                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "laserbox"),
                            (name, file) -> {
                                var config = new LaserBoxConfig(plugin, name);
                                config.initializeConfiguration(plugin.getFolder());
                                if (!loadConfiguredWorld(config)) return;
                                createInstances(name, config);
                            });
                });
    }

    public void demandIntroduction() {
        var world = plugin.getServer().getWorld("laserbox");
        if (world != null && introductionArena != null && !introductionArena.boundTo(world))
            introductionArena.bind(world);
    }

    @Override
    public boolean protectsWorld(String name) {
        return name.equals("laserbox") && introductionArena != null && introductionArena.busy();
    }

    @Override
    public void unload() {
        if (introductionArena != null) introductionArena.close();
        introductionArena = null;
        super.unload();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        LaserBoxConfig config = new LaserBoxConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), worldName == null ? "" : worldName))
            return false;
        createInstances(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        LaserBoxConfig config = new LaserBoxConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        createInstances(name, config);
        return true;
    }

    @Override
    public synchronized List<LaserBoxArea> getMapInstances(@NotNull String mapName) {
        LaserBoxArea first = getArea(mapName);
        if (first == null) return List.of();
        LaserBoxConfig config = first.getGameConfig();
        return resizeMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new LaserBoxArea(plugin, config, index, false));
    }

    private void createInstances(String mapName, LaserBoxConfig config) {
        createMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new LaserBoxArea(plugin, config, index, false));
    }

    @Override
    protected boolean allowsSharedMapWorlds() {
        return true;
    }
}
