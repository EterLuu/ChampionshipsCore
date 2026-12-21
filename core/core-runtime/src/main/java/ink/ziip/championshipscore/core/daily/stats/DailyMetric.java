package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.daily.gui.DailyLeaderboardMenu;
import ink.ziip.championshipscore.core.game.model.LaserEquipment;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Metric registry shared by the DAILY stats and leaderboard menus, so both always list the same
 * per-game statistics. Values live either in the per-map stat table (count/damage/rate metrics) or
 * in the per-map time records (AceRace and MineHunt).
 */
public enum DailyMetric {
    MINEHUNT_WINS(GameTypeEnum.MineHunt, Format.COUNT, 1),
    MINEHUNT_RUNNER_WINS(GameTypeEnum.MineHunt, Format.COUNT, 1),
    MINEHUNT_HUNTER_WINS(GameTypeEnum.MineHunt, Format.COUNT, 1),
    MINEHUNT_HUNTER_ELIMINATIONS(GameTypeEnum.MineHunt, Format.COUNT, 1),
    MINEHUNT_RUNNER_KILLS(GameTypeEnum.MineHunt, Format.COUNT, 1),
    MINEHUNT_FASTEST_DRAGON(GameTypeEnum.MineHunt, Format.TIME, 1),
    BINGO_MAX_TASKS(GameTypeEnum.Bingo, Format.COUNT, 1),
    BINGO_MAX_LINES(GameTypeEnum.Bingo, Format.COUNT, 1),
    BINGO_MAX_FIRSTS(GameTypeEnum.Bingo, Format.COUNT, 1),
    ACERACE_FASTEST_LAP(GameTypeEnum.AceRace, Format.TIME, 1),
    ACERACE_FASTEST_THREE_LAPS(GameTypeEnum.AceRace, Format.TIME, 1),
    DRAGON_MAX_DAMAGE(GameTypeEnum.DragonEggCarnival, Format.DAMAGE, 1),
    DRAGON_FIRST_LIBERATE_RATE(GameTypeEnum.DragonEggCarnival, Format.PERCENT, 5),
    DRAGON_FIRST_NEXT_GEN_RATE(GameTypeEnum.DragonEggCarnival, Format.PERCENT, 5),
    DRAGON_FIRST_GATEWAY_RATE(GameTypeEnum.DragonEggCarnival, Format.PERCENT, 5),
    PKW_STARS_TIME(GameTypeEnum.ParkourWarrior, Format.COMPOSITE, 1),
    PKW_POINTS_TIME(GameTypeEnum.ParkourWarrior, Format.COMPOSITE, 1),
    LASERSHOWDOWN_WINS(GameTypeEnum.LaserShowdown, Format.COUNT, 1),
    LASERSHOWDOWN_AVERAGE_KILLS(GameTypeEnum.LaserShowdown, Format.DECIMAL, 1),
    LASERSHOWDOWN_HEADSHOT_RATE(GameTypeEnum.LaserShowdown, Format.PERCENT, 1),
    LASERSHOWDOWN_FAVORITE_GUN(GameTypeEnum.LaserShowdown, Format.WEAPON, 1);

    public enum Format {
        COUNT,
        TIME,
        DAMAGE,
        PERCENT,
        COMPOSITE,
        DECIMAL,
        WEAPON
    }

    private final GameTypeEnum game;
    private final Format format;

    /** Minimum per-map games played before a player may appear on this metric's leaderboard. */
    private final int leaderboardMinGames;

    DailyMetric(GameTypeEnum game, Format format, int leaderboardMinGames) {
        this.game = game;
        this.format = format;
        this.leaderboardMinGames = leaderboardMinGames;
    }

    public @NotNull GameTypeEnum game() {
        return game;
    }

    public @NotNull Format format() {
        return format;
    }

    public int leaderboardMinGames() {
        return leaderboardMinGames;
    }

    /** Time records rank ascending; every other metric ranks descending. */
    public boolean lowerBetter() {
        return format == Format.TIME;
    }

    public boolean isRate() {
        return format == Format.PERCENT;
    }

    public boolean isComposite() {
        return format == Format.COMPOSITE;
    }

    /** Label lookup key for one of three timed-record attempts. */
    public @NotNull String labelKey(int attempt) {
        return String.format(java.util.Locale.ROOT, "%s-best%d", labelKey(), attempt);
    }

