package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.spi.game.GameLabels;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

/** Read the current message fields on each request so reloads also update enum labels. */
public final class ConfiguredGameLabels implements GameLabels {
    @Override
    public String name(GameTypeEnum game) {
        return switch (game) {
            case Bingo -> GameMessages.GAME_BINGO;
            case ParkourTag -> GameMessages.GAME_PARKOUR_TAG;
            case BattleBox -> GameMessages.GAME_BATTLE_BOX;
            case TNTRun -> GameMessages.GAME_TNT_RUN;
            case LaserShowdown -> GameMessages.GAME_LASER_SHOWDOWN;
            case SkyWars -> GameMessages.GAME_SKY_WARS;
            case SkyBlockle -> GameMessages.GAME_SKY_BLOCKLE;
            case TGTTOS -> GameMessages.GAME_TGTTOS;
            case DragonEggCarnival -> GameMessages.GAME_DRAGON_EGG_CARNIVAL;
            case ParkourWarrior -> GameMessages.PARKOUR_WARRIOR;
            case HotyCodyDusky -> GameMessages.GAME_HOTY_CODY_DUSKY;
            case BuildMart -> GameMessages.GAME_BUILD_MART;
            case CraftingFeast -> GameMessages.GAME_CRAFTING_FEAST;
            case IAmNotARobot -> GameMessages.GAME_ROBOT;
            case Dodgebolt -> GameMessages.GAME_DODGEBOLT;
            case AceRace -> GameMessages.GAME_ACE_RACE;
            case RiptideRush -> GameMessages.GAME_RIPTIDE_RUSH;
            case FrostbiteFrenzy -> GameMessages.GAME_FROSTBITE;
            case FrostbiteConquest -> GameMessages.GAME_FROSTBITE_CONQUEST;
            case LaserBox -> GameMessages.GAME_LASER_BOX;
            case SulfurSoccer -> GameMessages.GAME_SULFUR_SOCCER;
        };
    }

    @Override
    public String englishName(GameTypeEnum game) {
        return switch (game) {
            case Bingo -> GameMessages.GAME_EN_BINGO;
            case ParkourTag -> GameMessages.GAME_EN_PARKOUR_TAG;
            case BattleBox -> GameMessages.GAME_EN_BATTLE_BOX;
            case TNTRun -> GameMessages.GAME_EN_TNT_RUN;
            case LaserShowdown -> GameMessages.GAME_EN_LASER_SHOWDOWN;
            case SkyWars -> GameMessages.GAME_EN_SKY_WARS;
            case SkyBlockle -> GameMessages.GAME_EN_SKY_BLOCKLE;
            case TGTTOS -> GameMessages.GAME_EN_TGTTOS;
            case DragonEggCarnival -> GameMessages.GAME_EN_DRAGON_EGG_CARNIVAL;
            case ParkourWarrior -> GameMessages.GAME_EN_PARKOUR_WARRIOR;
            case HotyCodyDusky -> GameMessages.GAME_EN_HOTY_CODY_DUSKY;
            case BuildMart -> GameMessages.GAME_EN_BUILD_MART;
            case CraftingFeast -> GameMessages.GAME_EN_CRAFTING_FEAST;
            case IAmNotARobot -> GameMessages.GAME_EN_ROBOT;
            case Dodgebolt -> GameMessages.GAME_EN_DODGEBOLT;
            case AceRace -> GameMessages.GAME_EN_ACE_RACE;
            case RiptideRush -> GameMessages.GAME_EN_RIPTIDE_RUSH;
            case FrostbiteFrenzy -> GameMessages.GAME_EN_FROSTBITE;
            case FrostbiteConquest -> GameMessages.GAME_EN_FROSTBITE_CONQUEST;
            case LaserBox -> GameMessages.GAME_EN_LASER_BOX;
            case SulfurSoccer -> GameMessages.GAME_EN_SULFUR_SOCCER;
        };
    }

    @Override
    public String stage(GameStageEnum stage) {
        return switch (stage) {
            case WAITING -> GameMessages.AREA_STATUS_WAITING;
            case LOADING -> GameMessages.AREA_STATUS_LOADING;
            case PREPARATION -> GameMessages.AREA_STATUS_PREPARATION;
            case COUNTDOWN -> GameMessages.AREA_STATUS_COUNTDOWN;
            case PROGRESS -> GameMessages.AREA_STATUS_PROGRESS;
            case STOPPING -> GameMessages.AREA_STATUS_STOPPING;
            case END -> GameMessages.AREA_STATUS_END;
        };
    }
}
