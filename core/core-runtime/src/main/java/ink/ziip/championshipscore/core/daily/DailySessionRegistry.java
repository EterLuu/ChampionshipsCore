package ink.ziip.championshipscore.core.daily;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import java.util.*;

/** Publishes both indexes together. An acquired session is also the token needed for cleanup. */
public final class DailySessionRegistry {
    private final Map<ArenaSlot<?>, DailySession> byInstance = new IdentityHashMap<>();
    private final Map<UUID, DailySession> byPlayer = new HashMap<>();

    synchronized DailySession get(UUID player) {
        return byPlayer.get(player);
    }

    synchronized DailySession get(ArenaSlot<?> instance) {
        return byInstance.get(instance);
    }

    synchronized Set<UUID> players() {
        return Set.copyOf(byPlayer.keySet());
    }

    synchronized List<DailySession> active() {
        return List.copyOf(byInstance.values());
    }

    public synchronized boolean register(DailySession session) {
        var players = session.players();
        if (byInstance.containsKey(session.instance())
                || players.isEmpty()
                || players.stream().anyMatch(byPlayer::containsKey)) return false;
        byInstance.put(session.instance(), session);
        for (UUID player : players) byPlayer.put(player, session);
        return true;
    }

    synchronized boolean detach(DailySession session, Set<UUID> players) {
        if (players.isEmpty()
                || byInstance.get(session.instance()) != session
                || players.stream().anyMatch(player -> byPlayer.get(player) != session))
            return false;
        session.removePlayers(players);
        for (UUID player : players) byPlayer.remove(player, session);
        return true;
    }

    public synchronized boolean release(DailySession session) {
        if (!byInstance.remove(session.instance(), session)) return false;
        for (UUID player : session.players()) byPlayer.remove(player, session);
        return true;
    }
}
