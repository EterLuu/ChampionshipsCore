package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.MatchManifest;

import java.util.*;

/** One index for the process. Changes are serialized independently from player and world IO. */
final class WorkerMatchIndex {
    private final LinkedHashMap<UUID, Long> revoked = new LinkedHashMap<>();

    synchronized void revoke(Set<UUID> ids) {
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
        for (var id : ids) {
            revoked.remove(id);
            revoked.put(id, until);
        }
        while (revoked.size() > 4096) revoked.pollFirstEntry();
    }

    synchronized boolean revoked(UUID id) {
        var until = revoked.get(id);
        if (until == null) return false;
        if (until - System.nanoTime() > 0) return true;
        revoked.remove(id);
        return false;
    }

    private final Map<UUID, WorkerMatchSession> matches = new HashMap<>();
    private final Map<UUID, WorkerMatchSession> players = new HashMap<>();
    private final Map<UUID, WorkerMatchSession> worlds = new HashMap<>();
    private final Map<String, MatchManifest> pending = new HashMap<>();

    synchronized WorkerMatchSession player(UUID id) {
        return players.get(id);
    }

    synchronized WorkerMatchSession match(UUID id) {
        return matches.get(id);
    }

    synchronized WorkerMatchSession world(UUID id) {
        return worlds.get(id);
    }

    synchronized boolean reserve(MatchManifest manifest, WorkerMatchSession previous) {
        if (pending.containsKey(manifest.slotId())
                || matches.containsKey(manifest.matchId())
                || pending.values().stream().anyMatch(p -> p.matchId().equals(manifest.matchId())))
            return false;
        for (var member : manifest.participants()) {
            var owner = players.get(member.uuid());
            if (owner != null && owner != previous || reserved(member.uuid())) return false;
        }
        pending.put(manifest.slotId(), manifest);
        return true;
    }

    private boolean reserved(UUID id) {
        return pending.values().stream()
                .flatMap(m -> m.participants().stream())
                .anyMatch(p -> p.uuid().equals(id));
    }

    synchronized void cancel(MatchManifest manifest) {
        pending.remove(manifest.slotId(), manifest);
    }

    synchronized void activate(
            WorkerMatchSession previous, WorkerMatchSession next, Collection<UUID> dimensions) {
        var manifest = next.manifest();
        if (pending.get(manifest.slotId()) != manifest || new HashSet<>(dimensions).size() != 3)
            throw new IllegalStateException("Missing triad reservation");
        for (var id : dimensions) {
            var owner = worlds.get(id);
            if (owner != null && owner != previous)
                throw new IllegalStateException("Dimension occupied");
        }
        if (previous != null) release(previous);
        matches.put(manifest.matchId(), next);
        for (var p : manifest.participants()) players.put(p.uuid(), next);
        for (var id : dimensions) worlds.put(id, next);
        cancel(manifest);
    }

    synchronized void release(WorkerMatchSession session) {
        matches.values().removeIf(s -> s == session);
        players.values().removeIf(s -> s == session);
        worlds.values().removeIf(s -> s == session);
    }

    synchronized boolean takeSeat(UUID id, WorkerMatchSession session) {
        if (reserved(id)) return false;
        var owner = players.putIfAbsent(id, session);
        return owner == null || owner == session;
    }

    synchronized void removeSeat(UUID id, WorkerMatchSession session) {
        players.remove(id, session);
    }
}
