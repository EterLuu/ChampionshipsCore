package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the LaserBox domain; persisted by MessageConfig. */
public final class LaserBoxMessages {
    private LaserBoxMessages() {}

    @ConfigOption(path = "games.LaserBox.start-preparation")
    public static String LASER_BOX_START_PREPARATION;

    @ConfigOption(path = "games.LaserBox.game-start-title")
    public static String LASER_BOX_GAME_START_TITLE;

    @ConfigOption(path = "games.LaserBox.game-start-subtitle")
    public static String LASER_BOX_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.LaserBox.boss-bar")
    public static String LASER_BOX_BOSS_BAR;

    @ConfigOption(path = "games.LaserBox.hit")
    public static String LASER_BOX_HIT;

    @ConfigOption(path = "games.LaserBox.special-attack-name")
    public static String LASER_BOX_SPECIAL_ATTACK_NAME;

    @ConfigOption(path = "games.LaserBox.headshot", nullable = true)
    public static String LASER_BOX_HEADSHOT;

    @ConfigOption(path = "games.LaserBox.respawn-title")
    public static String LASER_BOX_RESPAWN_TITLE;

    @ConfigOption(path = "games.LaserBox.respawn-subtitle")
    public static String LASER_BOX_RESPAWN_SUBTITLE;

    @ConfigOption(path = "games.LaserBox.winner")
    public static String LASER_BOX_WINNER;

    @ConfigOption(path = "games.LaserBox.draw")
    public static String LASER_BOX_DRAW;

    @ConfigOption(path = "games.LaserBox.end-title")
    public static String LASER_BOX_END_TITLE;

    @ConfigOption(path = "games.LaserBox.end-subtitle")
    public static String LASER_BOX_END_SUBTITLE;

    @ConfigOption(path = "games.LaserBox.item-shield")
    public static String LASER_BOX_ITEM_SHIELD;

    @ConfigOption(path = "games.LaserBox.item-grenade")
    public static String LASER_BOX_ITEM_GRENADE;

    @ConfigOption(path = "games.LaserBox.item-strike")
    public static String LASER_BOX_ITEM_STRIKE;

    @ConfigOption(path = "games.LaserBox.item-reveal")
    public static String LASER_BOX_ITEM_REVEAL;

    @ConfigOption(path = "games.LaserBox.gun-selection-title", nullable = true)
    public static String LASER_BOX_GUN_SELECTION_TITLE;

    @ConfigOption(path = "games.LaserBox.gun-selection-subtitle", nullable = true)
    public static String LASER_BOX_GUN_SELECTION_SUBTITLE;

    @ConfigOption(path = "games.LaserBox.gun-selection-chosen", nullable = true)
    public static String LASER_BOX_GUN_SELECTION_CHOSEN;

    @ConfigOption(path = "games.LaserBox.ammo", nullable = true)
    public static String LASER_BOX_AMMO;

    @ConfigOption(path = "games.LaserBox.reload", nullable = true)
    public static String LASER_BOX_RELOAD;

    @ConfigOption(path = "games.LaserBox.reload-complete", nullable = true)
    public static String LASER_BOX_RELOAD_COMPLETE;

    @ConfigOption(path = "games.LaserBox.ammo-item", nullable = true)
    public static String LASER_BOX_AMMO_ITEM;

    @ConfigOption(path = "games.LaserBox.gun-magazine", nullable = true)
    public static String LASER_BOX_GUN_MAGAZINE;

    @ConfigOption(path = "games.LaserBox.gun-fire-rate", nullable = true)
    public static String LASER_BOX_GUN_FIRE_RATE;

    @ConfigOption(path = "games.LaserBox.gun-selected", nullable = true)
    public static String LASER_BOX_GUN_SELECTED;

    @ConfigOption(path = "games.LaserBox.guns.sniper.name", nullable = true)
    public static String LASER_BOX_GUN_SNIPER_NAME;

    @ConfigOption(path = "games.LaserBox.guns.sniper.description", nullable = true)
    public static String LASER_BOX_GUN_SNIPER_DESCRIPTION;

    @ConfigOption(path = "games.LaserBox.guns.rifle.name", nullable = true)
    public static String LASER_BOX_GUN_RIFLE_NAME;

    @ConfigOption(path = "games.LaserBox.guns.rifle.description", nullable = true)
    public static String LASER_BOX_GUN_RIFLE_DESCRIPTION;

    @ConfigOption(path = "games.LaserBox.guns.smg.name", nullable = true)
    public static String LASER_BOX_GUN_SMG_NAME;

    @ConfigOption(path = "games.LaserBox.guns.smg.description", nullable = true)
    public static String LASER_BOX_GUN_SMG_DESCRIPTION;

    @ConfigOption(path = "games.LaserBox.guns.machine.name", nullable = true)
    public static String LASER_BOX_GUN_MACHINE_NAME;

    @ConfigOption(path = "games.LaserBox.guns.machine.description", nullable = true)
    public static String LASER_BOX_GUN_MACHINE_DESCRIPTION;

    @ConfigOption(path = "games.LaserBox.guns.shotgun.name", nullable = true)
    public static String LASER_BOX_GUN_SHOTGUN_NAME;

    @ConfigOption(path = "games.LaserBox.guns.shotgun.description", nullable = true)
    public static String LASER_BOX_GUN_SHOTGUN_DESCRIPTION;
}
