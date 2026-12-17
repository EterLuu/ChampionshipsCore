package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the SulfurSoccer domain; persisted by MessageConfig. */
public final class SulfurSoccerMessages {
    private SulfurSoccerMessages() {}

    @ConfigOption(path = "games.SulfurSoccer.score")
    public static String SULFUR_SOCCER_SCORE;

    @ConfigOption(path = "games.SulfurSoccer.goal")
    public static String SULFUR_SOCCER_GOAL;

    @ConfigOption(path = "games.SulfurSoccer.goal-title")
    public static String SULFUR_SOCCER_GOAL_TITLE;

    @ConfigOption(path = "games.SulfurSoccer.goal-subtitle")
    public static String SULFUR_SOCCER_GOAL_SUBTITLE;

    @ConfigOption(path = "games.SulfurSoccer.opening-title", nullable = true)
    public static String SULFUR_SOCCER_OPENING_TITLE;

    @ConfigOption(path = "games.SulfurSoccer.restart-title", nullable = true)
    public static String SULFUR_SOCCER_RESTART_TITLE;

    @ConfigOption(path = "games.SulfurSoccer.warmup-start", nullable = true)
    public static String SULFUR_SOCCER_WARMUP_START;

    @ConfigOption(path = "games.SulfurSoccer.warmup-time", nullable = true)
    public static String SULFUR_SOCCER_WARMUP_TIME;

    @ConfigOption(path = "games.SulfurSoccer.time-up", nullable = true)
    public static String SULFUR_SOCCER_TIME_UP;

    @ConfigOption(path = "games.SulfurSoccer.shootout-start", nullable = true)
    public static String SULFUR_SOCCER_SHOOTOUT_START;

    @ConfigOption(path = "games.SulfurSoccer.penalty-turn", nullable = true)
    public static String SULFUR_SOCCER_PENALTY_TURN;

    @ConfigOption(path = "games.SulfurSoccer.penalty-goal", nullable = true)
    public static String SULFUR_SOCCER_PENALTY_GOAL;

    @ConfigOption(path = "games.SulfurSoccer.penalty-miss", nullable = true)
    public static String SULFUR_SOCCER_PENALTY_MISS;

    @ConfigOption(path = "games.SulfurSoccer.penalty-score", nullable = true)
    public static String SULFUR_SOCCER_PENALTY_SCORE;

    @ConfigOption(path = "games.SulfurSoccer.state-end")
    public static String SULFUR_SOCCER_STATE_END;

    @ConfigOption(path = "games.SulfurSoccer.state-paused")
    public static String SULFUR_SOCCER_STATE_PAUSED;

    @ConfigOption(path = "games.SulfurSoccer.state-warmup")
    public static String SULFUR_SOCCER_STATE_WARMUP;

    @ConfigOption(path = "games.SulfurSoccer.state-shootout")
    public static String SULFUR_SOCCER_STATE_SHOOTOUT;

    @ConfigOption(path = "games.SulfurSoccer.state-regulation")
    public static String SULFUR_SOCCER_STATE_REGULATION;

    @ConfigOption(path = "games.SulfurSoccer.pearl-rejected", nullable = true)
    public static String SULFUR_SOCCER_PEARL_REJECTED;

    @ConfigOption(path = "games.SulfurSoccer.ball-reset")
    public static String SULFUR_SOCCER_BALL_RESET;

    @ConfigOption(path = "games.SulfurSoccer.paused")
    public static String SULFUR_SOCCER_PAUSED;

    @ConfigOption(path = "games.SulfurSoccer.resumed")
    public static String SULFUR_SOCCER_RESUMED;

    @ConfigOption(path = "games.SulfurSoccer.champion")
    public static String SULFUR_SOCCER_CHAMPION;

    @ConfigOption(path = "games.SulfurSoccer.champion-subtitle")
    public static String SULFUR_SOCCER_CHAMPION_SUBTITLE;

    @ConfigOption(path = "games.SulfurSoccer.stopped")
    public static String SULFUR_SOCCER_STOPPED;

    @ConfigOption(path = "games.SulfurSoccer.end-title")
    public static String SULFUR_SOCCER_END_TITLE;

    @ConfigOption(path = "games.SulfurSoccer.scheduled")
    public static String SULFUR_SOCCER_SCHEDULED;

    @ConfigOption(path = "games.SulfurSoccer.finalists")
    public static String SULFUR_SOCCER_FINALISTS;

    @ConfigOption(path = "games.SulfurSoccer.start-failed")
    public static String SULFUR_SOCCER_START_FAILED;
}
