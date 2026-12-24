package ink.ziip.championshipscore.games.bingo.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.BingoPreset;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.WorldGameConfig;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;

public final class BingoConfig extends WorldGameConfig {
    public static final int INTRODUCTION_SECONDS = 45;

    public BingoConfig(RuntimePlugin plugin, String preset) {
        this(plugin, preset, null);
    }

    public BingoConfig(RuntimePlugin plugin, String preset, ManagedWorldSlot worlds) {
        super(plugin, preset, worlds);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.Bingo;
    }

    @Override
    public WorldBorderSpec worldBorder() {
        return games().bingo().borders();
    }

    private BingoPreset preset() {
        var selected = games().bingo().presets().get(configName);
        if (selected == null) throw new IllegalStateException("Unknown Bingo preset " + configName);
        return selected;
    }

    @Override
    public int getTimer() {
        return preset().timer();
    }

    public BingoStartRules startRules(GameRunMode mode) {
        var preset = preset();
        boolean daily = mode == GameRunMode.DAILY;
        return new BingoStartRules(
                games().bingo().rules().prepareTime(),
                5,
                daily ? 180 : preset.scatterRadius(),
                daily ? 32 : preset.scatterJitter(),
                daily ? 40 : preset.scatterMaxTries(),
                180,
                daily ? List.of() : preset.permanentEffects());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int size = ink.ziip.championshipscore.core.config.CCConfig.TEAM_MAX_EVENT_ROSTER_MEMBERS;
        return new FormalCapacity(
                16,
                size > 0 ? size : 4,
                16 * (size > 0 ? size : 4),
                "team.max-event-roster-members");
    }
}
