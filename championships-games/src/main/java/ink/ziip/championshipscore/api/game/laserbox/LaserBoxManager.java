package ink.ziip.championshipscore.api.game.laserbox;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxIntroductionArena;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.configuration.config.CCConfig;

import lombok.Getter;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Loads configured LaserBox maps and exposes their arena copies as paired-game instances. */
public final class LaserBoxManager extends BaseGameInstanceManager<LaserBoxArea> {

    @Getter private LaserBoxIntroductionArena introductionArena;

    public LaserBoxManager(CorePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        deferMapLoad(
                () -> {
                    if (!CCConfig.LAZY_ARENA_LOADING) loadIntroduction();
                    Set<String> loadedWorlds = new HashSet<>();
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "laserbox"),
                            (name, file) -> {
                                YamlConfiguration raw = YamlConfiguration.loadConfiguration(file);
                                String world = raw.getString("world-name", "");
                                if (world == null) world = "";
                                LaserBoxConfig config = new LaserBoxConfig(plugin, name);
                                config.initializeConfiguration(plugin.getFolder());
                                if (!world.isBlank()
                                        && loadedWorlds.add(world)
                                        && !loadArenaWorld(world)) {
                                    loadedWorlds.remove(world);
                                    return;
                                }
                                createInstances(name, config);
                            });
                });
    }

    private void loadIntroduction() {
        if (introductionArena != null) introductionArena.close();
        introductionArena = new LaserBoxIntroductionArena(plugin);
        introductionArena.load();
    }

    public void demandIntroduction() {
        var world = plugin.getServer().getWorld("laserbox");
        if (introductionArena != null && world != null && introductionArena.boundTo(world)) return;
        loadIntroduction();
        if (!plugin.getWorldManager().virtualization().names().contains("laserbox")
                && plugin.getServer().getWorld("laserbox") != null) loadArenaWorld("laserbox");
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
