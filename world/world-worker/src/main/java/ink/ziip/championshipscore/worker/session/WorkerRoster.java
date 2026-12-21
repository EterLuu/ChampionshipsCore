package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Writes are serialized by the session. An equal snapshot is not the same admission. */
public final class WorkerRoster {
    private final Map<UUID, PlayerSnapshot> entries;
    private final Set<UUID> revoked = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> spectatorRevisions = new java.util.HashMap<>();

    public WorkerRoster(List<PlayerSnapshot> players) {
        this(new ConcurrentHashMap<>());
        players.forEach(p -> entries.put(p.uuid(), p));
    }

    public WorkerRoster(Map<UUID, PlayerSnapshot> entries) {
        this.entries = entries;
    }

    public PlayerSnapshot get(UUID id) {
        return entries.get(id);
    }

    public boolean current(PlayerSnapshot p) {
        return p != null && get(p.uuid()) == p;
    }

    List<PlayerSnapshot> snapshot() {
        return List.copyOf(entries.values());
    }

    Set<UUID> ids() {
        return Set.copyOf(entries.keySet());
    }

    /** A revoked test seat may still be in flight from the proxy. Replays never restore it. */
    boolean revoke(Set<UUID> ids) {
        if (!entries.keySet().containsAll(ids)) return false;
        revoked.addAll(ids);
        return true;
    }

    boolean revoked(UUID id) {
        return revoked.contains(id);
    }

    boolean hasPlayers() {
        return entries.values().stream().anyMatch(p -> p.role() == ParticipantRole.PLAYER);
    }

    public List<PlayerSnapshot> members(int teamId) {
        return entries.values().stream()
                .filter(
                        p ->
                                p.role() == ParticipantRole.PLAYER
                                        && Integer.valueOf(teamId).equals(p.teamId()))
                .toList();
    }

    boolean teammates(PlayerSnapshot source, PlayerSnapshot target) {
        return current(source)
                && source.role() == ParticipantRole.PLAYER
                && source.teamId() != null
                && (target == null
                        || current(target)
                                && target.role() == ParticipantRole.PLAYER
                                && source.teamId().equals(target.teamId()));
    }

    /** Preserve the UUID seat, while invalidating all stale gameplay callbacks. */
    public PlayerSnapshot eliminate(UUID id) {
        var previous = get(id);
        if (previous == null || previous.role() != ParticipantRole.PLAYER) return null;
        var next =
                new PlayerSnapshot(
                        id,
                        previous.username(),
                        ParticipantRole.SPECTATOR,
                        null,
                        false,
                        previous.points());
        return entries.replace(id, previous, next) ? next : null;
    }

    public long spectatorRevision(UUID id) {
        return spectatorRevisions.getOrDefault(id, 0L);
    }

    /**
     * Validate and commit under the session lock. A rejected request never advances the revision.
     */
    public boolean changeSpectator(UUID id, long revision, PlayerSnapshot next) {
        if (revision < 1) throw new IllegalArgumentException("Invalid spectator revision");
        if (revision <= spectatorRevision(id)) return false;
        var previous = get(id);
        if (previous != null && previous.role() == ParticipantRole.PLAYER
                || next != null
                        && (next.role() != ParticipantRole.SPECTATOR || !id.equals(next.uuid())))
            throw new IllegalArgumentException("Invalid spectator role change");
        if (next == null) entries.remove(id);
        else if (!next.equals(previous)) entries.put(id, next);
        spectatorRevisions.put(id, revision);
        return true;
    }

    public Set<PlayerSnapshot> remove(Set<UUID> ids, ParticipantRole role) {
        var removed = new java.util.LinkedHashSet<PlayerSnapshot>();
        for (UUID id : ids) {
            var snapshot = get(id);
            if (snapshot != null && snapshot.role() == role && entries.remove(id, snapshot))
                removed.add(snapshot);
        }
        return removed;
    }
}
