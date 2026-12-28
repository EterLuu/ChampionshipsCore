package ink.ziip.championshipscore.core.game.presence;

/**
 * Why a roster member is off the field. The role alone decides what they may do. Games keep their
 * own clocks and ledgers and state the reason when they sideline a player.
 */
public enum SidelineReason {
    /** Returns to this round when the game's respawn clock allows it. */
    RESPAWNING,
    /** Out of this round, by play or by leaving. */
    ELIMINATED,
    /** Completed the course. */
    FINISHED,
    /** Neither out nor done: the match has settled, or play has not reached them. */
    WAITING
}
