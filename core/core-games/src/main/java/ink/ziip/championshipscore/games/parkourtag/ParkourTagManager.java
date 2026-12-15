package ink.ziip.championshipscore.games.parkourtag;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagRotation;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

public class ParkourTagManager
        extends ArenaSlotManager<ParkourTagConfig, ArenaSlot<ParkourTagConfig>> {
    public ParkourTagManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                GameTypeEnum.ParkourTag,
                name -> {
                    var config = new ParkourTagConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.ParkourTag);
                    if (!loadConfiguredWorld(GameTypeEnum.ParkourTag, config)) return;
                    createInstances(name, config);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        ParkourTagConfig parkourTagConfig = new ParkourTagConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.ParkourTag, parkourTagConfig, "")) return false;

        createInstances(name, parkourTagConfig);
        return true;
    }

    private void createInstances(String mapName, ParkourTagConfig config) {
        createMapInstances(mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        ParkourTagConfig config = new ParkourTagConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.ParkourTag);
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
        var config = first.mapDefinition();
        resizeMapInstances(mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    private ArenaSlot<ParkourTagConfig> createSlot(ParkourTagConfig config, int index) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.ParkourTag,
                config,
                index,
                c -> ParkourTagSession.venue(c, index),
                ParkourTagSession::new);
    }
}
