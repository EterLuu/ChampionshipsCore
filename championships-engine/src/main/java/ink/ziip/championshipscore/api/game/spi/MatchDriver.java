package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface MatchDriver {

    /** Local slots have no worker connection. */
    default Remote remoteDriver() {
        return null;
    }

    default boolean isRemoteExecution() {
        return remoteDriver() != null;
    }

    default String stableExecutionKey() {
        return isRemoteExecution() ? remoteDriver().matchId().toString() : "";
    }

    interface Remote {
        UUID matchId();

        boolean reserve(List<ChampionshipTeam> teams, GameRunMode mode);

        void abortFromRemote();

        CompletionStage<Boolean> requestStop(String reason, boolean settle);

        void removeDailyPlayers(Set<UUID> leaving);

        boolean allParticipantsOffline();

        void abortDailyDisconnected();

        CompletionStage<Void> awaitTestResources();
    }
}
