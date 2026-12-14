package ink.ziip.championshipscore.games.laserbox;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxIntroductionArena;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.List;

/** Loads configured LaserBox maps and exposes their arena copies as paired-game instances. */
public final class LaserBoxManager extends BaseGameInstanceManager<LaserBoxArea> {

    private final java.util.Map<String, LaserBoxIntroductionArena> lessons =
            new java.util.HashMap<>();
    private LaserBoxIntroductionArena definitions;

    public LaserBoxManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        definitions = new LaserBoxIntroductionArena(plugin);
        definitions.readDefinitions();
        loadMapDefinitions(
                new File(plugin.getDataFolder(), "laserbox"),
                (name, file) -> {
                    var config = new LaserBoxConfig(plugin, name);
                    config.initializeConfiguration(plugin.getFolder());
                    if (!loadConfiguredWorld(GameTypeEnum.LaserBox, config)) return;
                    createInstances(name, config);
                });
    }

    public LaserBoxIntroductionArena demandIntroduction(org.bukkit.World world) {
        if (definitions == null || world == null) return null;
        var arena = lessons.computeIfAbsent(world.getName(), name -> definitions.newArena());
        arena.bind(world);
        return arena;
    }

    public void releaseIntroduction(LaserBoxIntroductionArena arena) {
        if (arena == null
                || getRuntimeInstances().stream().anyMatch(slot -> slot.usesLesson(arena))) return;
        if (lessons.values().remove(arena)) arena.close();
    }

    @Override
    public boolean protectsWorld(String name) {
        var arena = lessons.get(name);
        return arena != null && arena.busy();
    }

    @Override
    public void unload() {
        super.unload();
        lessons.values().forEach(LaserBoxIntroductionArena::close);
        lessons.clear();
        definitions = null;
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
    public void refreshMapInstances(@NotNull String name) {
        getMapInstances(name);
    }

    @Override
    public synchronized List<LaserBoxArea> getMapInstances(@NotNull String mapName) {
        LaserBoxArea first = getArea(mapName);
        if (first == null) return List.of();
        LaserBoxConfig config = (LaserBoxConfig) first.mapDefinition();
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
}
