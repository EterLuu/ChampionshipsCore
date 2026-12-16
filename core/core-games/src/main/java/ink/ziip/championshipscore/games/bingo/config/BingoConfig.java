package ink.ziip.championshipscore.games.bingo.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoPermanentEffects;
import ink.ziip.championshipscore.protocol.BingoStartRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Per-area settings for generated Bingo dimensions, placement and effects. */
@Getter
@Setter
public class BingoConfig extends BaseGameConfig {
    public static final int INTRODUCTION_SECONDS = 45;
    private final String resourceName = "bingo/map.yml";
    private final String folderName = PluginPaths.RELATIVE.bingoAreasDir() + "/";

    public BingoConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.Bingo;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @Override
    public Vector getAreaPos1() {
        return null;
    }

    @Override
    public Vector getAreaPos2() {
        return null;
    }

    /** Optional explicit spectator viewpoint; falls back to the bingo world spawn when unset. */
    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    @Override
    protected void configureDraft() {
        spectatorSpawnPoint = null;
    }

    @Override
    protected boolean useBundledDefault(String path) {
        return !path.equals("spawns.spectator") && super.useBundledDefault(path);
    }

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    /** Local disc or ring radius in blocks. The Worker assigns teams within world bounds. */
    @ConfigOption(path = "scatter-radius")
    private int scatterRadius = 6;

    /** Local radial jitter in blocks. Zero selects a disc instead of a ring. */
    @ConfigOption(path = "scatter-jitter")
    private int scatterJitter = 0;

    /**
     * Max attempts to find a safe scatter spot per player before falling back to the world spawn.
     */
    @ConfigOption(path = "scatter-max-tries")
    private int scatterMaxTries = 32;

    /**
     * Permanent potion effects granted to every participant for the whole round (applied at round
     * start, kept alive via the tracker, cleared at round end). Each entry is {@code
     * "<effect>:<level>"} where {@code <level>} is the in-game displayed level (1 = I, 8 = VIII)
     * and may be omitted (defaults to I); {@code <effect>} is a vanilla PotionEffectType key
     * (night_vision, jump_boost, speed, haste, …). See {@link BingoPermanentEffects}.
     */
    @ConfigOption(path = "permanent-effects")
    private List<String> permanentEffects = List.of("night_vision:1");

    public BingoStartRules startRules(GameRunMode mode) {
        boolean daily = mode == GameRunMode.DAILY;
        return new BingoStartRules(
                games().bingo().rules().prepareTime(),
                5,
                daily ? 180 : scatterRadius,
                daily ? 32 : scatterJitter,
                daily ? 40 : scatterMaxTries,
                180,
                daily ? List.of() : permanentEffects);
    }
}
