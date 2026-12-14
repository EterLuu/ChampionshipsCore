package ink.ziip.championshipscore.games.skyisland.mechanics;

import org.jetbrains.annotations.Nullable;

/** Mechanics that may vary independently of the physical sky island map. */
public record SkyIslandRules(
        boolean glassCage,
        SkyIslandBoundaryRules boundary,
        int disableHealthRegainAtRemainingSeconds,
        @Nullable Integer spawnHappyGhastAtRemainingSeconds) {}
