package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;

/** Transient view of the current roster entry and phase for one event. */
public record WorkerParticipantAccess(
        ParticipantRole role,
        MatchState phase,
        boolean released,
        boolean coreSettlement,
        boolean roundPrepared) {
    public boolean waitingPlayer() {
        return !released
                && role == ParticipantRole.PLAYER
                && coreSettlement
                && phase == MatchState.FINISHED;
    }

    public boolean countdownPlayer() {
        return !released
                && role == ParticipantRole.PLAYER
                && roundPrepared
                && phase == MatchState.COUNTDOWN;
    }

    public boolean owned() {
        // A result is terminal for scoring, but viewers remain attached until the return route.
        return !released && role != null && phase != MatchState.ABORTED;
    }

    public boolean playing() {
        return !released
                && role == ParticipantRole.PLAYER
                && (phase == MatchState.ROUTING
                        || phase == MatchState.COUNTDOWN
                        || phase == MatchState.RUNNING);
    }

    public boolean runningPlayer() {
        return !released && role == ParticipantRole.PLAYER && phase == MatchState.RUNNING;
    }

    public boolean spectator() {
        return role == ParticipantRole.SPECTATOR && owned();
    }

    public boolean protectedParticipant() {
        return owned() && (role == ParticipantRole.SPECTATOR || phase != MatchState.RUNNING);
    }
}
