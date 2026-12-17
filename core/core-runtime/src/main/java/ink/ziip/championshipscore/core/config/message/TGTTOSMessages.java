package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the TGTTOS domain; persisted by MessageConfig. */
public final class TGTTOSMessages {
    private TGTTOSMessages() {}

    @ConfigOption(path = "games.TGTTOS.start-preparation")
    public static String TGTTOS_START_PREPARATION;

    @ConfigOption(path = "games.TGTTOS.game-start-soon-title")
    public static String TGTTOS_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.TGTTOS.game-start-title")
    public static String TGTTOS_GAME_START_TITLE;

    @ConfigOption(path = "games.TGTTOS.game-start-subtitle")
    public static String TGTTOS_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.TGTTOS.game-end-title")
    public static String TGTTOS_GAME_END_TITLE;

    @ConfigOption(path = "games.TGTTOS.game-end-subtitle")
    public static String TGTTOS_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.TGTTOS.action-bar-count-down")
    public static String TGTTOS_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.TGTTOS.arrived-at-end-point")
    public static String TGTTOS_ARRIVED_AT_POINT;

    @ConfigOption(path = "games.TGTTOS.team-arrived-at-end-point")
    public static String TGTTOS_TEAM_ARRIVED_AT_POINT;

    @ConfigOption(path = "games.TGTTOS.return-reason.accident")
    public static String TGTTOS_RETURN_REASON_ACCIDENT;

    @ConfigOption(path = "games.TGTTOS.fall-into-void")
    public static String TGTTOS_FALL_INTO_VOID;

    @ConfigOption(path = "games.TGTTOS.return-to-start")
    public static String TGTTOS_RETURN_TO_START;
}
