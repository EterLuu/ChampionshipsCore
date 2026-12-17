package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the ParkourTag domain; persisted by MessageConfig. */
public final class ParkourTagMessages {
    private ParkourTagMessages() {}

    @ConfigOption(path = "games.ParkourTag.start-preparation")
    public static String PARKOUR_TAG_START_PREPARATION;

    @ConfigOption(path = "games.ParkourTag.start-preparation-title")
    public static String PARKOUR_TAG_START_PREPARATION_TITLE;

    @ConfigOption(path = "games.ParkourTag.start-preparation-subtitle")
    public static String PARKOUR_TAG_START_PREPARATION_SUBTITLE;

    @ConfigOption(path = "games.ParkourTag.game-start-soon-title")
    public static String PARKOUR_TAG_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.ParkourTag.game-start-title")
    public static String PARKOUR_TAG_GAME_START_TITLE;

    @ConfigOption(path = "games.ParkourTag.game-start-subtitle")
    public static String PARKOUR_TAG_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.ParkourTag.game-end-title")
    public static String PARKOUR_TAG_GAME_END_TITLE;

    @ConfigOption(path = "games.ParkourTag.game-end-subtitle")
    public static String PARKOUR_TAG_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.ParkourTag.catch-player")
    public static String PARKOUR_TAG_CATCH_PLAYER;

    @ConfigOption(path = "games.ParkourTag.player-leave")
    public static String PARKOUR_TAG_PLAYER_LEAVE;

    @ConfigOption(path = "games.ParkourTag.become-chaser")
    public static String PARKOUR_TAG_BECOME_CHASER;

    @ConfigOption(path = "games.ParkourTag.become-chaser-last")
    public static String PARKOUR_TAG_BECOME_CHASER_LAST;

    @ConfigOption(path = "games.ParkourTag.chaser-selection-remaining")
    public static String PARKOUR_TAG_CHASER_SELECTION_REMAINING;

    @ConfigOption(path = "games.ParkourTag.chaser-selection-last")
    public static String PARKOUR_TAG_CHASER_SELECTION_LAST;

    @ConfigOption(path = "games.ParkourTag.become-chaser-failed")
    public static String PARKOUR_TAG_BECOME_CHASER_FAILED;

    @ConfigOption(path = "games.ParkourTag.action-bar-count-down")
    public static String PARKOUR_TAG_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.ParkourTag.show-points")
    public static String PARKOUR_TAG_SHOW_POINTS;

    @ConfigOption(path = "games.ParkourTag.whole-team-was-killed")
    public static String PARKOUR_TAG_WHOLE_TEAM_WAS_KILLED;

    @ConfigOption(path = "games.ParkourTag.kits.ender-eye")
    public static String PARKOUR_TAG_KITS_ENDER_EYE;

    @ConfigOption(path = "games.ParkourTag.kits.feather")
    public static String PARKOUR_TAG_KITS_FEATHER;

    @ConfigOption(path = "games.ParkourTag.kits.use-ender-eye")
    public static String PARKOUR_TAG_KITS_USE_ENDER_EYE;

    @ConfigOption(path = "games.ParkourTag.kits.use-feather")
    public static String PARKOUR_TAG_KITS_USE_FEATHER;
}
