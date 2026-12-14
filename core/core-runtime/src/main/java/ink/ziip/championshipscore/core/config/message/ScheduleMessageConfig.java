package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.PluginPaths;

import lombok.Getter;

import java.util.List;

@Getter
public class ScheduleMessageConfig extends BaseConfigurationFile {
    private final String fileName = PluginPaths.RELATIVE.scheduleMessageFile().toString();
    private final String resourceName = "schedule-message.yml";

    public ScheduleMessageConfig(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public int getLatestVersion() {
        return 15;
    }

    @ConfigOption(path = "parkour-tag")
    public static List<String> PARKOUR_TAG;

    @ConfigOption(path = "parkour-tag-points")
    public static List<String> PARKOUR_TAG_POINTS;

    @ConfigOption(path = "battle-box")
    public static List<String> BATTLE_BOX;

    @ConfigOption(path = "battle-box-points")
    public static List<String> BATTLE_BOX_POINTS;

    @ConfigOption(path = "laser-box")
    public static List<String> LASER_BOX;

    @ConfigOption(path = "laser-box-points")
    public static List<String> LASER_BOX_POINTS;

    @ConfigOption(path = "tnt-run")
    public static List<String> TNT_RUN;

    @ConfigOption(path = "tnt-run-points")
    public static List<String> TNT_RUN_POINTS;

    @ConfigOption(path = "sky-wars")
    public static List<String> SKY_WARS;

    @ConfigOption(path = "sky-wars-points")
    public static List<String> SKY_WARS_POINTS;

    @ConfigOption(path = "sky-blockle")
    public static List<String> SKY_BLOCKLE;

    @ConfigOption(path = "sky-blockle-points")
    public static List<String> SKY_BLOCKLE_POINTS;

    @ConfigOption(path = "tgttos")
    public static List<String> TGTTOS;

    @ConfigOption(path = "tgttos-points")
    public static List<String> TGTTOS_POINTS;

    @ConfigOption(path = "lasershowdown")
    public static List<String> LASER_SHOWDOWN;

    @ConfigOption(path = "lasershowdown-points")
    public static List<String> LASER_SHOWDOWN_POINTS;

    @ConfigOption(path = "dragon-egg-carnival")
    public static List<String> DRAGON_EGG_CARNIVAL;

    @ConfigOption(path = "dragon-egg-carnival-points")
    public static List<String> DRAGON_EGG_CARNIVAL_POINTS;

    @ConfigOption(path = "dodgebolt", nullable = true)
    public static List<String> DODGEBOLT;

    @ConfigOption(path = "dodgebolt-points", nullable = true)
    public static List<String> DODGEBOLT_POINTS;

    @ConfigOption(path = "sulfur-soccer", nullable = true)
    public static List<String> SULFUR_SOCCER;

    @ConfigOption(path = "sulfur-soccer-points", nullable = true)
    public static List<String> SULFUR_SOCCER_POINTS;

    @ConfigOption(path = "parkour-warrior")
    public static List<String> PARKOUR_WARRIOR;

    @ConfigOption(path = "parkour-warrior-points")
    public static List<String> PARKOUR_WARRIOR_POINTS;

    @ConfigOption(path = "ace-race")
    public static List<String> ACE_RACE;

    @ConfigOption(path = "ace-race-points")
    public static List<String> ACE_RACE_POINTS;

    @ConfigOption(path = "crafting-feast")
    public static List<String> CRAFTING_FEAST;

    @ConfigOption(path = "crafting-feast-points")
    public static List<String> CRAFTING_FEAST_POINTS;

    @ConfigOption(path = "iamnotarobot")
    public static List<String> ROBOT;

    @ConfigOption(path = "iamnotarobot-points")
    public static List<String> ROBOT_POINTS;

    @ConfigOption(path = "build-mart")
    public static List<String> BUILD_MART;

    @ConfigOption(path = "build-mart-points")
    public static List<String> BUILD_MART_POINTS;

    @ConfigOption(path = "hoty-cody-dusky")
    public static List<String> HOTY_CODY_DUSKY;

    @ConfigOption(path = "hoty-cody-dusky-points")
    public static List<String> HOTY_CODY_DUSKY_POINTS;

    @ConfigOption(path = "bingo")
    public static List<String> BINGO;

    @ConfigOption(path = "bingo-points")
    public static List<String> BINGO_POINTS;

    @ConfigOption(path = "next-round-soon")
    public static List<String> NEXT_ROUND_SOON;

    @ConfigOption(path = "riptide-rush")
    public static List<String> RIPTIDE_RUSH;

    @ConfigOption(path = "frostbite-conquest")
    public static List<String> CONQUEST;

    @ConfigOption(path = "frostbite-conquest-points")
    public static List<String> CONQUEST_POINTS;

    @ConfigOption(path = "frostbite-showdown")
    public static List<String> FROSTBITE;

    @ConfigOption(path = "frostbite-showdown-points")
    public static List<String> FROSTBITE_POINTS;

    @ConfigOption(path = "riptide-rush-points")
    public static List<String> RIPTIDE_RUSH_POINTS;
}
