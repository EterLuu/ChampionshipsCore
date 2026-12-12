package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerTargetTeleports;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

final class WorkerTravel {
    private final Map<UUID, CompletableFuture<Boolean>> spectatorTeleports =
            new ConcurrentHashMap<>();

    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final WorkerMatchSession session;
    private final PlayerTargetTeleports teammateTeleports;

    WorkerTravel(WorkerMatchSession session, Plugin plugin, PlatformScheduler scheduler) {
        this.session = session;
        this.plugin = plugin;
        this.scheduler = scheduler;
        teammateTeleports = new PlayerTargetTeleports(plugin);
    }

    void forget(UUID id) {
        cancelSpectatorTeleport(id);
        cancelTeammateTeleports(id);
    }

    void close() {
        teammateTeleports.close();
        for (UUID id : List.copyOf(spectatorTeleports.keySet())) cancelSpectatorTeleport(id);
    }

    void openTeammates(Player player) {
        var source = session.participant(player.getUniqueId());
        if (!canUseTeammateCompass(player, source)) return;
        WorkerMenuService.openTeammates(
                player,
                session.manifest(),
                session,
                () -> canUseTeammateCompass(player, source),
                () -> teammates(source),
                target -> teleportToTeammate(player, source, target));
    }

    private boolean canUseTeammateCompass(Player player, PlayerSnapshot expected) {
        return session.currentTeammates(expected, null)
                && player.isOnline()
                && Bukkit.getPlayer(expected.uuid()) == player
                && !player.isDead()
                && player.getGameMode() != GameMode.SPECTATOR
                && session.isBingoWorldName(player.getWorld().getName());
    }

    private List<PlayerSnapshot> teammates(PlayerSnapshot source) {
        return session.roster().stream()
                .filter(target -> !target.uuid().equals(source.uuid()))
                .filter(target -> session.currentTeammates(source, target))
                .filter(
                        target -> {
                            Player online = Bukkit.getPlayer(target.uuid());
                            return online != null && online.isOnline();
                        })
                .toList();
    }

    void openSpectatorTargets(Player player) {
        PlayerSnapshot snapshot = session.participant(player.getUniqueId());
        if (snapshot == null
                || !session.currentSpectator(snapshot)
                || !session.connected(player, snapshot)) return;
        WorkerMenuService.openSpectatorTargets(
                player,
                session.manifest(),
                session,
                () -> session.currentSpectator(snapshot) && session.connected(player, snapshot),
                session::roster,
                targetId -> {
                    if (!targetId.equals(player.getUniqueId())
                            && session.participant(targetId) != null
                            && session.currentSpectator(snapshot)
                            && session.connected(player, snapshot))
                        teleportSpectator(player, null, targetId, snapshot);
                });
    }

    CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget) {
        return teleportSpectator(
                player, fallback, selectedTarget, session.participant(player.getUniqueId()));
    }

    private CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget, PlayerSnapshot source) {
        UUID viewer = player.getUniqueId();
        if (source == null
                || !session.connected(player, source)
                || !session.currentSpectator(source))
            return CompletableFuture.completedFuture(false);
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        var previous = spectatorTeleports.put(viewer, result);
        if (previous != null) previous.complete(false);
        List<PlayerSnapshot> candidates = new ArrayList<>();
        if (selectedTarget != null) {
            var target = session.participant(selectedTarget);
            if (target != null && !target.uuid().equals(viewer)) candidates.add(target);
        } else if (session.state() == MatchState.RUNNING) {
            for (var candidate : session.roster())
                if (candidate.role() == ParticipantRole.PLAYER) candidates.add(candidate);
            Collections.shuffle(candidates);
        }
        result.whenComplete((success, error) -> spectatorTeleports.remove(viewer, result));
        try {
            capture(candidates, 0, fallback, selectedTarget == null, result)
                    .thenCompose(
                            destination -> {
                                if (result.isDone()
                                        || destination == null
                                        || destination.location().getWorld() == null)
                                    return CompletableFuture.<Destination>completedFuture(null);
                                var at = destination.location();
                                return at.getWorld()
                                        .getChunkAtAsync(at)
                                        .thenApply(chunk -> destination);
                            })
                    .whenComplete(
                            (destination, error) -> {
                                if (error != null) result.completeExceptionally(error);
                                else if (destination == null
                                        || !plugin.isEnabled()
                                        || result.isDone()) result.complete(false);
                                else queueTeleport(player, source, destination, result);
                            });
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
        return result;
    }

    record Destination(
            Location location, Player target, PlayerSnapshot snapshot, boolean requireGameplay) {
        boolean current(WorkerMatchSession session) {
            if (snapshot == null) return target == null;
            return session.current(snapshot)
                    && session.owns(snapshot.uuid())
                    && (!requireGameplay || session.isRunningPlayer(snapshot.uuid()))
                    && Bukkit.getPlayer(snapshot.uuid()) == target;
        }
    }

    private CompletableFuture<Destination> capture(
            List<PlayerSnapshot> candidates,
            int index,
            Location fallback,
            boolean requireGameplay,
            CompletableFuture<Boolean> request) {
        if (request.isDone()) return CompletableFuture.completedFuture(null);
        if (index == candidates.size())
            return CompletableFuture.completedFuture(
                    fallback == null ? null : new Destination(fallback, null, null, false));
        var snapshot = candidates.get(index);
        Player target = Bukkit.getPlayer(snapshot.uuid());
        if (target == null)
            return capture(candidates, index + 1, fallback, requireGameplay, request);
        return scheduler
                .supplyEntity(
                        target,
                        () -> {
                            if (request.isDone() || !session.connected(target, snapshot))
                                return null;
                            if (requireGameplay
                                    && (!session.isRunningPlayer(snapshot.uuid())
                                            || target.getGameMode() == GameMode.SPECTATOR
                                            || target.isDead())) return null;
                            return new Destination(
                                    target.getLocation(), target, snapshot, requireGameplay);
                        })
                .thenCompose(
                        destination ->
                                destination != null
                                        ? CompletableFuture.completedFuture(destination)
                                        : capture(
                                                candidates,
                                                index + 1,
                                                fallback,
                                                requireGameplay,
                                                request));
    }

    private void queueTeleport(
            Player player,
            PlayerSnapshot source,
            Destination destination,
            CompletableFuture<Boolean> result) {
        try {
            boolean accepted =
                    scheduler.runEntity(
                            player,
                            () -> {
                                try {
                                    if (result.isDone()
                                            || spectatorTeleports.get(source.uuid()) != result
                                            || !session.currentSpectator(source)
                                            || !session.connected(player, source)
                                            || !destination.current(session)) {
                                        result.complete(false);
                                        return;
                                    }
                                    player.teleportAsync(destination.location())
                                            .whenComplete(
                                                    (success, failure) -> {
                                                        if (failure != null)
                                                            result.completeExceptionally(failure);
                                                        else
                                                            result.complete(
                                                                    Boolean.TRUE.equals(success));
                                                    });
                                } catch (RuntimeException error) {
                                    result.completeExceptionally(error);
                                }
                            },
                            () -> result.complete(false));
            if (!accepted) result.complete(false);
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            result.complete(false);
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
    }

    void cancelSpectatorTeleport(UUID playerId) {
        var pending = spectatorTeleports.remove(playerId);
        if (pending != null) pending.complete(false);
    }

    void cancelTeammateTeleports(UUID player) {
        teammateTeleports.cancelPlayer(player);
    }

    private void teleportToTeammate(Player player, PlayerSnapshot source, UUID targetId) {
        if (!canUseTeammateCompass(player, source)) return;
        teammateTeleports.cancel(player.getUniqueId());
        PlayerSnapshot target = session.participant(targetId);
        if (target == null
                || targetId.equals(source.uuid())
                || !session.currentTeammates(source, target)) return;
        if (Bukkit.getPlayer(targetId) == null) {
            player.sendMessage(session.message("compass.target_offline"));
            return;
        }
        var team = session.manifest().teamsById().get(target.teamId());
        var name = Component.text(target.username(), teamColor(team));
        teammateTeleports
                .request(
                        player,
                        targetId,
                        () -> canUseTeammateCompass(player, source),
                        online ->
                                session.currentTeammates(source, target)
                                        && canUseTeammateCompass(online, target),
                        () -> session.currentTeammates(source, target),
                        () ->
                                player.sendMessage(
                                        session.message("compass.teleport_success")
                                                .replaceText(
                                                        builder ->
                                                                builder.matchLiteral("{0}")
                                                                        .replacement(name))))
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to teleport Bingo teammate",
                                            failure);
                            return false;
                        });
    }
}
