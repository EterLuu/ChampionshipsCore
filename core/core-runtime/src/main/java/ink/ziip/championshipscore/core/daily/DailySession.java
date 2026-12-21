package ink.ziip.championshipscore.core.daily;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.daily.stats.DailyMatchProgress;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Match ownership whose active roster may shrink when a player or Party chooses to leave. */
public final class DailySession {
    private final UUID matchId;
    private final GameTypeEnum game;
    private final String map;
    private final ArenaSlot<?> instance;
    private final List<ChampionshipTeam> teams;
    private final Set<UUID> players = ConcurrentHashMap.newKeySet();
    private final long startedAtMillis;
    private final Map<UUID, Long> disconnected = new ConcurrentHashMap<>();
    private long allOfflineSince = -1;
    private boolean settling;
    private final DailyMatchProgress progress = new DailyMatchProgress();

    public DailyMatchProgress progress() {
        return progress;
    }

    public boolean playing(UUID id) {
        return !settling && players.contains(id);
    }

    public DailySession(
            @NotNull UUID matchId,
            @NotNull GameTypeEnum game,
            @NotNull String map,
            @NotNull ArenaSlot<?> instance,
            @NotNull List<ChampionshipTeam> teams,
            @NotNull Set<UUID> players,
            long startedAtMillis) {
        this.matchId = matchId;
        this.game = game;
        this.map = map;
        this.instance = instance;
        this.teams = List.copyOf(teams);
        this.players.addAll(players);
        this.startedAtMillis = startedAtMillis;
    }

    public UUID matchId() {
        return matchId;
    }

    public GameTypeEnum game() {
        return game;
    }

    public String map() {
        return map;
    }

    public ArenaSlot<?> instance() {
        return instance;
    }

    public List<ChampionshipTeam> teams() {
        return teams;
    }

    public Set<UUID> players() {
        return Set.copyOf(players);
    }

    public long startedAtMillis() {
        return startedAtMillis;
    }

    public boolean startSettlement() {
        if (settling) return false;
        settling = true;
        return true;
    }

    public boolean settling() {
        return settling;
    }

    void disconnect(UUID player, long now) {
        if (players.contains(player)) disconnected.putIfAbsent(player, now);
    }

    void reconnect(UUID player) {
        disconnected.remove(player);
        allOfflineSince = -1;
    }

    /** An uninterrupted whole-party absence uses its own grace period, including remote matches. */
    boolean abandoned(boolean allOffline, long now) {
        if (!allOffline) allOfflineSince = -1;
        else if (allOfflineSince < 0) allOfflineSince = now;
        return allOffline && now - allOfflineSince >= DailyManager.DISCONNECT_GRACE_MILLIS;
    }

    Set<UUID> expired(Set<UUID> offline, long now) {
        disconnected.keySet().retainAll(offline);
        Set<UUID> expired = new LinkedHashSet<>();
        for (UUID player : offline) {
            if (!players.contains(player)) continue;
            long since = disconnected.computeIfAbsent(player, ignored -> now);
            if (now - since >= DailyManager.DISCONNECT_GRACE_MILLIS) expired.add(player);
        }
        return expired;
    }

    public void removePlayers(Set<UUID> removed) {
        players.removeAll(removed);
        progress.remove(removed);
        disconnected.keySet().removeAll(removed);
        allOfflineSince = -1;
    }

    public boolean isEmpty() {
        return players.isEmpty();
    }
}
