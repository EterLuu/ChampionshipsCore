package ink.ziip.championshipscore.games.skyisland.mechanics;

/** All sky island point constants, separated from its mechanics and map geometry. */
public record SkyIslandScoring(
        int kill, int survive, int playerEliminationSurvival, int teamEliminationSurvival) {}
