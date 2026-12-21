package ink.ziip.championshipscore.core.daily.lobby;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.DailySession;

import java.util.UUID;

/**
 * Daily-session lifecycle adapter; the global visibility manager owns and applies the actual
 * policy.
 */
public final class PlayerIsolationService {
    private final RuntimePlugin plugin;

    public PlayerIsolationService(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public void register(DailySession session) {
        for (UUID player : session.players())
            plugin.getVisibilityManager().assignSession(player, session.matchId());
    }

    public void unregister(DailySession session) {
        for (UUID player : session.players())
            plugin.getVisibilityManager().clearSession(player, session.matchId());
    }

    public void attach(UUID player, UUID session) {
        plugin.getVisibilityManager().assignSession(player, session);
    }

    public void detach(UUID player, DailySession session) {
        plugin.getVisibilityManager().clearSession(player, session.matchId());
    }

    public void detach(UUID player) {
        plugin.getVisibilityManager().clearSession(player);
    }

    public boolean sameSession(UUID first, UUID second) {
        return plugin.getVisibilityManager().sameSession(first, second);
    }

    public void clear() {
        plugin.getVisibilityManager().clearAllSessions();
    }
}
