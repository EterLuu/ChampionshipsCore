package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the BattleBox domain; persisted by MessageConfig. */
public final class BattleBoxMessages {
    private BattleBoxMessages() {}

    @ConfigOption(path = "games.BattleBox.start-preparation")
    public static String BATTLE_BOX_START_PREPARATION;

    @ConfigOption(path = "games.BattleBox.start-preparation-title")
    public static String BATTLE_BOX_START_PREPARATION_TITLE;

    @ConfigOption(path = "games.BattleBox.start-preparation-subtitle")
    public static String BATTLE_BOX_START_PREPARATION_SUBTITLE;

    @ConfigOption(path = "games.BattleBox.game-start-soon-title")
    public static String BATTLE_BOX_GAME_START_SOON_TITLE;

    @ConfigOption(path = "games.BattleBox.game-start-title")
    public static String BATTLE_BOX_GAME_START_TITLE;

    @ConfigOption(path = "games.BattleBox.game-start-subtitle")
    public static String BATTLE_BOX_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.BattleBox.game-end")
    public static String BATTLE_BOX_GAME_END;

    @ConfigOption(path = "games.BattleBox.game-end-title")
    public static String BATTLE_BOX_GAME_END_TITLE;

    @ConfigOption(path = "games.BattleBox.game-end-subtitle")
    public static String BATTLE_BOX_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.BattleBox.win")
    public static String BATTLE_BOX_WIN;

    @ConfigOption(path = "games.BattleBox.draw")
    public static String BATTLE_BOX_DRAW;

    @ConfigOption(path = "games.BattleBox.kill-player")
    public static String BATTLE_BOX_KILL_PLAYER;

    @ConfigOption(path = "games.BattleBox.player-leave")
    public static String BATTLE_BOX_PLAYER_LEAVE;

    @ConfigOption(path = "games.BattleBox.kit-choose")
    public static String BATTLE_BOX_KIT_CHOOSE;

    @ConfigOption(path = "games.BattleBox.kit-already-choose")
    public static String BATTLE_BOX_KIT_ALREADY_CHOOSE;

    @ConfigOption(path = "games.BattleBox.action-bar-count-down")
    public static String BATTLE_BOX_ACTION_BAR_COUNT_DOWN;

    @ConfigOption(path = "games.BattleBox.show-points")
    public static String BATTLE_BOX_SHOW_POINTS;

    @ConfigOption(path = "games.BattleBox.kits.armor")
    public static String BATTLE_BOX_KITS_ARMOR;

    @ConfigOption(path = "games.BattleBox.kits.speed")
    public static String BATTLE_BOX_KITS_SPEED;

    @ConfigOption(path = "games.BattleBox.kits.heal")
    public static String BATTLE_BOX_KITS_HEAL;

    @ConfigOption(path = "games.BattleBox.kits.pull")
    public static String BATTLE_BOX_KITS_PULL;
}
