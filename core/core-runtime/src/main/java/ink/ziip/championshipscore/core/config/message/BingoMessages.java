package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the Bingo domain; persisted by MessageConfig. */
public final class BingoMessages {
    private BingoMessages() {}

    @ConfigOption(path = "games.Bingo.start-preparation")
    public static String BINGO_START_PREPARATION;

    @ConfigOption(path = "games.Bingo.start-preparation-title")
    public static String BINGO_START_PREPARATION_TITLE;

    @ConfigOption(path = "games.Bingo.start-preparation-subtitle")
    public static String BINGO_START_PREPARATION_SUBTITLE;

    @ConfigOption(path = "games.Bingo.game-start")
    public static String BINGO_GAME_START;

    @ConfigOption(path = "games.Bingo.game-start-title")
    public static String BINGO_GAME_START_TITLE;

    @ConfigOption(path = "games.Bingo.game-start-subtitle")
    public static String BINGO_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.Bingo.game-end")
    public static String BINGO_GAME_END;

    @ConfigOption(path = "games.Bingo.game-end-title")
    public static String BINGO_GAME_END_TITLE;

    @ConfigOption(path = "games.Bingo.game-end-subtitle")
    public static String BINGO_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.Bingo.action-bar-count-down")
    public static String BINGO_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.Bingo.action-bar-count-down-pvp")
    public static String BINGO_ACTION_BAR_COUNT_DOWN_PVP;

    @ConfigOption(path = "games.Bingo.action-bar-count-down-protection")
    public static String BINGO_ACTION_BAR_COUNT_DOWN_PROTECTION;

    @ConfigOption(path = "games.Bingo.pvp-protection")
    public static String BINGO_PVP_PROTECTION;

    @ConfigOption(path = "games.Bingo.pvp-active")
    public static String BINGO_PVP_ACTIVE;

    @ConfigOption(path = "games.Bingo.pvp-start-count-down")
    public static String BINGO_PVP_START_COUNT_DOWN;

    @ConfigOption(path = "games.Bingo.pvp-started")
    public static String BINGO_PVP_STARTED;

    @ConfigOption(path = "games.Bingo.task-completed")
    public static String BINGO_TASK_COMPLETED;

    @ConfigOption(path = "games.Bingo.game-winner")
    public static String BINGO_GAME_WINNER;
}
