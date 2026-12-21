package ink.ziip.championshipscore.spi.game.world;

import java.util.concurrent.CompletionStage;

/**
 * Pluggable world game execution boundary. Commands and formal schedules use this same surface so
 * the execution location does not leak into their lifecycle code.
 */
public interface WorldExecutionGateway<T> {
    WorldExecutionMode mode();

    /** Cheap, non-mutating readiness check used before a formal-event countdown is committed. */
    boolean canStart(WorldStartRequest<T> request);

    /** Completes true only after the implementation has durably accepted the run. */
    CompletionStage<Boolean> start(WorldStartRequest<T> request);
}
