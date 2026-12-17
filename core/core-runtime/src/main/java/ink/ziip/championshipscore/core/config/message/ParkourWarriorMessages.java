package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the ParkourWarrior domain; persisted by MessageConfig. */
public final class ParkourWarriorMessages {
    private ParkourWarriorMessages() {}

    @ConfigOption(path = "games.ParkourWarrior.start-preparation")
    public static String PARKOUR_WARRIOR_START_PREPARATION;

    @ConfigOption(path = "games.ParkourWarrior.game-start-soon-title")
    public static String PARKOUR_WARRIOR_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.ParkourWarrior.game-start-title")
    public static String PARKOUR_WARRIOR_GAME_START_TITLE;

    @ConfigOption(path = "games.ParkourWarrior.game-start-subtitle")
    public static String PARKOUR_WARRIOR_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.ParkourWarrior.game-end-title")
    public static String PARKOUR_WARRIOR_GAME_END_TITLE;

    @ConfigOption(path = "games.ParkourWarrior.game-end-subtitle")
    public static String PARKOUR_WARRIOR_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.ParkourWarrior.action-bar-count-down")
    public static String PARKOUR_WARRIOR_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.ParkourWarrior.sudden-death-count-down", nullable = true)
    public static String PARKOUR_WARRIOR_SUDDEN_DEATH_COUNT_DOWN;

    @ConfigOption(path = "games.ParkourWarrior.sudden-death-start-count-down")
    public static String PARKOUR_WARRIOR_SUDDEN_DEATH_START_COUNT_DOWN;

    @ConfigOption(path = "games.ParkourWarrior.arrived-at-checkpoint")
    public static String PARKOUR_WARRIOR_SUB_CHECKPOINT_ENTERED;

    @ConfigOption(path = "games.ParkourWarrior.arrived-at-sub-checkpoint")
    public static String PARKOUR_WARRIOR_SUB_CHECKPOINT_ARRIVED;

    @ConfigOption(path = "games.ParkourWarrior.complete-sub-checkpoint")
    public static String PARKOUR_WARRIOR_SUB_CHECKPOINT_COMPLETED;

    @ConfigOption(path = "games.ParkourWarrior.arrived-at-end-point")
    public static String PARKOUR_WARRIOR_END_CHECKPOINT_COMPLETED;

    @ConfigOption(path = "games.ParkourWarrior.fall-into-void")
    public static String PARKOUR_WARRIOR_FALL_INTO_VOID;

    @ConfigOption(path = "games.ParkourWarrior.kits.back-tool")
    public static String PARKOUR_WARRIOR_KITS_BACK_TOOL_NAME;

    @ConfigOption(path = "games.ParkourWarrior.start-sudden-death")
    public static String PARKOUR_WARRIOR_START_SUDDEN_DEATH;

    @ConfigOption(path = "games.ParkourWarrior.start-sudden-death-title", nullable = true)
    public static String PARKOUR_WARRIOR_START_SUDDEN_DEATH_TITLE;

    @ConfigOption(path = "games.ParkourWarrior.start-sudden-death-subtitle", nullable = true)
    public static String PARKOUR_WARRIOR_START_SUDDEN_DEATH_SUBTITLE;
}
