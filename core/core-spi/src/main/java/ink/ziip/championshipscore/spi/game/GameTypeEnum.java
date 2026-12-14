package ink.ziip.championshipscore.spi.game;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public enum GameTypeEnum {
    Bingo,
    ParkourTag(Layout.PAIRED_COPIES),
    BattleBox(Layout.PAIRED_COPIES),
    TNTRun(Layout.SUB_ARENAS),
    LaserShowdown(Layout.SUB_ARENAS),
    SkyWars,
    SkyBlockle,
    TGTTOS,
    DragonEggCarnival,
    ParkourWarrior,
    HotyCodyDusky(Layout.SUB_ARENAS),
    BuildMart,
    Dodgebolt,
    AceRace,
    RiptideRush,
    FrostbiteFrenzy(Layout.SUB_ARENAS),
    FrostbiteConquest,
    LaserBox(Layout.PAIRED_COPIES),
    SulfurSoccer,
    CraftingFeast(Layout.SUB_ARENAS),
    IAmNotARobot(Layout.SUB_ARENAS);

    public static boolean coversChaserRounds(int members, int rounds, int limit) {
        return (long) members * limit >= rounds;
    }

    public static final int ROBOT_TRACKS = 4;

    private enum Layout {
        SINGLE,
        PAIRED_COPIES,
        SUB_ARENAS
    }

    private final Layout layout;

    GameTypeEnum() {
        this(Layout.SINGLE);
    }

    GameTypeEnum(Layout layout) {
        this.layout = layout;
    }

    public boolean pairedCopies() {
        return layout == Layout.PAIRED_COPIES;
    }

    public boolean internalArenas() {
        return layout == Layout.SUB_ARENAS;
    }

    /** Canonical command token shared by command parsing and tab completion. */
    public @NotNull String commandName() {
        return switch (this) {
            case LaserShowdown -> "lasershowdown";
            case RiptideRush -> "riptide";
            case FrostbiteFrenzy -> "frostbite-showdown";
            case FrostbiteConquest -> "frostbite-conquest";
            default -> name().toLowerCase(Locale.ROOT);
        };
    }

    public String configurationName() {
        return this == FrostbiteFrenzy || this == FrostbiteConquest ? commandName() : name();
    }

    /**
     * Parses canonical command tokens as well as enum names, ignoring dashes and underscores.
     * Keeping this here prevents each command from maintaining a slightly different game-name map.
     */
    public static @Nullable GameTypeEnum fromCommand(@NotNull String raw) {
        String normalized = normalize(raw);
        if (normalized.equals("frostbite")) return FrostbiteFrenzy;
        for (GameTypeEnum game : values()) {
            if (normalize(game.commandName()).equals(normalized)
                    || normalize(game.name()).equals(normalized)) return game;
        }
        return null;
    }

    private static @NotNull String normalize(@NotNull String value) {
        return value.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }

    public @NotNull String englishName() {
        String configured = GameLabels.PROVIDER.englishName(this);
        if (configured != null && !configured.isBlank()) return configured;
        return switch (this) {
            case Bingo -> "Bingo";
            case ParkourTag -> "Parkour Tag";
            case BattleBox -> "Battle Box";
            case TNTRun -> "TNT Run";
            case LaserShowdown -> "Laser Showdown";
            case SkyWars -> "Sky Wars";
            case SkyBlockle -> "Sky Blockle";
            case TGTTOS -> "TGTTOS";
            case DragonEggCarnival -> "Dragon Egg Carnival";
            case ParkourWarrior -> "Parkour Warrior";
            case HotyCodyDusky -> "Hoty Cody Dusky";
            case BuildMart -> "Build Mart";
            case CraftingFeast -> "Crafting Feast";
            case IAmNotARobot -> "I am not a ROBOT";
            case Dodgebolt -> "Dodgebolt";
            case AceRace -> "Ace Race";
            case RiptideRush -> "Riptide Rush";
            case FrostbiteFrenzy -> "Frostbite Showdown";
            case FrostbiteConquest -> "Frostbite Conquest";
            case LaserBox -> "Laser Box";
            case SulfurSoccer -> "Sulfur Soccer";
        };
    }

    @Override
    public String toString() {
        var label = GameLabels.PROVIDER.name(this);
        return label == null ? name() : label;
    }
}
