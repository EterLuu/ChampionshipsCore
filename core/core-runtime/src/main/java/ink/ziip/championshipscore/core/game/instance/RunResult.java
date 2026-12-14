package ink.ziip.championshipscore.core.game.instance;

/** A withdrawn slot does not contribute a draw. Other failures invalidate round advancement. */
public enum RunResult {
    FINISHED,
    WITHDRAWN,
    ABORTED,
    FAILED
}