    public @NotNull String labelKey() {
        return "daily.menus.statistics-screen.items.metric.states."
                + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static String mapSlug(String map) {
        return map.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    long qualifyingGames(DailyMapStat stat) {
        if (game == GameTypeEnum.LaserShowdown && this != LASERSHOWDOWN_WINS)
            return stat.laser().games();
        return isRate() ? stat.trackedGames() : stat.gamesPlayed();
    }

    private static double rate(long numerator, long total) {
        return total <= 0L ? Double.NaN : 100D * numerator / total;
    }

    double value(DailyMapStat stat) {
        return switch (this) {
            case MINEHUNT_RUNNER_WINS -> counter(stat, "runnerWins");
            case MINEHUNT_HUNTER_WINS -> counter(stat, "hunterWins");
            case MINEHUNT_HUNTER_ELIMINATIONS -> counter(stat, "hunterEliminations");
            case MINEHUNT_RUNNER_KILLS -> counter(stat, "runnerKills");
            case MINEHUNT_WINS, LASERSHOWDOWN_WINS ->
                    stat.gamesPlayed() > 0 ? stat.wins() : Double.NaN;
            case LASERSHOWDOWN_AVERAGE_KILLS ->
                    stat.laser().games() > 0
                            ? (double) stat.laser().kills() / stat.laser().games()
                            : Double.NaN;
            case LASERSHOWDOWN_HEADSHOT_RATE ->
                    rate(stat.laser().headHits(), stat.laser().enemyHits());
            case LASERSHOWDOWN_FAVORITE_GUN ->
                    stat.laser().favoriteGun() == null
                            ? Double.NaN
                            : stat.laser().favoriteGun().ordinal();
            case BINGO_MAX_TASKS -> stat.maxTasks() > 0 ? stat.maxTasks() : Double.NaN;
            case BINGO_MAX_LINES -> stat.maxLines() > 0 ? stat.maxLines() : Double.NaN;
            case BINGO_MAX_FIRSTS -> stat.maxFirstTasks() > 0 ? stat.maxFirstTasks() : Double.NaN;
            case DRAGON_MAX_DAMAGE ->
                    stat.maxDragonDamage() > 0D ? stat.maxDragonDamage() : Double.NaN;
            case DRAGON_FIRST_LIBERATE_RATE -> rate(stat.firstLiberate(), stat.trackedGames());
            case DRAGON_FIRST_NEXT_GEN_RATE -> rate(stat.firstNextGen(), stat.trackedGames());
            case DRAGON_FIRST_GATEWAY_RATE -> rate(stat.firstGateway(), stat.trackedGames());
            default -> Double.NaN;
        };
    }

    private static double counter(DailyMapStat stat, String name) {
        Long value = stat.metrics().get(name);
        return value == null ? Double.NaN : value;
    }

    DailyRecordType timeRecord() {
        return switch (this) {
            case MINEHUNT_FASTEST_DRAGON -> DailyRecordType.MINEHUNT_FASTEST_DRAGON;
            case ACERACE_FASTEST_LAP -> DailyRecordType.ACERACE_FASTEST_LAP;
            case ACERACE_FASTEST_THREE_LAPS -> DailyRecordType.ACERACE_FASTEST_THREE_LAPS;
            default -> throw new IllegalArgumentException(this + " is not timed");
        };
    }

    DailyPkwRecordType parkourRecord() {
        return switch (this) {
            case PKW_STARS_TIME -> DailyPkwRecordType.STARS_TIME;
            case PKW_POINTS_TIME -> DailyPkwRecordType.POINTS_TIME;
            default -> throw new IllegalArgumentException(this + " is not a composite record");
        };
    }

    /** Stable leaderboard id: per map when a map is given, otherwise the cross-map aggregate. */
    public @NotNull String boardId(@Nullable String map) {
        String suffix = map == null ? "overall" : "map_" + mapSlug(map);
        return name().toLowerCase(Locale.ROOT) + "_" + suffix;
    }

    /** Every metric registered for a game, in display order; empty when the game has none yet. */
    public static @NotNull List<DailyMetric> forGame(@NotNull GameTypeEnum game) {
        return java.util.Arrays.stream(values()).filter(metric -> metric.game == game).toList();
    }

    public boolean rankable() {
        return format != Format.WEAPON;
    }

    public static List<DailyMetric> rankedForGame(GameTypeEnum game) {
        return forGame(game).stream().filter(DailyMetric::rankable).toList();
    }

    /** Renders one metric value the same way in every menu. */
    public static @NotNull String format(@NotNull DailyMetric metric, double value) {
        return switch (metric.format()) {
            case TIME -> DailyLeaderboardMenu.formatDuration((long) value);
            case DAMAGE, DECIMAL -> String.format(Locale.ROOT, "%.1f", value);
            case WEAPON -> weaponName(LaserEquipment.values()[(int) value]);
            case PERCENT -> String.format(Locale.ROOT, "%.1f%%", value);
            case COUNT -> Long.toString(Math.round(value));
            case COMPOSITE -> Long.toString(Math.round(value));
        };
    }

    private static String weaponName(LaserEquipment gun) {
        String name =
                switch (gun) {
                    case SNIPER -> LaserBoxMessages.LASER_BOX_GUN_SNIPER_NAME;
                    case RIFLE -> LaserBoxMessages.LASER_BOX_GUN_RIFLE_NAME;
                    case SMG -> LaserBoxMessages.LASER_BOX_GUN_SMG_NAME;
                    case MACHINE -> LaserBoxMessages.LASER_BOX_GUN_MACHINE_NAME;
                    case SHOTGUN -> LaserBoxMessages.LASER_BOX_GUN_SHOTGUN_NAME;
                };
        return name == null ? gun.id() : name;
    }

    /** Formats a Parkour Warrior result using the primary value and its same-run duration. */
    public static @NotNull String format(
            @NotNull DailyMetric metric, double value, long durationMs) {
        if (!metric.isComposite() || durationMs < 0L) return format(metric, value);
        long totalSeconds = durationMs / 1_000L;
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        String duration = "%02d:%02d:%02d".formatted(hours, minutes, seconds);
        return LegacyText.plainText(
                switch (metric) {
                    case PKW_STARS_TIME ->
                            GuiConfig.line(
                                    valueKey(metric),
                                    0,
                                    Map.of(
                                            "stars",
                                            Long.toString(Math.round(value)),
                                            "duration",
                                            duration));
                    case PKW_POINTS_TIME ->
                            GuiConfig.line(
                                    valueKey(metric),
                                    0,
                                    Map.of(
                                            "points",
                                            Long.toString(Math.round(value)),
                                            "duration",
                                            duration));
                    default -> format(metric, value);
                });
    }

    private static @NotNull String valueKey(@NotNull DailyMetric metric) {
        return metric.labelKey() + ".lore";
    }
}
