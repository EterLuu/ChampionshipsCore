package ink.ziip.championshipscore.games.parkourtag;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagRotation;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.io.File;

public class ParkourTagManager extends BaseGameInstanceManager<ParkourTagArea> {
    public ParkourTagManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadMapDefinitions(
                new File(plugin.getDataFolder(), "parkourtag"),
                (name, file) -> {
                    var config = new ParkourTagConfig(plugin, name);
                    config.initializeConfiguration(plugin.getFolder());
                    if (!loadConfiguredWorld(GameTypeEnum.ParkourTag, config)) return;
                    createInstances(name, config);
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

    @Override
    public synchronized void refreshMapInstances(@NotNull String mapName) {
        var first = getArea(mapName);
        if (first == null) return;
        var config = (ParkourTagConfig) first.mapDefinition();
        resizeMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new ParkourTagArea(plugin, config, index, false));
    }
}
