package ink.ziip.championshipscore.spi.world;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public enum TemplateConsumptionMode {
    /** Share a disposable mount until idle, shutdown or revision change. */
    NON_CONSUMABLE,
    /** Allocate a fresh disposable mount for each session. */
    CONSUMABLE;

    public static boolean isTemplateManaged(GameTypeEnum game) {
        return game != null && game != GameTypeEnum.Bingo && game != GameTypeEnum.MineHunt;
    }

    public static TemplateConsumptionMode defaultFor(GameTypeEnum game) {
        return switch (game) {
            case AceRace,
                    FrostHunter,
                    ParkourWarrior,
                    ParkourTag,
                    LaserBox,
                    LaserShowdown,
                    HotyCodyDusky,
                    SulfurSoccer,
                    CraftingFeast,
                    IAmNotARobot,
                    BattleBox ->
                    NON_CONSUMABLE;
            case SkyWars,
                    SkyBlockle,
                    DragonEggCarnival,
                    Dodgebolt,
                    FrostbiteConquest,
                    FrostbiteShowdown,
                    RiptideRush,
                    TNTRun,
                    BuildMart,
                    TGTTOS ->
                    CONSUMABLE;
            case Bingo, MineHunt ->
                    throw new IllegalArgumentException(game.name() + " owns its dimensions");
        };
    }
}
