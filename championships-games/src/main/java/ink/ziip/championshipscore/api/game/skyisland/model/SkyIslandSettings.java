package ink.ziip.championshipscore.api.game.skyisland.model;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.api.game.skyisland.mechanics.SkyIslandBoundaryRules;
import ink.ziip.championshipscore.api.game.skyisland.mechanics.SkyIslandRules;
import ink.ziip.championshipscore.api.game.skyisland.mechanics.SkyIslandScoring;

import org.jetbrains.annotations.NotNull;

/** Mechanics and scoring snapshot for one loaded sky island. */
public record SkyIslandSettings(
        int durationSeconds, @NotNull SkyIslandRules rules, @NotNull SkyIslandScoring scoring) {
    public static @NotNull SkyIslandSettings from(@NotNull SkyIslandConfig config) {
        Integer spawn = config.getSpawnHappyGhast();
        if (config.getGame() == GameTypeEnum.SkyWars && spawn != null)
            throw new IllegalArgumentException("SkyWars does not use time.spawn-happy-ghast");
        if (config.getGame() == GameTypeEnum.SkyBlockle
                && (spawn == null || spawn <= 0 || spawn > config.getTimer()))
            throw new IllegalArgumentException(
                    "SkyBlockle requires time.spawn-happy-ghast within the round");
        return new SkyIslandSettings(
                config.getTimer(),
                new SkyIslandRules(
                        config.isGlassCage(),
                        new SkyIslandBoundaryRules(
                                config.getBoundaryDefaultHeight(),
                                config.getBoundaryMiddleHeight(),
                                config.getBoundaryLowestHeight(),
                                config.getBoundaryRadius(),
                                config.getTimer(),
                                config.getShrinkTime()),
                        config.getTimeDisableHealthRegain(),
                        spawn),
                new SkyIslandScoring(
                        config.getKillPoints(),
                        config.getSurvivalPoints(),
                        config.getPlayerEliminationSurvivalPoints(),
                        config.getTeamEliminationSurvivalPoints()));
    }
}
