package ink.ziip.championshipscore.worker.routing;

import static ink.ziip.championshipscore.worker.presentation.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerTargetTeleports;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.presentation.WorkerMenuService;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.spectator.WorkerSpectatorTeleports;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public final class WorkerTravel {
    private final WorkerSpectatorTeleports spectatorTeleports;
    private final Plugin plugin;
    private final WorkerMatchSession session;
    private final PlayerTargetTeleports teammateTeleports;

    public WorkerTravel(WorkerMatchSession session, Plugin plugin, PlatformScheduler scheduler) {
        this.session = session;
        this.plugin = plugin;
        spectatorTeleports = new WorkerSpectatorTeleports(session, plugin, scheduler);
        teammateTeleports = new PlayerTargetTeleports(plugin);
    }

    public void forget(UUID id) {
        spectatorTeleports.forget(id);
        cancelTeammateTeleports(id);
    }

    public void clear() {
        teammateTeleports.clear();
        spectatorTeleports.clear();
    }

    public void close() {
        teammateTeleports.close();
        spectatorTeleports.close();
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
                && session.connected(player, expected)
                && !player.isDead()
                && !SpectatorStateService.isSpectatorMode(player.getGameMode())
                && session.worlds().ownsWorldName(player.getWorld().getName());
    }

    private List<PlayerSnapshot> teammates(PlayerSnapshot source) {
        return session.roster().stream()
                .filter(target -> !target.uuid().equals(source.uuid()))
                .filter(target -> session.currentTeammates(source, target))
                .filter(target -> session.onlinePlayer(target.uuid()) != null)
                .toList();
    }

    public void openSpectatorTargets(Player player) {
        PlayerSnapshot snapshot = session.participant(player.getUniqueId());
        if (snapshot == null
                || !session.currentSpectator(snapshot)
                || !session.connected(player, snapshot)) return;
        WorkerMenuService.openSpectatorTargets(
                player,
                session.manifest(),
                session,
                () -> session.currentSpectator(snapshot) && session.connected(player, snapshot),
                () ->
                        session.roster().stream()
                                .filter(target -> session.onlinePlayer(target.uuid()) != null)
                                .toList(),
                targetId -> {
                    if (!targetId.equals(player.getUniqueId())
                            && session.participant(targetId) != null
                            && session.currentSpectator(snapshot)
                            && session.connected(player, snapshot))
                        teleportSpectator(player, null, targetId, snapshot);
                });
    }

    public CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget) {
        return teleportSpectator(
                player, fallback, selectedTarget, session.participant(player.getUniqueId()));
    }

    private CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget, PlayerSnapshot source) {
        if (source == null
                || !session.connected(player, source)
                || !session.currentSpectator(source))
            return CompletableFuture.completedFuture(false);
        List<PlayerSnapshot> candidates = new ArrayList<>();
        if (selectedTarget != null) {
            var target = session.participant(selectedTarget);
            if (target != null && !target.uuid().equals(source.uuid())) candidates.add(target);
        } else if (session.state() == MatchState.RUNNING) {
            for (var candidate : session.roster())
                if (candidate.role() == ParticipantRole.PLAYER) candidates.add(candidate);
            Collections.shuffle(candidates);
        }
        return spectatorTeleports.request(
                player,
                source,
                candidates,
                selectedTarget == null ? fallback : null,
                selectedTarget == null);
    }

    public void cancelTeammateTeleports(UUID player) {
        teammateTeleports.cancelPlayer(player);
    }

    private void teleportToTeammate(Player player, PlayerSnapshot source, UUID targetId) {
        if (!canUseTeammateCompass(player, source)) return;
        teammateTeleports.cancel(player.getUniqueId());
        PlayerSnapshot target = session.participant(targetId);
        if (target == null
                || targetId.equals(source.uuid())
                || !session.currentTeammates(source, target)) return;
        if (session.onlinePlayer(targetId) == null) {
            player.sendMessage(session.audience().message("compass.target_offline"));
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
                                        session.audience()
                                                .message("compass.teleport_success")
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
