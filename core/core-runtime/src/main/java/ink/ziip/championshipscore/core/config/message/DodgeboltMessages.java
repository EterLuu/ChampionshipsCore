package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the Dodgebolt domain; persisted by MessageConfig. */
public final class DodgeboltMessages {
    private DodgeboltMessages() {}

    @ConfigOption(path = "games.Dodgebolt.start-preparation", nullable = true)
    public static String DODGEBOLT_START_PREPARATION;

    @ConfigOption(path = "games.Dodgebolt.game-start-soon-title", nullable = true)
    public static String DODGEBOLT_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.Dodgebolt.game-start-title", nullable = true)
    public static String DODGEBOLT_GAME_START_TITLE;

    @ConfigOption(path = "games.Dodgebolt.game-start-subtitle", nullable = true)
    public static String DODGEBOLT_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.game-end-title", nullable = true)
    public static String DODGEBOLT_GAME_END_TITLE;

    @ConfigOption(path = "games.Dodgebolt.game-end-subtitle", nullable = true)
    public static String DODGEBOLT_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.hit", nullable = true)
    public static String DODGEBOLT_HIT;

    @ConfigOption(path = "games.Dodgebolt.eliminated", nullable = true)
    public static String DODGEBOLT_ELIMINATED;

    @ConfigOption(path = "games.Dodgebolt.shrink", nullable = true)
    public static String DODGEBOLT_SHRINK;

    @ConfigOption(path = "games.Dodgebolt.shrink-warning", nullable = true)
    public static String DODGEBOLT_SHRINK_WARNING;

    @ConfigOption(path = "games.Dodgebolt.round-win", nullable = true)
    public static String DODGEBOLT_ROUND_WIN;

    @ConfigOption(path = "games.Dodgebolt.round-win-title", nullable = true)
    public static String DODGEBOLT_ROUND_WIN_TITLE;

    @ConfigOption(path = "games.Dodgebolt.round-win-subtitle", nullable = true)
    public static String DODGEBOLT_ROUND_WIN_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.score-bar", nullable = true)
    public static String DODGEBOLT_SCORE_BAR;

    @ConfigOption(path = "games.Dodgebolt.state-live", nullable = true)
    public static String DODGEBOLT_STATE_LIVE;

    @ConfigOption(path = "games.Dodgebolt.state-paused", nullable = true)
    public static String DODGEBOLT_STATE_PAUSED;

    @ConfigOption(path = "games.Dodgebolt.paused", nullable = true)
    public static String DODGEBOLT_PAUSED;

    @ConfigOption(path = "games.Dodgebolt.paused-title", nullable = true)
    public static String DODGEBOLT_PAUSED_TITLE;

    @ConfigOption(path = "games.Dodgebolt.paused-subtitle", nullable = true)
    public static String DODGEBOLT_PAUSED_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.resumed", nullable = true)
    public static String DODGEBOLT_RESUMED;

    @ConfigOption(path = "games.Dodgebolt.resumed-title", nullable = true)
    public static String DODGEBOLT_RESUMED_TITLE;

    @ConfigOption(path = "games.Dodgebolt.resumed-subtitle", nullable = true)
    public static String DODGEBOLT_RESUMED_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.round-restarted", nullable = true)
    public static String DODGEBOLT_ROUND_RESTARTED;

    @ConfigOption(path = "games.Dodgebolt.champion", nullable = true)
    public static String DODGEBOLT_CHAMPION;

    @ConfigOption(path = "games.Dodgebolt.champion-title", nullable = true)
    public static String DODGEBOLT_CHAMPION_TITLE;

    @ConfigOption(path = "games.Dodgebolt.champion-subtitle", nullable = true)
    public static String DODGEBOLT_CHAMPION_SUBTITLE;

    @ConfigOption(path = "games.Dodgebolt.stopped", nullable = true)
    public static String DODGEBOLT_STOPPED;

    @ConfigOption(path = "games.Dodgebolt.cant-shoot", nullable = true)
    public static String DODGEBOLT_CANT_SHOOT;

    @ConfigOption(path = "games.Dodgebolt.cant-cross", nullable = true)
    public static String DODGEBOLT_CANT_CROSS;
}
