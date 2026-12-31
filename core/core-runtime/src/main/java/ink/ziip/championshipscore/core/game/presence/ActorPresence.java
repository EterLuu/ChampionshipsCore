package ink.ziip.championshipscore.core.game.presence;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.Objects;

/**
 * Immutable ownership snapshot. A sidelined competitor always carries the reason, so role and
 * reason cannot disagree. A hold may keep the prior spectator presentation.
 */
public record ActorPresence(
        Role role,
        ArenaSlot<?> area,
        GameRunMode mode,
        GameTypeEnum queuedGame,
        EditorSession<SetupTarget> editor,
        boolean held,
        SidelineReason sideline,
        java.util.UUID heldSchedule) {
    public ActorPresence(
            Role role,
            ArenaSlot<?> area,
            GameRunMode mode,
            GameTypeEnum queuedGame,
            EditorSession<SetupTarget> editor,
            boolean held,
            SidelineReason sideline) {
        this(role, area, mode, queuedGame, editor, held, sideline, null);
    }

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
            new ActorPresence(Role.LOBBY_IDLE, null, null, null, null, false, null);

    public ActorPresence {
        Objects.requireNonNull(role);
        boolean valid =
                switch (role) {
                    case LOBBY_IDLE, DAILY_QUEUED, EDITOR ->
                            area == null && mode == null && !held && sideline == null;
                    case COMPETITOR_ALIVE, COMPETITOR_SPECTATING ->
                            area != null
                                    && !held
                                    && (sideline != null) == (role == Role.COMPETITOR_SPECTATING);
                    case HELD_INTERMISSION -> area != null && held;
                    case EXTERNAL_SPECTATOR -> area != null && sideline == null;
                };
        if (heldSchedule != null && (!held || role != Role.EXTERNAL_SPECTATOR))
            throw new IllegalArgumentException("Only a held viewer can own a schedule");
        if (!valid
                || (role == Role.EDITOR) != (editor != null)
                || (role == Role.DAILY_QUEUED) != (queuedGame != null))
            throw new IllegalArgumentException("Inconsistent presence: " + role);
    }

    public SpectatorRole displayRole() {
        if (external()) return SpectatorRole.GUEST;
        if (sideline != null) return SpectatorRole.valueOf(sideline.name());
        if (held) return SpectatorRole.WAITING;
        return competitor() ? SpectatorRole.PLAYING : SpectatorRole.NONE;
    }

    public boolean competitor() {
        return role == Role.COMPETITOR_ALIVE || role == Role.COMPETITOR_SPECTATING;
    }

    public boolean external() {
        return role == Role.EXTERNAL_SPECTATOR;
    }

    /** Watching rather than playing, as a guest or as a sidelined roster member. */
    public boolean spectating() {
        return external() || sideline != null;
    }

    public ArenaSlot<?> activeMatch() {
        return held ? null : area;
    }

    public ArenaSlot<?> spectatorArea() {
        return spectating() && !(held && external()) ? area : null;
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
