package ink.ziip.championshipscore.api.game.presence;

import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.Objects;

/** Immutable ownership snapshot. A hold may keep the prior spectator presentation. */
public record ActorPresence(
        Role role,
        BaseGameInstance area,
        GameRunMode mode,
        GameTypeEnum queuedGame,
        PrepareSession editor,
        boolean held,
        boolean spectating) {
    public enum Role {
        LOBBY_IDLE,
        DAILY_QUEUED,
        EDITOR,
        HELD_INTERMISSION,
        COMPETITOR_ALIVE,
        COMPETITOR_SPECTATING,
        EXTERNAL_SPECTATOR
    }

    static final ActorPresence IDLE =
            new ActorPresence(Role.LOBBY_IDLE, null, null, null, null, false, false);

    public ActorPresence {
        Objects.requireNonNull(role);
        boolean valid =
                switch (role) {
                    case LOBBY_IDLE, DAILY_QUEUED, EDITOR ->
                            area == null && mode == null && !held && !spectating;
                    case COMPETITOR_ALIVE, COMPETITOR_SPECTATING ->
                            area != null
                                    && !held
                                    && spectating == (role == Role.COMPETITOR_SPECTATING);
                    case HELD_INTERMISSION -> area != null && held;
                    case EXTERNAL_SPECTATOR -> area != null && spectating;
                };
        if (!valid
                || (role == Role.EDITOR) != (editor != null)
                || (role == Role.DAILY_QUEUED) != (queuedGame != null))
            throw new IllegalArgumentException("Inconsistent presence: " + role);
    }

    public boolean competitor() {
        return role == Role.COMPETITOR_ALIVE || role == Role.COMPETITOR_SPECTATING;
    }

    public boolean external() {
        return role == Role.EXTERNAL_SPECTATOR;
    }

    public BaseGameInstance activeMatch() {
        return held ? null : area;
    }

    public BaseGameInstance spectatorArea() {
        return spectating && !(held && external()) ? area : null;
    }

    /**
     * Competitors keep their roster slots across reconnects. Queues and editors clean up in their
     * own quit hooks.
     */
    public boolean leaveOnDisconnect() {
        return external()
                && !held
                && !area.keepSpectatorAcrossReconnect()
                && !area.isPostGamePending();
    }
}
