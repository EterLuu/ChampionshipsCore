package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.Component;

final class WorkerResultDisplay {
    private WorkerResultDisplay() {}

    static void show(WorkerMatchSession session, BingoResult result, TeamSnapshot winner) {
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
        Component endSubtitle = session.message("bingo.game-end-subtitle");
        Component bar = session.message("game.end-action-bar", "%game%", session.gameName());
        session.forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (winnerMessage != null) player.sendMessage(winnerMessage);
                    player.sendActionBar(bar);
                    WorkerMatchSession.showTitle(player, endTitle, endSubtitle, 1, 20, 1);
                });
    }
}
