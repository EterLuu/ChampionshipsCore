package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.Component;

import org.bukkit.Sound;

final class WorkerResultDisplay {
    private WorkerResultDisplay() {}

    static void completion(
            WorkerMatchSession session, PlayerSnapshot player, Component taskName, int points) {
        TeamSnapshot team = session.manifest().teamsById().get(player.teamId());
        Component playerName = Component.text(player.username(), teamColor(team));
        Component completion =
                session.message("bingo.task-completed", "%points%", Integer.toString(points))
                        .replaceText(
                                builder -> builder.matchLiteral("%player%").replacement(playerName))
                        .replaceText(
                                builder -> builder.matchLiteral("%task%").replacement(taskName));
        session.forEachOnlineParticipant(
                (audience, participant) -> {
                    // A region may run this callback after the last claim ended play. Chat
                    // still belongs to that admission. The result screen owns transient cues.
                    MatchState phase = session.state();
                    if (phase != MatchState.RUNNING
                            && phase != MatchState.SETTLING
                            && phase != MatchState.FINISHED) return;
                    audience.sendMessage(completion);
                    if (phase == MatchState.RUNNING
                            && participant.role() == ParticipantRole.PLAYER
                            && player.teamId().equals(participant.teamId())) {
                        audience.sendActionBar(completion);
                        audience.playSound(
                                audience.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.5F);
                    }
                });
    }

    static void lineCompleted(WorkerMatchSession session, PlayerSnapshot player, int linePoints) {
        if (!session.manifest()
                .runtimeRules()
                .presentation()
                .messages()
                .containsKey("bingo.line-completed")) return;
        TeamSnapshot team = session.manifest().teamsById().get(player.teamId());
        Component teamName =
                team == null
                        ? Component.text(player.username())
                        : LegacyText.component(team.name(), teamColor(team));
        Component banner =
                session.message("bingo.line-completed", "%points%", Integer.toString(linePoints))
                        .replaceText(
                                builder -> builder.matchLiteral("%team%").replacement(teamName));
        session.forEachOnlineParticipant(
                (audience, participant) -> {
                    MatchState phase = session.state();
                    if (phase != MatchState.RUNNING
                            && phase != MatchState.SETTLING
                            && phase != MatchState.FINISHED) return;
                    audience.sendMessage(banner);
                    if (phase == MatchState.RUNNING
                            && participant.role() == ParticipantRole.PLAYER
                            && player.teamId().equals(participant.teamId())) {
                        audience.sendActionBar(banner);
                        audience.playSound(
                                audience.getLocation(),
                                Sound.UI_TOAST_CHALLENGE_COMPLETE,
                                0.85F,
                                1.1F);
                    }
                });
    }

    static void show(WorkerMatchSession session, WorkerOutcome outcome) {
        var result = outcome.result();
        var winner = outcome.winner();
        Component winnerMessage =
                winner == null
                        ? null
                        : session.message(
                                        "bingo.game-winner",
                                        "%points%",
                                        Integer.toString(
                                                result.teamScores().getOrDefault(winner.id(), 0)))
                                .replaceText(
                                        builder ->
                                                builder.matchLiteral("%team%")
                                                        .replacement(
                                                                LegacyText.component(
                                                                        winner.name(),
                                                                        teamColor(winner))));
        Component endTitle = session.message("game.completion-title");
        Component endSubtitle =
                session.manifest()
                                .runtimeRules()
                                .presentation()
                                .messages()
                                .containsKey("game.completion-subtitle")
                        ? session.message("game.completion-subtitle")
                        : session.message("bingo.game-end-subtitle");
        Component bar = session.message("game.end-action-bar", "%game%", session.gameName());
        session.forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (!session.showingResults()) return;
                    // Announce the phase before its sidebar diff on this same connection.
                    try {
                        if (winnerMessage != null) player.sendMessage(winnerMessage);
                        player.sendActionBar(bar);
                        WorkerMatchSession.showTitle(player, endTitle, endSubtitle, 1, 20, 1);
                    } finally {
                        if (session.awaitingEventSettlement())
                            session.recovery().waiting(player, snapshot);
                        else session.showSidebar(player, snapshot);
                    }
                });
    }
}
