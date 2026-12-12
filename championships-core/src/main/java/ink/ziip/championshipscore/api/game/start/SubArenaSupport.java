package ink.ziip.championshipscore.api.game.start;

import ink.ziip.championshipscore.api.game.craftingfeast.runtime.CraftingFeastArea;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteArea;
import ink.ziip.championshipscore.api.game.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.api.game.iamnotarobot.runtime.RobotArea;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.tntrun.runtime.TNTRunTeamArea;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import java.util.List;

/**
 * Counts the physical arenas owned by one round; replicas are selected by their manager instead.
 */
public final class SubArenaSupport {
    private SubArenaSupport() {}

    /** Use the same physical slots for command preflight and actual admission, including DAILY. */
    public static void validate(BaseGameInstance instance, List<Integer> selected, int teams) {
        if (instance instanceof LaserShowdownTeamArea laser) laser.requireSpawns(selected);
        if (selected.size() >= teams) return;
        String key =
                switch (instance.getGameTypeEnum()) {
                    case IAmNotARobot -> "robot.capacity";
                    case CraftingFeast -> "crafting-feast.capacity";
                    default -> null;
                };
        if (key != null)
            throw new IllegalArgumentException(MessageConfig.codeText(key, teams, selected.size()));
    }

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
