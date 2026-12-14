package ink.ziip.championshipscore.api.game.model;

import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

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

    public String teamCountFailure(int count) {
        if (count >= 2 && count <= 16) return null;
        return switch (this) {
            case FrostbiteConquest -> MessageConfig.codeText("conquest.team-count");
            case FrostbiteFrenzy ->
                    MessageConfig.codeText("game-start-rules.validate-team-count-4");
            default -> null;
        };
    }

    public String teamSizeFailure(String name, int size) {
        return switch (this) {
            case FrostbiteConquest ->
                    size > 4 ? MessageConfig.codeText("conquest.team-size", name) : null;
            case FrostbiteFrenzy ->
                    size > 4 ? MessageConfig.codeText("frostbite.team-size", name) : null;
            case SulfurSoccer ->
                    size > 4 ? MessageConfig.codeText("sulfur-soccer.team-size", name) : null;
            case IAmNotARobot ->
                    size > ROBOT_TRACKS
                            ? MessageConfig.codeText("robot.team-size", name, size)
                            : null;
            default -> null;
        };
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
        String configured =
                switch (this) {
                    case Bingo -> GameMessages.GAME_EN_BINGO;
                    case ParkourTag -> GameMessages.GAME_EN_PARKOUR_TAG;
                    case BattleBox -> GameMessages.GAME_EN_BATTLE_BOX;
                    case TNTRun -> GameMessages.GAME_EN_TNT_RUN;
                    case LaserShowdown -> GameMessages.GAME_EN_LASER_SHOWDOWN;
                    case SkyWars -> GameMessages.GAME_EN_SKY_WARS;
                    case SkyBlockle -> GameMessages.GAME_EN_SKY_BLOCKLE;
                    case TGTTOS -> GameMessages.GAME_EN_TGTTOS;
                    case DragonEggCarnival -> GameMessages.GAME_EN_DRAGON_EGG_CARNIVAL;
                    case ParkourWarrior -> GameMessages.GAME_EN_PARKOUR_WARRIOR;
                    case HotyCodyDusky -> GameMessages.GAME_EN_HOTY_CODY_DUSKY;
                    case BuildMart -> GameMessages.GAME_EN_BUILD_MART;
                    case CraftingFeast -> GameMessages.GAME_EN_CRAFTING_FEAST;
                    case IAmNotARobot -> GameMessages.GAME_EN_ROBOT;
                    case Dodgebolt -> GameMessages.GAME_EN_DODGEBOLT;
                    case AceRace -> GameMessages.GAME_EN_ACE_RACE;
                    case RiptideRush -> GameMessages.GAME_EN_RIPTIDE_RUSH;
                    case FrostbiteFrenzy -> GameMessages.GAME_EN_FROSTBITE;
                    case FrostbiteConquest -> GameMessages.GAME_EN_FROSTBITE_CONQUEST;
                    case LaserBox -> GameMessages.GAME_EN_LASER_BOX;
                    case SulfurSoccer -> GameMessages.GAME_EN_SULFUR_SOCCER;
                };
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
        return switch (this) {
            case Bingo -> GameMessages.GAME_BINGO;
            case ParkourTag -> GameMessages.GAME_PARKOUR_TAG;
            case BattleBox -> GameMessages.GAME_BATTLE_BOX;
            case TNTRun -> GameMessages.GAME_TNT_RUN;
            case LaserShowdown -> GameMessages.GAME_LASER_SHOWDOWN;
            case SkyWars -> GameMessages.GAME_SKY_WARS;
            case SkyBlockle -> GameMessages.GAME_SKY_BLOCKLE;
            case TGTTOS -> GameMessages.GAME_TGTTOS;
            case DragonEggCarnival -> GameMessages.GAME_DRAGON_EGG_CARNIVAL;
            case ParkourWarrior -> GameMessages.PARKOUR_WARRIOR;
            case HotyCodyDusky -> GameMessages.GAME_HOTY_CODY_DUSKY;
            case BuildMart -> GameMessages.GAME_BUILD_MART;
            case CraftingFeast -> GameMessages.GAME_CRAFTING_FEAST;
            case IAmNotARobot -> GameMessages.GAME_ROBOT;
            case Dodgebolt -> GameMessages.GAME_DODGEBOLT;
            case AceRace -> GameMessages.GAME_ACE_RACE;
            case RiptideRush -> GameMessages.GAME_RIPTIDE_RUSH;
            case FrostbiteFrenzy -> GameMessages.GAME_FROSTBITE;
            case FrostbiteConquest -> GameMessages.GAME_FROSTBITE_CONQUEST;
            case LaserBox -> GameMessages.GAME_LASER_BOX;
            case SulfurSoccer -> GameMessages.GAME_SULFUR_SOCCER;
        };
    }
}
