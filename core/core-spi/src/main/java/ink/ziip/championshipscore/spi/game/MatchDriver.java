package ink.ziip.championshipscore.spi.game;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface MatchDriver<T> {

    /** Local slots have no worker connection. */
    default Remote<T> remoteDriver() {
        return null;
    }

    default boolean isRemoteExecution() {
        return remoteDriver() != null;
    }

    default String stableExecutionKey() {
        return isRemoteExecution() ? remoteDriver().matchId().toString() : "";
    }

    interface Remote<T> {
        UUID matchId();

        boolean reserve(List<T> teams, GameRunMode mode);

        void abortFromRemote();

        CompletionStage<Boolean> requestStop(String reason, boolean settle);

        void removeDailyPlayers(Set<UUID> leaving);

        boolean allParticipantsOffline();

        void abortDailyDisconnected();

        CompletionStage<Void> awaitTestResources();
    }
}
