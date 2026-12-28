package ink.ziip.championshipscore.core.game.presence;

import ink.ziip.championshipscore.core.game.presence.ActorPresence.Role;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

/**
 * Sole UUID index for current roles. Transitions publish whole snapshots under one lock. No Bukkit
 * calls, listener callbacks or presentation work run under that lock.
 */
public final class ActorPresenceRegistry {
    private final Map<UUID, ActorPresence> actors = new HashMap<>();

    public synchronized ActorPresence presenceOf(UUID id) {
        return actors.getOrDefault(id, ActorPresence.IDLE);
    }

    public boolean isAliveCompetitor(UUID id) {
        return presenceOf(id).role() == Role.COMPETITOR_ALIVE;
    }

    public boolean isSpectating(UUID id) {
        return presenceOf(id).spectating();
    }

    /** Vanilla spectator mode is checked separately on the owning server thread. */
    public boolean isExcludedFromGameplay(UUID id) {
        var actor = presenceOf(id);
        return actor.spectating() || actor.held();
    }

    public boolean isOccupied(UUID id) {
        return presenceOf(id).role() != Role.LOBBY_IDLE;
    }

    public ArenaSlot<?> activeMatchOf(UUID id) {
        return presenceOf(id).activeMatch();
    }

    public synchronized boolean enterEditor(UUID id, EditorSession<SetupTarget> session) {
        if (isOccupied(id)) return false;
        actors.put(id, new ActorPresence(Role.EDITOR, null, null, null, session, false, null));
        return true;
    }

    public synchronized void exitEditor(UUID id, EditorSession<SetupTarget> session) {
        if (session != null && presenceOf(id).editor() == session) actors.remove(id);
    }

    public synchronized boolean queue(Collection<UUID> ids, GameTypeEnum game) {
        for (UUID id : ids)
            if (isOccupied(id) && presenceOf(id).role() != Role.DAILY_QUEUED) return false;
        var next = new ActorPresence(Role.DAILY_QUEUED, null, null, game, null, false, null);
        for (UUID id : ids) actors.put(id, next);
        return true;
    }

    public synchronized void leaveQueue(UUID id, GameTypeEnum game) {
        if (game != null && presenceOf(id).queuedGame() == game) actors.remove(id);
    }

    public synchronized Set<UUID> queuedPlayers() {
        var ids = new HashSet<UUID>();
        actors.forEach(
                (id, p) -> {
                    if (p.queuedGame() != null) ids.add(id);
                });
        return ids;
    }

    public synchronized boolean watchBye(UUID id, ArenaSlot<?> target) {
        var old = presenceOf(id);
        if (!target.isEventRun()
                || target.isDisposed()
                || (old.role() != Role.LOBBY_IDLE
                        && !(old.role() == Role.HELD_INTERMISSION
                                && old.mode() == target.getRunMode()
                                && old.area().getGameTypeEnum() == target.getGameTypeEnum())))
            return false;
        actors.put(
                id,
                new ActorPresence(
                        Role.EXTERNAL_SPECTATOR,
                        target,
                        target.getRunMode(),
                        null,
                        null,
                        true,
                        null));
        return true;
    }

    public synchronized boolean watch(UUID id, ArenaSlot<?> target) {
        if (target.isDisposed()) return false;
        var current = presenceOf(id);
        if (isOccupied(id) && !current.external()) return false;
        actors.put(
                id,
                new ActorPresence(
                        Role.EXTERNAL_SPECTATOR,
                        target,
                        target.getRunMode(),
                        null,
                        null,
                        false,
                        null));
        return true;
    }

    public synchronized Map<UUID, ActorPresence> viewers() {
        var result = new LinkedHashMap<UUID, ActorPresence>();
        actors.forEach(
                (id, p) -> {
                    if (p.external()) result.put(id, p);
                });
        return result;
    }

    public synchronized boolean holdViewer(UUID id, ActorPresence expected) {
        if (!expected.external() || expected.held() || actors.get(id) != expected) return false;
        actors.put(
                id,
                new ActorPresence(
                        Role.EXTERNAL_SPECTATOR,
                        expected.area(),
                        expected.mode(),
                        null,
                        null,
                        true,
                        null,
                        expected.area().isRemoteExecution()
                                ? expected.area().getExecutionContext().ownerSessionId()
                                : null));
        return true;
    }

