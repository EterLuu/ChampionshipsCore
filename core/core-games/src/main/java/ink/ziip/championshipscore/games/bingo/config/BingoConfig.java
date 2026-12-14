package ink.ziip.championshipscore.games.bingo.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoPermanentEffects;
import ink.ziip.championshipscore.protocol.BingoStartRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Per-area settings for generated Bingo dimensions, placement and scoring. */
@Getter
@Setter
public class BingoConfig extends BaseGameConfig {
    public static final int INTRODUCTION_SECONDS = 45;
    private final String resourceName = "bingo/areas/area.yml";
    private final String folderName = PluginPaths.RELATIVE.bingoAreasDir() + "/";

    public BingoConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public int getLatestVersion() {
        return 5;
    }

    /** Match duration in seconds. Default 12 minutes. */
    @ConfigOption(path = "timer")
    private int timer = 720;

    /** Preparation countdown before the round starts, in seconds. */
    @ConfigOption(path = "prepare-time")
    private int prepareTime = 10;

    /** Card width (3, 4 or 5). A 5-wide card has 12 lines (5 rows + 5 cols + 2 diagonals). */
    @ConfigOption(path = "card-width")
    private int cardWidth = 5;

    /**
     * Unused for bingo (whole-world play, no area bounding-box); kept only to satisfy the {@link
     * BaseGameConfig} area contract. Always null, hence nullable so a missing key does not log a
     * spurious "Failed to find configuration file" error on load.
     */
    @ConfigOption(path = "area-pos1", nullable = true)
    private Vector areaPos1;

    /** Unused for bingo (whole-world play); see {@link #areaPos1}. */
    @ConfigOption(path = "area-pos2", nullable = true)
    private Vector areaPos2;

    /** Optional explicit spectator viewpoint; falls back to the bingo world spawn when unset. */
    @ConfigOption(path = "spectator-spawn-point", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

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

    /**
     * Points awarded by claim rank: index 0 = first team to complete a cell, 1 = second, etc. The
     * last value is the floor for every later claim (6th team and beyond). Per the design doc:
     * 1st=60, 2nd=50, 3rd=40, 4th=30, 5th=20, 6th+=10. The completing player earns the cell points.
     */
    @ConfigOption(path = "points-per-rank")
    private List<Integer> pointsPerRank = List.of(60, 50, 40, 30, 20, 10);

    /**
     * Bonus for completing one of the first {@code line-bonus-major-count} lines. Awarded to every
     * member of the team (all team members receive +50), not just the completing player. Per the
     * design doc: first 4 lines = 50 each (per member).
     */
    @ConfigOption(path = "line-bonus")
    private int lineBonus = 50;

    @ConfigOption(path = "line-bonus-major-count")
    private int lineBonusMajorCount = 4;

    /**
     * Bonus for completing each subsequent (minor) line, per team member. Per the design doc: 25
     * each.
     */
    @ConfigOption(path = "line-bonus-minor")
    private int lineBonusMinor = 25;

    public BingoStartRules startRules(GameRunMode mode) {
        boolean daily = mode == GameRunMode.DAILY;
        return new BingoStartRules(
                prepareTime,
                5,
                daily ? 180 : scatterRadius,
                daily ? 32 : scatterJitter,
                daily ? 40 : scatterMaxTries,
                180,
                daily ? List.of() : permanentEffects);
    }

    /** Resolved points-per-rank as a primitive array, never empty. */
    public int[] pointsArray() {
        List<Integer> list = pointsPerRank;
        if (list == null || list.isEmpty()) return new int[] {1};
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }
}
