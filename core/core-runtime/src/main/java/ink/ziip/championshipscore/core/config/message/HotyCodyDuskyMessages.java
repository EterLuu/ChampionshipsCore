package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the HotyCodyDusky domain; persisted by MessageConfig. */
public final class HotyCodyDuskyMessages {
    private HotyCodyDuskyMessages() {}

    @ConfigOption(path = "games.HotyCodyDusky.start-preparation")
    public static String HOTY_CODY_DUSKY_START_PREPARATION;

    @ConfigOption(path = "games.HotyCodyDusky.game-start-soon-title")
    public static String HOTY_CODY_DUSKY_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.HotyCodyDusky.game-start-title")
    public static String HOTY_CODY_DUSKY_GAME_START_TITLE;

    @ConfigOption(path = "games.HotyCodyDusky.game-start-subtitle")
    public static String HOTY_CODY_DUSKY_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.HotyCodyDusky.game-end-title")
    public static String HOTY_CODY_DUSKY_GAME_END_TITLE;

    @ConfigOption(path = "games.HotyCodyDusky.game-end-subtitle")
    public static String HOTY_CODY_DUSKY_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.HotyCodyDusky.action-bar-count-down")
    public static String HOTY_CODY_DUSKY_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.HotyCodyDusky.give-cody-to-player")
    public static String HOTY_CODY_DUSKY_GIVE_CODY_TO_PLAYER;

    @ConfigOption(path = "games.HotyCodyDusky.player-death")
    public static String HOTY_CODY_DUSKY_PLAYER_DEATH;

    @ConfigOption(path = "games.HotyCodyDusky.player-received-cody")
    public static String HOTY_CODY_DUSKY_PLAYER_RECEIVED_CODY;

    @ConfigOption(path = "games.HotyCodyDusky.player-leave")
    public static String HOTY_CODY_DUSKY_PLAYER_LEAVE;

    @ConfigOption(path = "games.HotyCodyDusky.whole-team-was-killed")
    public static String HOTY_CODY_DUSKY_WHOLE_TEAM_WAS_KILLED;

    @ConfigOption(path = "games.HotyCodyDusky.intermission")
    public static String INTERMISSION;

    @ConfigOption(path = "games.HotyCodyDusky.immunity")
    public static String IMMUNITY;

    @ConfigOption(path = "games.HotyCodyDusky.scatter")
    public static String SCATTER;
}
