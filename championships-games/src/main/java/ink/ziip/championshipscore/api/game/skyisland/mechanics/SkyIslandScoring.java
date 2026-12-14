package ink.ziip.championshipscore.api.game.skyisland.mechanics;

/** All sky island point constants, separated from its mechanics and map geometry. */
public record SkyIslandScoring(
        int kill, int survive, int playerEliminationSurvival, int teamEliminationSurvival) {}
