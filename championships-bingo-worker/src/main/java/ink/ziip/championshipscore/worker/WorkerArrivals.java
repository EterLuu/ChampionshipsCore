package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Initial arrivals and reconnects share one roster. Only an admitted connection can publish
 * readiness.
 */
final class WorkerArrivals {

    private final WorkerMatchSession session;
    private final PlatformScheduler scheduler;
    private final Plugin plugin;
    private final WorkerTeamProjection teams;
    private final Set<UUID> arrived = new HashSet<>();
    private Set<UUID> retained = Set.of();

    WorkerArrivals(
            WorkerMatchSession session,
            Plugin plugin,
            PlatformScheduler scheduler,
            WorkerTeamProjection teams) {
        this.session = session;
        this.scheduler = scheduler;
        this.plugin = plugin;
        this.teams = teams;
    }

    void admitRetained(WorkerReturnRouter router) {
        for (PlayerSnapshot snapshot : session.roster()) {
            Player player = session.onlinePlayer(snapshot.uuid());
            if (player == null || !session.current(snapshot)) continue;
            router.cancel(snapshot.uuid());
            admit(player, snapshot)
                    .whenComplete(
                            (accepted, failure) -> {
                                if (failure != null)
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.WARNING,
                                                    "Unable to admit retained Bingo participant "
                                                            + snapshot.uuid(),
                                                    failure);
                            });
        }
    }

    String retainOnlinePlayers() {
        Set<UUID> online = new HashSet<>();
        for (var snapshot : session.roster()) {
            if (snapshot.role() == ParticipantRole.PLAYER
                    && session.onlinePlayer(snapshot.uuid()) != null) online.add(snapshot.uuid());
        }
        synchronized (session) {
            retained = Set.copyOf(online);
        }
        return online.stream()
                .map(UUID::toString)
                .sorted()
                .collect(java.util.stream.Collectors.joining(","));
    }

    boolean ready() {
        synchronized (session) {
            boolean hasPlayers = false;
            for (var player : session.roster()) {
                if (player.role() != ParticipantRole.PLAYER) continue;
                hasPlayers = true;
                if (session.manifest().requiresArrival(player, retained.contains(player.uuid()))
                        && !arrived.contains(player.uuid())) return false;
            }
            return hasPlayers;
        }
    }

    void forget(UUID id) {
        synchronized (session) {
            arrived.remove(id);
        }
    }

    CompletionStage<Boolean> admit(Player player, PlayerSnapshot snapshot) {
        if (snapshot == null || !snapshot.uuid().equals(player.getUniqueId()))
            return CompletableFuture.completedFuture(false);
        return scheduler
                .supplyEntity(player, () -> enter(player, snapshot))
                .thenCompose(
                        result ->
                                result == null ? CompletableFuture.completedFuture(false) : result);
    }

    private CompletionStage<Boolean> enter(Player player, PlayerSnapshot snapshot) {
        if (!session.connected(player, snapshot)) return CompletableFuture.completedFuture(false);
        synchronized (session) {
            if (!session.current(snapshot)) return CompletableFuture.completedFuture(false);
            teams.connected(player, snapshot);
        }
        if (session.showingResults()) {
            session.recovery().waiting(player, snapshot);
            return CompletableFuture.completedFuture(session.showingResults());
        }
        boolean returning;
        synchronized (session) {
            if (!session.beginArrival(snapshot)) return CompletableFuture.completedFuture(false);
            returning =
                    arrived.contains(snapshot.uuid())
                            || session.recovery().returning(snapshot.uuid());
        }
        trace(snapshot, "join-admission state=" + session.state() + " returning=" + returning);
        boolean spectator = snapshot.role() == ParticipantRole.SPECTATOR;
        if (returning || (session.roundPrepared() && !spectator))
            return afterPlacement(player, snapshot, session.recovery().restore(player, snapshot));

        boolean introducing = session.state() == MatchState.COUNTDOWN && session.introducing();
        if (spectator) session.spectators().applySpectatorState(player);
        else {
            PlayerStateService.resetVitals(player);
            session.showSidebar(player, snapshot);
            player.getInventory().clear();
            session.recovery().waitingMode(player, introducing);
        }
        var destination =
                introducing ? session.introductionLocation() : session.spectatorLocation();
        if (destination == null) return CompletableFuture.completedFuture(false);
        var teleport =
                spectator
                        ? session.travel().teleportSpectator(player, destination, null)
                        : player.teleportAsync(destination);
        return afterPlacement(player, snapshot, teleport);
    }

    CompletionStage<Boolean> afterPlacement(
            Player player, PlayerSnapshot snapshot, CompletionStage<Boolean> placement) {
        return placement.thenCompose(
                success ->
                        Boolean.TRUE.equals(success)
                                ? record(player, snapshot)
                                : CompletableFuture.completedFuture(false));
    }

    private boolean current(Player player, PlayerSnapshot snapshot) {
        return session.current(snapshot)
                && switch (session.state()) {
                    case ROUTING, COUNTDOWN, RUNNING -> true;
                    default -> false;
                }
                && plugin.getServer().getPlayer(snapshot.uuid()) == player;
    }

    private CompletionStage<Boolean> record(Player player, PlayerSnapshot snapshot) {
        CompletionStage<MatchEvent> published;
        synchronized (session) {
            if (!current(player, snapshot)) return CompletableFuture.completedFuture(false);
            if (!arrived.add(snapshot.uuid())) return CompletableFuture.completedFuture(true);
            published =
                    session.events()
                            .emit(
                                    MatchEventType.PLAYER_ARRIVED,
                                    Map.of(
                                            "playerId",
                                            snapshot.uuid().toString(),
                                            "role",
                                            snapshot.role().name()));
        }
        scheduler.runGlobal(session::reconcileVisibility);
        trace(snapshot, "player-arrived-publish");
        return published
                .whenComplete(
                        (ignored, error) ->
                                trace(
                                        snapshot,
                                        error == null
                                                ? "player-arrived-published"
                                                : "player-arrived-publish-failed"))
                .thenApply(ignored -> true);
    }

    private void trace(PlayerSnapshot snapshot, String stage) {
        if (session.testRun())
            plugin.getLogger()
                    .info(
                            "TEST_ADMISSION match="
                                    + session.matchId()
                                    + " epoch="
                                    + session.epoch()
                                    + " player="
                                    + snapshot.uuid()
                                    + " role="
                                    + snapshot.role()
                                    + " stage="
                                    + stage
                                    + " atMs="
                                    + System.currentTimeMillis());
    }
}
