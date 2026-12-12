package ink.ziip.championshipscore.configuration.config.message;

import ink.ziip.championshipscore.configuration.ConfigOption;

/** Message fields owned by the sky island domain; persisted by MessageConfig. */
public final class SkyIslandMessages {
    private SkyIslandMessages() {}

    @ConfigOption(path = "sky-island.start-preparation")
    public static String START_PREPARATION;

    @ConfigOption(path = "sky-island.start-preparation-title")
    public static String START_PREPARATION_TITLE;

    @ConfigOption(path = "sky-island.start-preparation-subtitle")
    public static String START_PREPARATION_SUBTITLE;

    @ConfigOption(path = "sky-island.game-start-soon-title")
    public static String GAME_START_SOON_TITLE;

    @ConfigOption(path = "sky-island.game-start-title")
    public static String GAME_START_TITLE;

    @ConfigOption(path = "sky-island.game-start-subtitle")
    public static String GAME_START_SUBTITLE;

    @ConfigOption(path = "sky-island.game-end-title")
    public static String GAME_END_TITLE;

    @ConfigOption(path = "sky-island.game-end-subtitle")
    public static String GAME_END_SUBTITLE;

    @ConfigOption(path = "sky-island.kill-player")
    public static String KILL_PLAYER;

    @ConfigOption(path = "sky-island.kill-player-by-creeper")
    public static String KILL_PLAYER_BY_CREEPER;

    @ConfigOption(path = "sky-island.kill-team-player")
    public static String KILL_TEAM_PLAYER;

    @ConfigOption(path = "sky-island.kill-player-by-void")
    public static String KILL_PLAYER_BY_VOID;

    @ConfigOption(path = "sky-island.player-death")
    public static String PLAYER_DEATH;

    @ConfigOption(path = "sky-island.player-death-by-void")
    public static String PLAYER_DEATH_BY_VOID;

    @ConfigOption(path = "sky-island.player-create-portal")
    public static String PLAYER_CREATE_PORTAL;

    @ConfigOption(path = "sky-island.player-leave")
    public static String PLAYER_LEAVE;

    @ConfigOption(path = "sky-island.boss-bar-shrink-drain")
    public static String BOSS_BAR_SHRINK_DRAIN;

    @ConfigOption(path = "sky-island.boss-bar-drain")
    public static String BOSS_BAR_DRAIN;

    @ConfigOption(path = "sky-island.boss-bar-shrink")
    public static String BOSS_BAR_SHRINK;

    @ConfigOption(path = "sky-island.boss-bar")
    public static String BOSS_BAR;

    @ConfigOption(path = "sky-island.whole-team-was-killed")
    public static String WHOLE_TEAM_WAS_KILLED;

    @ConfigOption(path = "sky-island.board-shrink")
    public static String BOARD_SHRINK;

    @ConfigOption(path = "sky-island.board-shrink-count-down")
    public static String BOARD_SHRINK_COUNT_DOWN;

    @ConfigOption(path = "sky-island.stop-board-shrink")
    public static String STOP_BOARD_SHRINK;

    @ConfigOption(path = "sky-island.happy-ghast-spawned")
    public static String HAPPY_GHAST_SPAWNED;

    @ConfigOption(path = "sky-island.happy-ghast-count-down")
    public static String HAPPY_GHAST_COUNT_DOWN;

    @ConfigOption(path = "sky-island.happy-ghast-spawned-action-bar")
    public static String HAPPY_GHAST_SPAWNED_ACTION_BAR;

    @ConfigOption(path = "sky-island.deduct-food-level")
    public static String DEDUCT_FOOD_LEVEL;

    @ConfigOption(path = "sky-island.health-drain-count-down")
    public static String HEALTH_DRAIN_COUNT_DOWN;

    @ConfigOption(path = "sky-island.out-of-border")
    public static String OUT_OF_BORDER;

    @ConfigOption(path = "sky-island.wrong-team-ghast")
    public static String WRONG_TEAM_GHAST;
}
