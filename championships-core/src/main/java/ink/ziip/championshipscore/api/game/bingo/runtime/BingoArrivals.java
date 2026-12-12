package ink.ziip.championshipscore.api.game.bingo.runtime;

import java.util.*;

/** Round-owned first arrivals and outstanding placements, used on the Core server thread. */
final class BingoArrivals {
    private final Set<UUID> prepared = new HashSet<>();
    private final Map<UUID, Object> pending = new HashMap<>();
    private Runnable countdown;

    void prepare(UUID id, Runnable first, Runnable returning) {
        if (prepared.contains(id)) {
            returning.run();
            return;
        }
        first.run();
        prepared.add(id);
    }

    /** A new placement supersedes only this connection's part of an older group scatter. */
    Runnable placing(List<UUID> players) {
        Object request = new Object();
        players.forEach(id -> pending.put(id, request));
        return () -> {
            players.forEach(id -> pending.remove(id, request));
            startWhenReady();
        };
    }

    boolean pending(UUID id) {
        return pending.containsKey(id);
    }

    void depart(UUID id) {
        pending.remove(id);
        startWhenReady();
    }

    void afterScatter(Runnable start) {
        countdown = start;
        startWhenReady();
    }

    /** A phase deadline and the last placement compete for the same countdown. */
    boolean expire() {
        if (countdown == null) return false;
        cancel();
        return true;
    }

    private void startWhenReady() {
        if (countdown == null || !pending.isEmpty()) return;
        Runnable start = countdown;
        countdown = null;
        start.run();
    }

    void cancel() {
        countdown = null;
        pending.clear();
        prepared.clear();
    }
}
