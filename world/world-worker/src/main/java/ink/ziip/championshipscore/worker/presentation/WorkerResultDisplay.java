package ink.ziip.championshipscore.worker.presentation;

import static ink.ziip.championshipscore.worker.presentation.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerOutcome;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerSessionAudience;

import net.kyori.adventure.text.Component;

import org.bukkit.Sound;

public final class WorkerResultDisplay {
    private WorkerResultDisplay() {}

    public static void completion(
            WorkerMatchSession session,
            PlayerSnapshot player,
            Component taskName,
            int points,
            int linePoints) {
        TeamSnapshot team = session.manifest().teamsById().get(player.teamId());
        Component playerName = Component.text(player.username(), teamColor(team));
        Component completion =
                session.audience()
                        .message("bingo.task-completed", "%points%", Integer.toString(points))
                        .replaceText(
                                builder -> builder.matchLiteral("%player%").replacement(playerName))
                        .replaceText(
                                builder -> builder.matchLiteral("%task%").replacement(taskName));
        Component banner = linePoints > 0 ? lineCompleted(session, team, linePoints) : null;
        session.audience()
                .forEachOnlineParticipant(
                        (audience, participant) -> {
                            // The last claim can settle the board before an entity callback runs.
                            MatchState phase = session.state();
                            if (phase != MatchState.RUNNING
                                    && phase != MatchState.SETTLING
                                    && phase != MatchState.FINISHED) return;
                            audience.sendMessage(completion);
                            if (banner != null) audience.sendMessage(banner);
                            if (phase != MatchState.RUNNING
                                    || !player.teamId().equals(participant.teamId())
                                    || !session.isRunningPlayer(participant.uuid())
                                    || audience.isDead()
                                    || SpectatorStateService.isSpectatorMode(
                                            audience.getGameMode())) return;
                            if (banner == null)
                                audience.playSound(
                                        audience.getLocation(),
                                        Sound.ENTITY_PLAYER_LEVELUP,
                                        .3F,
                                        1.5F);
                            else
                                audience.playSound(
                                        audience.getLocation(),
                                        Sound.UI_TOAST_CHALLENGE_COMPLETE,
                                        .4F,
                                        1.1F);
                        });
    }

    private static Component lineCompleted(
            WorkerMatchSession session, TeamSnapshot team, int linePoints) {
        var teamName = Component.text(team.name(), teamColor(team));
        return session.audience()
                .message("bingo.line-completed", "%points%", Integer.toString(linePoints))
                .replaceText(builder -> builder.matchLiteral("%team%").replacement(teamName));
    }

    public static void show(WorkerMatchSession session, WorkerOutcome outcome) {
        var result = outcome.result();
        var winner = outcome.winner();
        Component winnerMessage =
                winner == null
                        ? null
                        : session.audience()
                                .message(
                                        "bingo.game-winner",
                                        "%points%",
                                        Integer.toString(
                                                result.teamScores().getOrDefault(winner.id(), 0)))
                                .replaceText(
                                        builder ->
                                                builder.matchLiteral("%team%")
                                                        .replacement(
                                                                Component.text(
                                                                        winner.name(),
                                                                        teamColor(winner))));
        Component endTitle = session.audience().message("game.completion-title");
        Component endSubtitle =
                session.manifest()
                                .runtimeRules()
                                .presentation()
                                .messages()
                                .containsKey("game.completion-subtitle")
                        ? session.audience().message("game.completion-subtitle")
                        : session.audience().message("bingo.game-end-subtitle");
        session.audience()
                .forEachOnlineParticipant(
                        (player, snapshot) -> {
                            if (!session.showingResults()) return;
                            // Announce the phase before its sidebar diff on this same connection.
                            try {
                                if (winnerMessage != null) player.sendMessage(winnerMessage);
                                WorkerSessionAudience.showTitle(
                                        player, endTitle, endSubtitle, 1, 20, 1);
                            } finally {
                                if (session.awaitingEventSettlement())
                                    session.recovery().waiting(player, snapshot);
                                else session.audience().showSidebar(player, snapshot);
                            }
                        });
    }
}
