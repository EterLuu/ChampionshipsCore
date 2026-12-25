package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * External viewers have one assignment, including while they wait for the next round. Match
 * participants retain their roster slot and use SpectatorManager's presentation session. Only
 * server-thread callbacks change assignments. Packet readers may query them concurrently.
 */
public final class SpectatorRouting {
    private final RuntimePlugin plugin;
    private final GameManager games;
    private final SpectatorManager spectators;

    private ArenaSlot<?> focus;

    SpectatorRouting(RuntimePlugin plugin, GameManager games, SpectatorManager spectators) {
        this.plugin = plugin;
        this.games = games;
        this.spectators = spectators;
    }

    void reset() {
        games.presence().viewers().forEach(games.presence()::leaveViewer);
        focus = null;
    }

    ActorPresence admission(UUID id) {
        var p = games.presence().presenceOf(id);
        return p.external() ? p : null;
    }

    public ArenaSlot<?> area(UUID id) {
        var seat = admission(id);
        return seat == null ? null : seat.area();
    }

    /** Waiting viewers belong to the event. A reused arena cannot present to or evict them. */
    public Set<UUID> viewers(ArenaSlot<?> area) {
        var ids = new LinkedHashSet<UUID>();
        games.presence()
                .viewers()
                .forEach(
                        (id, seat) -> {
                            if (seat.area() == area && !seat.held()) ids.add(id);
                        });
        return Collections.unmodifiableSet(ids);
    }

    public boolean held(UUID id, ArenaSlot<?> area) {
        var seat = admission(id);
        return seat != null && seat.area() == area && seat.held();
    }

    public void hold(ArenaSlot<?> area) {
        games.presence()
                .viewers()
                .forEach(
                        (id, seat) -> {
                            if (seat.area() != area
                                    || seat.held()
                                    || seat.mode() != GameRunMode.EVENT) return;
                            if (!games.presence().holdViewer(id, seat)) return;
                            CoreMessages.clearFeedback(id);
                            spectators.beginRoundHold(id);
                        });
    }

    public void releaseEvent(GameTypeEnum game) {
        for (var entry : games.presence().viewers().entrySet()) {
            var seat = entry.getValue();
            if (seat.area().getGameTypeEnum() != game
                    || seat.mode() != GameRunMode.EVENT
                    || admission(entry.getKey()) != seat) continue;
            seat.area().removeSpectator(entry.getKey());
        }
        if (focus != null && focus.getGameTypeEnum() == game) focus = null;
    }

    boolean unassign(UUID id, ArenaSlot<?> expected) {
        var seat = admission(id);
        if (seat == null || seat.area() != expected || !games.presence().leaveViewer(id, seat))
            return false;
        CoreMessages.clearFeedback(id);
        return true;
    }

    public void clear(UUID id, ArenaSlot<?> expected) {
        if (!unassign(id, expected)) return;
        Player player = Bukkit.getPlayer(id);
        if (player == null) spectators.forget(id);
        else spectators.releaseExternal(player, expected);
        if (plugin.getDailyManager() != null) plugin.getDailyManager().detachSpectator(id);
        plugin.getVisibilityManager().reconcilePlayer(id);
        if (player != null && plugin.getSidebarManager() != null)
            plugin.getSidebarManager().invalidate(player);
    }

    public void forgetArea(ArenaSlot<?> area) {
        if (focus == area) focus = null;
        games.presence()
                .viewers()
                .forEach(
                        (id, seat) -> {
                            if (seat.area() == area) clear(id, area);
                        });
    }

    public Set<UUID> adoptRemote(ArenaSlot<?> target, UUID predecessor) {
        if (!target.isRemoteExecution()
                || !target.isFormalEventRun()
                || predecessor == null
                || target.getExecutionContext().ownerSessionId() == null) return Set.of();
        focus = target;
        var moved = new LinkedHashSet<UUID>();
        games.presence()
                .viewers()
                .forEach(
                        (id, seat) -> {
                            if (seat.area().isRemoteExecution()
                                    && seat.area() != target
                                    && seat.area().getGameTypeEnum() == target.getGameTypeEnum()
                                    && predecessor.equals(seat.area().remoteDriver().matchId())
                                    && target.getExecutionContext()
                                            .ownerSessionId()
                                            .equals(seat.heldSchedule())
                                    && seat.mode() == GameRunMode.EVENT
                                    && seat.held()) {
                                assign(id, target);
                                moved.add(id);
                            }
                        });
        return Set.copyOf(moved);
    }

