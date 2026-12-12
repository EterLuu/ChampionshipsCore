package ink.ziip.championshipscore.api.rank;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Function;

/**
 * Owns presentation and the most recent visible recap. Invalidation also retires queued broadcasts.
 */
public final class RankPresentation {
    private static final long JOIN_RECAP_WINDOW_MILLIS = 10 * 60 * 1000L;

    private record Recap(String text, long publishedAt) {}

    private volatile Recap latest;
    private final java.util.concurrent.atomic.AtomicLong revision =
            new java.util.concurrent.atomic.AtomicLong();

    void clear() {
        revision.incrementAndGet();
        latest = null;
    }

    long revision() {
        return revision.get();
    }

    void broadcast(
            ChampionshipsCore plugin,
            GameTypeEnum game,
            List<Map.Entry<ChampionshipTeam, Double>> rows,
            long expected) {
        if (revision.get() != expected) return;
        String summary = buildFinalRankingSummary(game, rows);
        String winner =
                rows.isEmpty()
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : rows.getFirst().getKey().getColoredName();
        String points = rows.isEmpty() ? "0" : LegacyText.formatPoints(rows.getFirst().getValue());
        String subtitle =
                MessageTemplate.render(
                        ScoreMessages.RANK_FINAL_SUBTITLE,
                        Map.of("%winner%", winner, "%points%", points));
        var recap = new Recap(summary, System.currentTimeMillis());
        latest = recap;
        CoreMessages.sendMessageToAllPlayers(summary);
        CoreMessages.sendTitleToAllPlayers(ScoreMessages.RANK_FINAL_TITLE, subtitle, 60);
        CoreMessages.playSoundToAllPlayers(org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.8F, 1.1F);
        plugin.getServer()
                .getScheduler()
                .runTaskLater(
                        plugin,
                        () -> {
                            if (latest == recap)
                                CoreMessages.sendActionBarToAllPlayers(
                                        ScoreMessages.RANK_RECAP_HINT_ACTIONBAR);
                        },
                        60L);
    }

    static String renderTeamBoard(List<Map.Entry<ChampionshipTeam, Double>> rows) {
        StringBuilder result = new StringBuilder(ScoreMessages.RANK_TEAM_BOARD_BAR).append("\n");
        for (int i = 0; i < rows.size(); i++) {
            result.append(teamRow(i + 1, rows.get(i))).append("\n");
        }
        return result.toString();
    }

    private static String teamRow(int rank, Map.Entry<ChampionshipTeam, Double> entry) {
        return MessageTemplate.render(
                ScoreMessages.RANK_TEAM_BOARD_ROW,
                Map.of(
                        "%team_rank%", String.valueOf(rank),
                        "%team%", entry.getKey().getColoredName(),
                        "%team_point%", LegacyText.formatPoints(entry.getValue())));
    }

    static String renderPlayerBoard(
            List<Map.Entry<UUID, Double>> rows, Function<UUID, String> playerName) {
        StringBuilder result = new StringBuilder(ScoreMessages.RANK_PLAYER_BOARD_BAR).append("\n");
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            Map.Entry<UUID, Double> entry = rows.get(i);
            result.append(
                            MessageTemplate.render(
                                    ScoreMessages.RANK_PLAYER_BOARD_ROW,
                                    Map.of(
                                            "%player_rank%", String.valueOf(i + 1),
                                            "%player%", playerName.apply(entry.getKey()),
                                            "%player_point%",
                                                    LegacyText.formatPoints(entry.getValue()))))
                    .append("\n");
        }
        return result.toString();
    }

    private String buildFinalRankingSummary(
            GameTypeEnum gameTypeEnum, List<Map.Entry<ChampionshipTeam, Double>> gameLeaderboard) {
        StringBuilder result =
                new StringBuilder(
                                ScoreMessages.RANK_FINAL_BOARD_BAR.replace(
                                        "%game%", gameTypeEnum.toString()))
                        .append("\n");

        int rows = Math.min(4, gameLeaderboard.size());
        for (int i = 0; i < rows; i++) {
            result.append(teamRow(i + 1, gameLeaderboard.get(i))).append("\n");
        }

        result.append(ScoreMessages.RANK_FINAL_RECAP_HINT);
        return result.toString();
    }

    /** Replays the latest round summary on demand, even after the automatic join window. */
    public void sendLatestRankingSummary(Player player) {
        Recap recap = latest;
        if (recap == null || recap.text().isBlank()) {
            player.sendMessage(ScoreMessages.RANK_NO_RECAP);
            return;
        }
        player.sendMessage(recap.text());
        CoreMessages.sendActionBar(player, ScoreMessages.RANK_RECAP_SHOWN);
    }

    /** Replays a recent result to players who disconnected while it was announced. */
    public void replayRecentRankingSummary(Player player) {
        Recap recap = latest;
        if (recap == null
                || System.currentTimeMillis() - recap.publishedAt() > JOIN_RECAP_WINDOW_MILLIS)
            return;
        player.sendMessage(recap.text());
        CoreMessages.sendActionBar(player, ScoreMessages.RANK_TEAMBOARD_HINT);
    }
}
