package ink.ziip.championshipscore.games.parkourtag;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagRotation;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

public class ParkourTagManager extends BaseGameInstanceManager<ParkourTagArea> {
    public ParkourTagManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        deferMapLoad(
                () -> {
                    Set<String> loadedWorlds = new HashSet<>();
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "parkourtag"),
                            (name, file) -> {
                                YamlConfiguration raw = YamlConfiguration.loadConfiguration(file);
                                String worldName = raw.getString("world-name", "");
                                if (worldName == null || worldName.isBlank()) {
                                    ParkourTagConfig config = new ParkourTagConfig(plugin, name);
                                    config.initializeConfiguration(plugin.getFolder());
                                    createInstances(name, config);
                                    return;
                                }
                                if (loadedWorlds.add(worldName) && !loadArenaWorld(worldName)) {
                                    loadedWorlds.remove(worldName);
                                    return;
                                }
                                ParkourTagConfig config = new ParkourTagConfig(plugin, name);
                                config.initializeConfiguration(plugin.getFolder());
                                createInstances(name, config);
                            });
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        ParkourTagConfig parkourTagConfig = new ParkourTagConfig(plugin, name);
        if (!parkourTagConfig.createDraft(plugin.getFolder(), "")) return false;

        createInstances(name, parkourTagConfig);
        return true;
    }

    private void createInstances(String mapName, ParkourTagConfig config) {
        createMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new ParkourTagArea(plugin, config, index, false));
    }

    @Override
    protected boolean allowsSharedMapWorlds() {
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        ParkourTagConfig config = new ParkourTagConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        createInstances(name, config);
        return true;
    }

    public static boolean coversRounds(ChampionshipTeam team, int rounds) {
        return ParkourTagRotation.covers(team, rounds, CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES);
    }
}