    /** Reserve even disconnected viewers. The first court moves them once its world is ready. */
    public void watchBye(ArenaSlot<?> court, Collection<UUID> members) {
        for (UUID id : members) {
            var previous = games.getNextRoundHoldArea(id);
            games.removeSpectator(id);
            if (!games.presence().watchBye(id, court))
                throw new IllegalStateException("Bye viewer already occupied");
            if (previous != null) spectators.onParticipantReleased(id, previous);
            var player = Bukkit.getPlayer(id);
            if (player != null) spectators.prepareExternal(player);
        }
        focus = court;
        focusOn(court);
    }

    public boolean isByeViewer(UUID id) {
        var seat = admission(id);
        if (seat == null || !seat.area().getGameTypeEnum().pairedCopies()) return false;
        if (seat.mode() == GameRunMode.TEST_EVENT)
            return plugin.getTeamManager()
                    .isTransientTeam(plugin.getTeamManager().getTeamByPlayer(id));
        if (seat.mode() != GameRunMode.EVENT) return false;
        var plan = plugin.getScheduleManager().selection(seat.area().getGameTypeEnum());
        return plan != null && plan.roster().includes(id);
    }

    public void focusOn(ArenaSlot<?> started) {
        if (!started.isFormalEventRun()
                && !(started == focus && started.getRunMode() == GameRunMode.TEST_EVENT)) return;
        if (!live(started)) {
            focus = started;
            return;
        }
        if (focus != null
                && focus != started
                && focus.getGameTypeEnum() == started.getGameTypeEnum()
                && focus.getRunMode() == started.getRunMode()
                && focus.getGameStageEnum() == GameStageEnum.LOADING) return;
        var target =
                focus != null
                                && focus.getGameTypeEnum() == started.getGameTypeEnum()
                                && focus.getRunMode() == started.getRunMode()
                                && live(focus)
                        ? focus
                        : started;
        focus = target;
        // Remote seats move only through the predecessor-checked manifest handoff.
        if (target.isRemoteExecution()) return;
        for (var entry : games.presence().viewers().entrySet()) {
            UUID id = entry.getKey();
            var seat = entry.getValue();
            if (!seat.held()
                    || seat.area().isRemoteExecution()
                    || seat.mode() != target.getRunMode()
                    || seat.area().getGameTypeEnum() != target.getGameTypeEnum()
                    || admission(id) != seat) continue;
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                assign(id, target);
                plugin.getVisibilityManager().reconcilePlayer(id);
            } else {
                // Focus changes at PREPARATION, before the roster leaves the previous cell.
                move(
                        player,
                        target,
                        target.usesConsumableWorld() ? target.getSpectatorSpawnLocation() : null);
            }
        }
    }

    private boolean live(ArenaSlot<?> area) {
        return !area.isDisposed()
                && switch (area.getGameStageEnum()) {
                    case PREPARATION, COUNTDOWN, PROGRESS -> true;
                    default -> false;
                };
    }

    void assign(UUID id, ArenaSlot<?> area) {
        if (!games.presence().watch(id, area))
            throw new IllegalStateException("Viewer already occupied: " + id);
        CoreMessages.clearFeedback(id);
    }

    public boolean select(Player player, ArenaSlot<?> target, Location destination) {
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

    private void move(Player player, ArenaSlot<?> target, Location destination) {
        move(player, target, destination, false);
    }

    /** A successful external teleport already owns the destination. Do not queue a second one. */
    void arrived(Player player, ArenaSlot<?> target) {
        move(player, target, null, true);
    }

    private void move(Player player, ArenaSlot<?> target, Location destination, boolean arriving) {
        UUID id = player.getUniqueId();
        var previous = area(id);
        if (previous != null && previous != target) previous.detachSpectator(player);
        if (plugin.getDailyManager() != null) plugin.getDailyManager().detachSpectator(id);
        assign(id, target);
        try {
            spectators.prepareExternal(player);
            if (area(id) != target) return;
            if (!arriving) {
                if (destination == null) target.addSpectator(player);
                else target.addSpectator(player, destination);
            }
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
