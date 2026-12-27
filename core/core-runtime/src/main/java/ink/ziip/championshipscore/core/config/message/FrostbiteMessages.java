package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the Frostbite domain; persisted by MessageConfig. */
public final class FrostbiteMessages {
    private FrostbiteMessages() {}

    @ConfigOption(path = "games.FrostbiteShowdown.start-preparation")
    public static String FROSTBITE_START_PREPARATION;

    @ConfigOption(path = "games.FrostbiteShowdown.game-start-title")
    public static String FROSTBITE_GAME_START_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.game-start-subtitle")
    public static String FROSTBITE_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.arena")
    public static String FROSTBITE_ARENA;

    @ConfigOption(path = "games.FrostbiteShowdown.frozen-actionbar")
    public static String FROSTBITE_FROZEN_ACTIONBAR;

    @ConfigOption(path = "games.FrostbiteShowdown.status-actionbar")
    public static String FROSTBITE_STATUS_ACTIONBAR;

    @ConfigOption(path = "games.FrostbiteShowdown.kill")
    public static String FROSTBITE_KILL;

    @ConfigOption(path = "games.FrostbiteShowdown.respawn-title")
    public static String FROSTBITE_RESPAWN_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.respawn-subtitle")
    public static String FROSTBITE_RESPAWN_SUBTITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.boss-bar")
    public static String FROSTBITE_BOSS_BAR;

    @ConfigOption(path = "games.FrostbiteShowdown.end-title")
    public static String FROSTBITE_END_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.end-subtitle")
    public static String FROSTBITE_END_SUBTITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.phoenix-consumed")
    public static String FROSTBITE_PHOENIX_CONSUMED;

    @ConfigOption(path = "games.FrostbiteShowdown.campfire-returned")
    public static String FROSTBITE_CAMPFIRE_RETURNED;

    @ConfigOption(path = "games.FrostbiteShowdown.freeze-success")
    public static String FROSTBITE_FREEZE_SUCCESS;

    @ConfigOption(path = "games.FrostbiteShowdown.freeze")
    public static String FROSTBITE_FREEZE;

    @ConfigOption(path = "games.FrostbiteShowdown.frozen")
    public static String FROSTBITE_FROZEN;

    @ConfigOption(path = "games.FrostbiteShowdown.item-presentation.lore")
    public static java.util.List<String> FROSTBITE_ITEM_LORE =
            MessageConfig.defaultStringList("games.FrostbiteShowdown.item-presentation.lore");

    @ConfigOption(path = "games.FrostbiteShowdown.item.avalanche.title")
    public static String FROSTBITE_ITEM_AVALANCHE_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.avalanche.description")
    public static String FROSTBITE_ITEM_AVALANCHE_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.axe.title")
    public static String FROSTBITE_ITEM_AXE_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.axe.description")
    public static String FROSTBITE_ITEM_AXE_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.blaze.title")
    public static String FROSTBITE_ITEM_BLAZE_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.blaze.description")
    public static String FROSTBITE_ITEM_BLAZE_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.bow.title")
    public static String FROSTBITE_ITEM_BOW_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.bow.description")
    public static String FROSTBITE_ITEM_BOW_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.beacon.title")
    public static String FROSTBITE_ITEM_BEACON_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.beacon.description")
    public static String FROSTBITE_ITEM_BEACON_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.explosion.title")
    public static String FROSTBITE_ITEM_EXPLOSION_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.explosion.description")
    public static String FROSTBITE_ITEM_EXPLOSION_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.glow.title")
    public static String FROSTBITE_ITEM_GLOW_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.glow.description")
    public static String FROSTBITE_ITEM_GLOW_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.hot-rod.title")
    public static String FROSTBITE_ITEM_HOT_ROD_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.hot-rod.description")
    public static String FROSTBITE_ITEM_HOT_ROD_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.icicle.title")
    public static String FROSTBITE_ITEM_ICICLE_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.icicle.description")
    public static String FROSTBITE_ITEM_ICICLE_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.invis.title")
    public static String FROSTBITE_ITEM_INVIS_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.invis.description")
    public static String FROSTBITE_ITEM_INVIS_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.mystery.title")
    public static String FROSTBITE_ITEM_MYSTERY_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.mystery.description")
    public static String FROSTBITE_ITEM_MYSTERY_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.phoenix.title")
    public static String FROSTBITE_ITEM_PHOENIX_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.phoenix.description")
    public static String FROSTBITE_ITEM_PHOENIX_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.speed.title")
    public static String FROSTBITE_ITEM_SPEED_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.speed.description")
    public static String FROSTBITE_ITEM_SPEED_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.frost-trap.title")
    public static String FROSTBITE_ITEM_FROST_TRAP_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.frost-trap.description")
    public static String FROSTBITE_ITEM_FROST_TRAP_DESCRIPTION;

    @ConfigOption(path = "games.FrostbiteShowdown.item.whoaball.title")
    public static String FROSTBITE_ITEM_WHOABALL_TITLE;

    @ConfigOption(path = "games.FrostbiteShowdown.item.whoaball.description")
    public static String FROSTBITE_ITEM_WHOABALL_DESCRIPTION;
}
