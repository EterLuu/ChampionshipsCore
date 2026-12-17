package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the Game domain; persisted by MessageConfig. */
public final class GameMessages {
    private GameMessages() {}

    @ConfigOption(path = "games.common.stop.instance")
    public static String GAME_STOP_INSTANCE;

    @ConfigOption(path = "games.common.stop.unknown-game")
    public static String GAME_STOP_UNKNOWN_GAME;

    @ConfigOption(path = "games.common.stop.instance-missing")
    public static String GAME_STOP_INSTANCE_MISSING;

    @ConfigOption(path = "games.common.stop.instance-ambiguous")
    public static String GAME_STOP_INSTANCE_AMBIGUOUS;

    @ConfigOption(path = "games.common.stop.exception")
    public static String GAME_STOP_EXCEPTION;

    @ConfigOption(path = "games.common.stop.settled")
    public static String GAME_STOP_SETTLED;

    @ConfigOption(path = "games.common.stop.aborted")
    public static String GAME_STOP_ABORTED;

    @ConfigOption(path = "games.common.stop.not-active")
    public static String GAME_STOP_NOT_ACTIVE;

    @ConfigOption(path = "games.common.stop.replaced")
    public static String GAME_STOP_REPLACED;

    @ConfigOption(path = "games.common.stop.failed")
    public static String GAME_STOP_FAILED;

    @ConfigOption(path = "server.area-status.waiting")
    public static String AREA_STATUS_WAITING;

    @ConfigOption(path = "server.area-status.loading")
    public static String AREA_STATUS_LOADING;

    @ConfigOption(path = "server.area-status.preparation")
    public static String AREA_STATUS_PREPARATION;

    @ConfigOption(path = "server.area-status.countdown")
    public static String AREA_STATUS_COUNTDOWN;

    @ConfigOption(path = "server.area-status.progress")
    public static String AREA_STATUS_PROGRESS;

    @ConfigOption(path = "server.area-status.stopping")
    public static String AREA_STATUS_STOPPING;

    @ConfigOption(path = "server.area-status.end")
    public static String AREA_STATUS_END;

    @ConfigOption(path = "spectator.is-player")
    public static String SPECTATOR_IS_PLAYER;

    @ConfigOption(path = "spectator.leaving-area")
    public static String SPECTATOR_LEAVING_AREA;

    @ConfigOption(path = "spectator.cant-leaving-area")
    public static String SPECTATOR_CANT_LEAVING_AREA;

    @ConfigOption(path = "spectator.join-area")
    public static String SPECTATOR_JOIN_AREA;

    @ConfigOption(path = "spectator.cant-join-area")
    public static String SPECTATOR_CANT_JOIN_AREA;

    @ConfigOption(path = "games.common.board-bar")
    public static String GAME_BOARD_BAR;

    @ConfigOption(path = "games.common.board-row")
    public static String GAME_BOARD_RWO;

    @ConfigOption(path = "games.common.preparation-count-down")
    public static String GAME_PREPARATION_COUNT_DOWN;

    @ConfigOption(path = "games.common.introduction-title")
    public static String GAME_INTRODUCTION_TITLE;

    @ConfigOption(path = "games.common.introduction-subtitle", nullable = true)
    public static String GAME_INTRODUCTION_SUBTITLE;

    @ConfigOption(path = "games.common.introduction-section-header", nullable = true)
    public static String GAME_INTRODUCTION_SECTION_HEADER;

    @ConfigOption(path = "games.common.introduction-section-line", nullable = true)
    public static String GAME_INTRODUCTION_SECTION_LINE;

    @ConfigOption(path = "games.common.round-preparation-action-bar")
    public static String GAME_ROUND_PREPARATION_ACTION_BAR;

    @ConfigOption(path = "games.common.start-count-down-title")
    public static String GAME_START_COUNT_DOWN_TITLE;

    @ConfigOption(path = "games.common.start-count-down-subtitle")
    public static String GAME_START_COUNT_DOWN_SUBTITLE;

    @ConfigOption(path = "games.common.start-action-bar")
    public static String GAME_START_ACTION_BAR;

    @ConfigOption(path = "games.common.start-title")
    public static String GAME_START_TITLE;

    @ConfigOption(path = "games.common.start-subtitle", nullable = true)
    public static String GAME_START_SUBTITLE;

    @ConfigOption(path = "games.common.end-action-bar")
    public static String GAME_END_ACTION_BAR;

    @ConfigOption(path = "games.common.round-end-title")
    public static String GAME_ROUND_END_TITLE;

    @ConfigOption(path = "games.common.round-complete-title")
    public static String GAME_ROUND_COMPLETE_TITLE;

    @ConfigOption(path = "games.common.round-complete-subtitle", nullable = true)
    public static String GAME_ROUND_COMPLETE_SUBTITLE;

    @ConfigOption(path = "games.common.round-end-subtitle")
    public static String GAME_ROUND_END_SUBTITLE;

    @ConfigOption(path = "spectator.display.remote")
    public static String SPECTATOR_DISPLAY_REMOTE;

    @ConfigOption(path = "spectator.display.copy")
    public static String SPECTATOR_DISPLAY_COPY;

    @ConfigOption(path = "spectator.display.instance")
    public static String SPECTATOR_DISPLAY_INSTANCE;

    @ConfigOption(path = "spectator.game-disabled")
    public static String SPECTATOR_GAME_DISABLED;

    @ConfigOption(path = "spectator.instance-missing")
    public static String SPECTATOR_INSTANCE_MISSING;

    @ConfigOption(path = "spectator.area-unavailable")
    public static String SPECTATOR_AREA_UNAVAILABLE;
}
