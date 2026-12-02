package ink.ziip.championshipscore.api.game.start;

import ink.ziip.championshipscore.api.game.craftingfeast.runtime.CraftingFeastArea;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteArea;
import ink.ziip.championshipscore.api.game.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.api.game.iamnotarobot.runtime.RobotArea;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.tntrun.runtime.TNTRunTeamArea;

/**
 * Counts the physical arenas owned by one round; replicas are selected by their manager instead.
 */
public final class SubArenaSupport {
    private SubArenaSupport() {}

    public static int count(BaseGameInstance instance) {
        if (instance instanceof TNTRunTeamArea tnt)
            return tnt.getGameConfig().getPlayerSpawnPoints().size();
        if (instance instanceof LaserShowdownTeamArea lasershowdown)
            return lasershowdown.getArenaCount();
        if (instance instanceof RobotArea robot) return robot.getGameConfig().getLanes();
        if (instance instanceof CraftingFeastArea feast)
            return feast.getGameConfig().getRestaurants();
        if (instance instanceof FrostbiteArea) return 4;
        if (instance instanceof HotyCodyDuskyTeamArea hoty) return hoty.getGameConfig().getCopies();
        return 1;
    }
}
