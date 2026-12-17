package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the AceRace domain; persisted by MessageConfig. */
public final class AceRaceMessages {
    private AceRaceMessages() {}

    @ConfigOption(path = "games.AceRace.start-preparation")
    public static String ACE_RACE_START_PREPARATION;

    @ConfigOption(path = "games.AceRace.game-start-title")
    public static String ACE_RACE_GAME_START_TITLE;

    @ConfigOption(path = "games.AceRace.game-start-subtitle")
    public static String ACE_RACE_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.AceRace.game-end-title")
    public static String ACE_RACE_GAME_END_TITLE;

    @ConfigOption(path = "games.AceRace.game-end-subtitle")
    public static String ACE_RACE_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.AceRace.action-bar-count-down")
    public static String ACE_RACE_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.AceRace.received-elytra")
    public static String ACE_RACE_RECEIVED_ELYTRA;

    @ConfigOption(path = "games.AceRace.received-trident")
    public static String ACE_RACE_RECEIVED_TRIDENT;

    @ConfigOption(path = "games.AceRace.received-dolphins-grace")
    public static String ACE_RACE_RECEIVED_DOLPHINS_GRACE;

    @ConfigOption(path = "games.AceRace.lap-completed")
    public static String ACE_RACE_LAP_COMPLETED;

    @ConfigOption(path = "games.AceRace.finished")
    public static String ACE_RACE_FINISHED;

    @ConfigOption(path = "games.AceRace.returned-to-respawn-point")
    public static String ACE_RACE_RETURNED_TO_RESPAWN_POINT;

    @ConfigOption(path = "games.AceRace.launch-pad")
    public static String ACE_RACE_LAUNCH_PAD;

    @ConfigOption(path = "games.AceRace.jump-pad")
    public static String ACE_RACE_JUMP_PAD;

    @ConfigOption(path = "games.AceRace.speed-boost")
    public static String ACE_RACE_SPEED_BOOST;
}
