package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;
import ink.ziip.championshipscore.worker.routing.WorkerParticipantAccess;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class WorkerSeats {
    private final WorkerMatchSession host;

    WorkerSeats(WorkerMatchSession host) {
        this.host = host;
    }

    public void clearPlayer(Player player, PlayerSnapshot role, boolean retained) {
        host.runtime().quit(player);
        host.movement.clear(role.uuid());
        host.runtime().hide(player);
        if (role.role() == ParticipantRole.SPECTATOR) {
            host.spectators().depart(player, role, retained);
            return;
        }
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        PlayerStateService.resetVitals(player);
        if (!retained) {
            host.spectators().clearMode(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    public void eliminate(UUID id) {
        PlayerSnapshot viewer;
        synchronized (host) {
            if (host.released() || host.state() != MatchState.RUNNING) return;
            viewer = host.participants().eliminate(id);
            if (viewer == null) return;
        }
        host.travel().forget(id);
        host.recovery().forget(id);
        host.teamProjection.remove(id);
        host.reconcileVisibility();
        var player = host.onlinePlayer(id);
        if (player != null) restoreViewer(player, viewer);
    }

    public void restoreViewer(Player player, PlayerSnapshot viewer) {
        host.scheduler.runEntityLater(
                player,
                () -> {
                    if (!host.currentSpectator(viewer)
                            || !host.connected(player, viewer)
                            || player.isDead()) return;
                    host.teamProjection.connected(player, viewer);
                    host.spectators().applySpectatorState(player);
                    host.reconcileVisibility();
                },
                1L);
    }

    void playerLeft(Player player) {
        host.arrivals().disconnected(player);
        UUID playerId = player.getUniqueId();
        host.teamProjection.disconnected(player);
        Player online = host.onlinePlayer(playerId);
        if (online != null && online != player) return;
        host.runtime().forget(playerId);
        if (!host.owns(playerId)) return;
        host.travel().forget(playerId);
        host.recovery().left(player);
        host.runtime().hide(player);
        host.scheduler.runGlobal(host::reconcileVisibility);
        host.events().emit(MatchEventType.PLAYER_LEFT, Map.of("playerId", playerId.toString()));
    }

    public void requestVoluntaryLeave(Player player, boolean spectatorOnly) {
        requestVoluntaryLeave(player, spectatorOnly, null);
    }

    public void requestSpectatorLeave(Player player, PlayerSnapshot expected) {
        requestVoluntaryLeave(player, true, java.util.Objects.requireNonNull(expected));
    }

    private void requestVoluntaryLeave(
            Player player, boolean spectatorOnly, PlayerSnapshot expected) {
        UUID id = player.getUniqueId();
        WorkerParticipantAccess access;
        long revision;
        synchronized (host) {
            // A hotbar callback may race a replacement admission for the same UUID.
            if (expected != null
                    && (!host.currentSpectator(expected) || !host.connected(player, expected)))
                return;
            access = host.access(id);
            revision = host.participants().spectatorRevision(id);
        }
        if (!spectatorOnly && access.owned() && !host.dailyMode()) {
            player.sendMessage(
                    host.audience()
                            .message(
                                    host.eventMode()
                                            ? "worker.play.leave.event-denied"
                                            : "worker.play.leave.daily-only"));
            return;
        }
        if (!access.spectator()) {
            if (spectatorOnly || !access.playing()) {
                player.sendMessage(host.audience().message("worker.play.leave.not-playing"));
                return;
            }
        }
        host.travel().forget(id);
        player.sendMessage(host.audience().message("worker.play.leave.started"));
        var intent =
                access.spectator() && !convertedParticipant(id, revision)
                        ? Map.of(
                                "playerId",
                                id.toString(),
                                "intent",
                                "spectator-leave",
                                "revision",
                                Long.toString(revision))
                        : Map.of("playerId", id.toString(), "intent", "voluntary");
        host.events().emit(MatchEventType.PLAYER_LEFT, intent);
    }

    /**
     * Derive presentation from this admission, including a dynamic viewer replacing an old seat.
     */
    public Sideline sideline(PlayerSnapshot role) {
        synchronized (host) {
            if (!host.current(role)) return null;
            if (role.role() == ParticipantRole.SPECTATOR)
                return convertedParticipant(
                                role.uuid(), host.participants().spectatorRevision(role.uuid()))
                        ? Sideline.ELIMINATED
                        : null;
            return host.isManagedSpectator(role.uuid()) || host.isEventWaitingPlayer(role.uuid())
                    ? Sideline.WAITING
                    : null;
        }
    }

    public SpectatorRole displayRole(PlayerSnapshot seat) {
        if (seat == null || !host.current(seat)) return SpectatorRole.NONE;
        var state = sideline(seat);
        if (state != null) return SpectatorRole.valueOf(state.name());
        return seat.role() == ParticipantRole.SPECTATOR
                ? SpectatorRole.GUEST
                : SpectatorRole.PLAYING;
    }

    /** Converted runners lose their gameplay team. Only presentation may read the old side. */
    public TeamSnapshot displayTeam(PlayerSnapshot seat) {
        if (seat == null) return null;
        if (seat.teamId() != null) return host.teams.get(seat.teamId());
        if (sideline(seat) != Sideline.ELIMINATED) return null;
        return host.teams.values().stream()
                .filter(team -> team.members().contains(seat.uuid()))
                .findFirst()
                .orElse(null);
    }

    // A dead runner still owns a Core participant seat. A later dynamic viewer with the same
    // UUID gets a positive revision and cannot be evicted by an old party removal command.
    private boolean convertedParticipant(UUID id, long revision) {
        return revision == 0
                && host.manifest().participants().stream()
                        .anyMatch(p -> p.role() == ParticipantRole.PLAYER && id.equals(p.uuid()));
    }

    private Set<PlayerSnapshot> withdraw(Set<UUID> ids) {
        synchronized (host) {
            var players = host.removeRoles(ids, ParticipantRole.PLAYER);
            if (!host.runtime().closedRoster()) return players;
            var converted = new java.util.LinkedHashSet<UUID>();
            for (UUID id : ids)
                if (convertedParticipant(id, host.participants().spectatorRevision(id)))
                    converted.add(id);
            var removed = new java.util.LinkedHashSet<>(players);
            removed.addAll(host.removeRoles(converted, ParticipantRole.SPECTATOR));
            return removed;
        }
    }

    public CompletionStage<Boolean> removeParticipants(Set<UUID> playerIds) {
        var removed = withdraw(playerIds);
        if (removed.isEmpty()) return CompletableFuture.completedFuture(true);

        boolean closedRoster = host.runtime().closedRoster();
        boolean forfeit = closedRoster && host.state() == MatchState.RUNNING;
        if (forfeit) {
            for (var role : removed) {
                if (role.role() == ParticipantRole.PLAYER)
                    host.cleanup(() -> host.runtime().forfeit(role.uuid()));
            }
        }
        for (var role : removed) host.cleanup(() -> retirePlayer(role));
        if (forfeit) return CompletableFuture.completedFuture(true);
        if (closedRoster && !host.state().terminal())
            return host.round().abort(host.manifest().slotId() + "-roster-withdrawn");
        boolean empty;
        MatchState current;
        synchronized (host) {
            empty = !host.participants().hasPlayers();
            current = host.state();
        }
        if (!empty) {
            host.reconcileVisibility();
            host.audience().updateSidebar();
            return CompletableFuture.completedFuture(true);
        }
        return current == MatchState.RUNNING
                ? host.round().finish("all-players-left")
                : host.round().abort("all-players-left");
    }

    CompletionStage<Boolean> spectatorCommand(MatchCommand command) {
        var attrs = command.attributes();
        var id = UUID.fromString(attrs.get("playerId"));
        long revision = Long.parseLong(attrs.get("revision"));
        boolean adding =
                command.type()
                        == ink.ziip.championshipscore.protocol.MatchCommandType.ADD_SPECTATOR;
        var desired =
                adding
                        ? new PlayerSnapshot(
                                id,
                                attrs.get("username"),
                                ParticipantRole.SPECTATOR,
                                null,
                                false,
                                Double.parseDouble(attrs.get("points")))
                        : null;
        var connection = adding ? host.onlinePlayer(id) : null;
        PlayerSnapshot previous;
        synchronized (host) {
            if (host.released() || host.state().terminal())
                return CompletableFuture.completedFuture(true);
            previous = host.participants().get(id);
            if (!host.participants().changeSpectator(id, revision, desired))
                return CompletableFuture.completedFuture(true);
            var next = host.participants().get(id);
            if (connection != null && next != previous)
                host.spectators().rebind(connection, previous, next);
        }
        if (adding) {
            host.returnRouter.cancel(id);
            if (connection != null)
                host.scheduler.runEntity(
                        connection, () -> host.spectators().applySpectatorState(connection));
        } else if (previous != null) retirePlayer(previous);
        host.audience().updateSidebar();
        host.reconcileVisibility();
        return host.events()
                .emit(
                        adding ? MatchEventType.SPECTATOR_ADDED : MatchEventType.SPECTATOR_REMOVED,
                        Map.of(
                                "playerId",
                                id.toString(),
                                "commandId",
                                command.messageId().toString()))
                .thenApply(ignored -> true);
    }

    public void prepareParticipantForRound(
            Player player, PlayerSnapshot snapshot, boolean preserveInventory) {
        TeamSnapshot team = host.teams.get(snapshot.teamId());
        if (team == null) return;
        host.spectators().clearMode(player);
        if (!preserveInventory) {
            player.getInventory().clear();
            PlayerStateService.clearEffects(player);
            PlayerStateService.resetExperience(player);
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setInvulnerable(false);
        player.setAllowFlight(false);
        player.setFlying(false);
        PlayerStateService.resetVitals(player);
        host.runtime().kit(player, snapshot, team);
    }

    private void retirePlayer(PlayerSnapshot role) {
        UUID id = role.uuid();
        host.runtime().forget(id);
        host.teamProjection.remove(id);
        host.arrivals().forget(id);
        host.recovery().forget(id);
        host.travel().forget(id);
        host.reconcileVisibility();
        host.departure().removed(role);
    }
}
