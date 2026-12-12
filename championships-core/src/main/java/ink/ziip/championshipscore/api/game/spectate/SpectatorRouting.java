package ink.ziip.championshipscore.api.game.spectate;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * External viewers have one assignment, including while they wait for the next round. Match
 * participants retain their roster slot and use SpectatorManager's presentation session. Only
 * server-thread callbacks change assignments. Packet readers may query them concurrently.
 */
public final class SpectatorRouting {
    private final ChampionshipsCore plugin;
    private final GameManager games;
    private final SpectatorManager spectators;
    private final Map<UUID, Assignment> assignments = new ConcurrentHashMap<>();
    private BaseGameInstance focus;

    record Assignment(BaseGameInstance area, GameRunMode mode, boolean held) {}

    SpectatorRouting(ChampionshipsCore plugin, GameManager games, SpectatorManager spectators) {
        this.plugin = plugin;
        this.games = games;
        this.spectators = spectators;
    }

    void reset() {
        assignments.clear();
        focus = null;
    }

    Assignment admission(UUID id) {
        return assignments.get(id);
    }

    public BaseGameInstance area(UUID id) {
        var seat = assignments.get(id);
        return seat == null ? null : seat.area();
    }

    /** Waiting viewers belong to the event. A reused arena cannot present to or evict them. */
    public Set<UUID> viewers(BaseGameInstance area) {
        var ids = new LinkedHashSet<UUID>();
        assignments.forEach(
                (id, seat) -> {
                    if (seat.area() == area && !seat.held()) ids.add(id);
                });
        return Collections.unmodifiableSet(ids);
    }

    public boolean held(UUID id, BaseGameInstance area) {
        var seat = assignments.get(id);
        return seat != null && seat.area() == area && seat.held();
    }

    public void hold(BaseGameInstance area) {
        assignments.forEach(
                (id, seat) -> {
                    if (seat.area() != area || seat.held() || seat.mode() != GameRunMode.EVENT)
                        return;
                    assignments.put(id, new Assignment(area, seat.mode(), true));
                    spectators.beginRoundHold(id);
                });
    }

    public void releaseEvent(GameTypeEnum game) {
        for (var entry : List.copyOf(assignments.entrySet())) {
            var seat = entry.getValue();
            if (seat.area().getGameTypeEnum() != game
                    || seat.mode() != GameRunMode.EVENT
                    || assignments.get(entry.getKey()) != seat) continue;
            seat.area().removeSpectator(entry.getKey());
        }
        if (focus != null && focus.getGameTypeEnum() == game) focus = null;
    }

    boolean unassign(UUID id, BaseGameInstance expected) {
        var seat = assignments.get(id);
        return seat != null && seat.area() == expected && assignments.remove(id, seat);
    }

    public void clear(UUID id, BaseGameInstance expected) {
        if (!unassign(id, expected)) return;
        Player player = Bukkit.getPlayer(id);
        if (player == null) spectators.forget(id);
        else spectators.releaseExternal(player, expected);
        if (plugin.getDailyManager() != null) plugin.getDailyManager().detachSpectator(id);
        plugin.getVisibilityManager().reconcilePlayer(id);
        if (player != null && plugin.getSidebarManager() != null)
            plugin.getSidebarManager().invalidate(player);
    }

    public void forgetArea(BaseGameInstance area) {
        if (focus == area) focus = null;
        assignments.forEach(
                (id, seat) -> {
                    if (seat.area() == area) clear(id, area);
                });
    }

    public Set<UUID> adoptRemote(RemoteBingoInstance target) {
        if (!target.isFormalEventRun()) return Set.of();
        focus = target;
        var moved = new LinkedHashSet<UUID>();
        assignments.forEach(
                (id, seat) -> {
                    if (seat.area() instanceof RemoteBingoInstance
                            && seat.area() != target
                            && seat.mode() == GameRunMode.EVENT
                            && seat.held()) {
                        assign(id, target);
                        moved.add(id);
                    }
                });
        return Set.copyOf(moved);
    }

    public void focusOn(BaseGameInstance started) {
        if (!started.isFormalEventRun()) return;
        if (!live(started)) {
            focus = started;
            return;
        }
        var target =
                focus != null
                                && focus.getGameTypeEnum() == started.getGameTypeEnum()
                                && focus.isFormalEventRun()
                                && live(focus)
                        ? focus
                        : started;
        focus = target;
        for (var entry : List.copyOf(assignments.entrySet())) {
            UUID id = entry.getKey();
            var seat = entry.getValue();
            if (!seat.held()
                    || seat.mode() != target.getRunMode()
                    || seat.area().getGameTypeEnum() != target.getGameTypeEnum()
                    || assignments.get(id) != seat) continue;
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                assign(id, target);
                plugin.getVisibilityManager().reconcilePlayer(id);
            } else move(player, target, null);
        }
    }

    private boolean live(BaseGameInstance area) {
        return !area.isDisposed()
                && switch (area.getGameStageEnum()) {
                    case PREPARATION, COUNTDOWN, PROGRESS -> true;
                    default -> false;
                };
    }

    void assign(UUID id, BaseGameInstance area) {
        assignments.put(id, new Assignment(area, area.getRunMode(), false));
    }

    public boolean select(Player player, BaseGameInstance target, Location destination) {
        var id = player.getUniqueId();
        if (!games.canJoinSpectatorArea(player, target) || games.getBasePlayerArea(id) != null)
            return false;
        if (area(id) == target && !held(id, target)) {
            if (destination != null) target.teleportSpectatorAsync(player, destination);
            return true;
        }
        move(player, target, destination);
        return area(id) == target;
    }

    private void move(Player player, BaseGameInstance target, Location destination) {
        UUID id = player.getUniqueId();
        var previous = area(id);
        if (previous != null && previous != target) previous.detachSpectator(player);
        if (plugin.getDailyManager() != null) plugin.getDailyManager().detachSpectator(id);
        assign(id, target);
        try {
            spectators.prepareExternal(player);
            if (destination == null) target.addSpectator(player);
            else target.addSpectator(player, destination);
            if (area(id) != target) return;
            plugin.getVisibilityManager().reconcilePlayer(id);
            if (plugin.getDailyManager() != null)
                plugin.getDailyManager().attachSpectator(target, id);
            if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidate(player);
        } catch (RuntimeException failure) {
            clear(id, target);
            throw failure;
        }
    }
}
