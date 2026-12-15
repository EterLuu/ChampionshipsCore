package ink.ziip.championshipscore.spi.game;

/** Physical allocations inside one match, independent of the number of runtime copies. */
public enum SubArenaPolicy {
    NONE,
    PARTITIONED_GRID,
    TEAM_LANE
}