    public synchronized boolean leaveViewer(UUID id, ActorPresence expected) {
        if (expected == null || !expected.external() || actors.get(id) != expected) return false;
        actors.remove(id);
        return true;
    }

    public boolean unavailable(UUID id, GameTypeEnum game, GameRunMode mode, boolean introduction) {
        var p = presenceOf(id);
        return switch (p.role()) {
            case LOBBY_IDLE, EXTERNAL_SPECTATOR -> false;
            case DAILY_QUEUED -> mode != GameRunMode.DAILY || p.queuedGame() != game;
            case HELD_INTERMISSION ->
                    introduction
                            || p.mode() != mode
                            || (mode != GameRunMode.EVENT && mode != GameRunMode.TEST_EVENT)
                            || p.area().getGameTypeEnum() != game;
            default -> true;
        };
    }

    /** The caller has already detached any external viewers. Rollback restores the exact holds. */
    public synchronized Map<UUID, ActorPresence> claim(
            ArenaSlot<?> area, Collection<UUID> ids, boolean introduction) {
        if (area.isDisposed()) throw new IllegalStateException("Cannot claim a disposed match");
        var mode = area.getRunMode();
        var game = area.getGameTypeEnum();
        var previous = new HashMap<UUID, ActorPresence>();
        for (UUID id : ids) {
            var p = presenceOf(id);
            if (p.external() || unavailable(id, game, mode, introduction))
                throw new IllegalStateException("Player already reserved: " + id);
            if (p != ActorPresence.IDLE) previous.put(id, p);
        }
        for (UUID id : ids) {
            var p = presenceOf(id);
            actors.put(id, participant(area, mode, false, p.sideline()));
        }
        return Map.copyOf(previous);
    }

    private static ActorPresence participant(
            ArenaSlot<?> area, GameRunMode mode, boolean held, SidelineReason sideline) {
        return new ActorPresence(
                held
                        ? Role.HELD_INTERMISSION
                        : sideline != null ? Role.COMPETITOR_SPECTATING : Role.COMPETITOR_ALIVE,
                area,
                mode,
                null,
                null,
                held,
                sideline);
    }

    /** A later reason replaces an earlier one without leaving the sideline. */
    public boolean sideline(UUID id, ArenaSlot<?> area, SidelineReason reason) {
        return setSideline(id, area, Objects.requireNonNull(reason));
    }

    public boolean returnToField(UUID id, ArenaSlot<?> area) {
        return setSideline(id, area, null);
    }

    private synchronized boolean setSideline(UUID id, ArenaSlot<?> area, SidelineReason reason) {
        var p = presenceOf(id);
        if (p.area() != area || (!p.competitor() && p.role() != Role.HELD_INTERMISSION))
            return false;
        if (p.sideline() != reason) actors.put(id, participant(area, p.mode(), p.held(), reason));
        return true;
    }

    public synchronized Set<UUID> release(
            ArenaSlot<?> area,
            Collection<UUID> ids,
            boolean nextRound,
            Map<UUID, ActorPresence> rollback) {
        var released = new LinkedHashSet<UUID>();
        for (UUID id : ids) {
            var p = presenceOf(id);
            if (!p.competitor() || p.area() != area) continue;
            released.add(id);
            // The settled round's outcome is over. Whoever watched it now waits for the next one.
            if (nextRound)
                actors.put(
                        id,
                        participant(
                                area,
                                p.mode(),
                                true,
                                p.sideline() == null ? null : SidelineReason.WAITING));
            else if (rollback.containsKey(id)) actors.put(id, rollback.get(id));
            else actors.remove(id);
        }
        return released;
    }

    public synchronized Map<UUID, ArenaSlot<?>> endEvent(GameTypeEnum game) {
        var released = new LinkedHashMap<UUID, ArenaSlot<?>>();
        actors.entrySet()
                .removeIf(
                        entry -> {
                            var p = entry.getValue();
                            if (p.role() != Role.HELD_INTERMISSION
                                    || p.mode() != GameRunMode.EVENT
                                    || p.area().getGameTypeEnum() != game) return false;
                            released.put(entry.getKey(), p.area());
                            return true;
                        });
        return released;
    }

    public synchronized void dispose(ArenaSlot<?> area) {
        actors.values().removeIf(p -> p.area() == area && area != null);
    }

    public synchronized void clearMatches() {
        actors.values().removeIf(p -> p.area() != null);
    }

    public synchronized void clear() {
        actors.clear();
    }
}
