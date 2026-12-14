package ink.ziip.championshipscore.api.rank;

import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** One refresh of the formal leaderboard. Only the rendered player board is limited to ten. */
record RankStandings(
        Board<ChampionshipTeam> teams,
        Board<UUID> players,
        Map<GameTypeEnum, Double> totals,
        Map<GameTypeEnum, Double> weights) {

    /** Registered finale games decide the champion and never alter regular-season ranking data. */
    static final Set<GameTypeEnum> SCORING_GAMES =
            Collections.unmodifiableSet(
                    EnumSet.complementOf(EnumSet.copyOf(FinaleGameRegistry.gameTypes())));

    static double configuredPointMultiple(int round, List<Double> multipliers) {
        if (round < 1 || multipliers == null || round > multipliers.size()) return 0D;
        Double multiplier = multipliers.get(round - 1);
        return multiplier == null ? 0D : multiplier;
    }

    static boolean isScoringGame(@Nullable GameTypeEnum gameTypeEnum) {
        return gameTypeEnum != null && SCORING_GAMES.contains(gameTypeEnum);
    }

    static double rounded(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    static final RankStandings EMPTY =
            new RankStandings(
                    new Board<>(List.of(), Map.of()),
                    new Board<>(List.of(), Map.of()),
                    Map.of(),
                    Map.of());

    record Board<K>(List<Map.Entry<K, Double>> rows, Map<K, Integer> ranks) {
        double points(K key, double fallback) {
            Integer rank = ranks.get(key);
            return rank == null ? fallback : rows.get(rank - 1).getValue();
        }

        private static <K> Board<K> from(Map<K, Score> scores) {
            List<Map.Entry<K, Double>> rows = new ArrayList<>(scores.size());
            scores.forEach((key, score) -> rows.add(Map.entry(key, rounded(score.value))));
            rows.sort(Map.Entry.comparingByValue());
            Collections.reverse(rows);
            Map<K, Integer> ranks = new HashMap<>();
            for (int i = 0; i < rows.size(); i++) ranks.put(rows.get(i).getKey(), i + 1);
            return new Board<>(List.copyOf(rows), Map.copyOf(ranks));
        }
    }

    private static final class Score {
        double value;
    }

    double gameWeight(GameTypeEnum game) {
        return weights.getOrDefault(game, 1D);
    }

    static RankStandings calculate(
            List<ChampionshipTeam> roster,
            List<PlayerPointEntry> entries,
            Map<GameTypeEnum, Integer> order,
            boolean weighted,
            List<Double> multipliers) {
        Map<Integer, Score> teamById = new HashMap<>();
        Map<ChampionshipTeam, Score> teams = new HashMap<>();
        Map<UUID, Score> players = new HashMap<>();
        for (ChampionshipTeam team : roster) {
            Score score = new Score();
            teams.put(team, score);
            teamById.put(team.getId(), score);
            for (UUID id : team.getMembers()) players.put(id, new Score());
        }

        // Keep the original addition order: roster order for normalization, then enum order
        // and database row order for each final score. Rounding only happens after summation.
        Map<Integer, List<PlayerPointEntry>> byTeam = new HashMap<>();
        EnumMap<GameTypeEnum, List<PlayerPointEntry>> byGame = new EnumMap<>(GameTypeEnum.class);
        for (PlayerPointEntry entry : entries) {
            if (entry.getValid() != 1 || !SCORING_GAMES.contains(entry.getGame())) continue;
            byTeam.computeIfAbsent(entry.getTeamId(), ignored -> new ArrayList<>()).add(entry);
            byGame.computeIfAbsent(entry.getGame(), ignored -> new ArrayList<>()).add(entry);
        }
        EnumMap<GameTypeEnum, Score> rawTotals = new EnumMap<>(GameTypeEnum.class);
        for (ChampionshipTeam team : roster) {
            for (PlayerPointEntry entry : byTeam.getOrDefault(team.getId(), List.of())) {
                rawTotals.computeIfAbsent(entry.getGame(), ignored -> new Score()).value +=
                        entry.getPoints();
            }
        }

        EnumMap<GameTypeEnum, Double> totals = new EnumMap<>(GameTypeEnum.class);
        rawTotals.forEach((game, score) -> totals.put(game, score.value));
        EnumMap<GameTypeEnum, Double> weights = new EnumMap<>(GameTypeEnum.class);
        for (var game : byGame.entrySet()) {
            GameTypeEnum type = game.getKey();
            double weight = weight(totals.getOrDefault(type, 0D));
            weights.put(type, weight);
            double multiplier = configuredPointMultiple(order.getOrDefault(type, -1), multipliers);
            for (PlayerPointEntry entry : game.getValue()) {
                double points =
                        weighted ? entry.getPoints() * multiplier * weight : entry.getPoints();
                // A player may have changed teams since the original award.
                Score team = teamById.get(entry.getTeamId());
                if (team != null) team.value += points;
                Score player = players.get(entry.getUuid());
                if (player != null) player.value += points;
            }
        }
        // Equal scores retain the old boards' traversal order, including the difference
        // between inserting teams individually and bulk-loading players before sorting.
        Map<ChampionshipTeam, Score> teamOrder = new ConcurrentHashMap<>();
        teams.forEach(teamOrder::put);
        Map<UUID, Score> playerOrder = new ConcurrentHashMap<>();
        playerOrder.putAll(players);
        return new RankStandings(
                Board.from(teamOrder),
                Board.from(playerOrder),
                Map.copyOf(totals),
                Map.copyOf(weights));
    }

    private static double weight(double total) {
        if (total == 0D) return 1D;
        double weight =
                BigDecimal.valueOf(15000)
                        .divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP)
                        .doubleValue();
        return weight == 0D ? 1D : weight;
    }

    /** The round announcement uses raw points, independent of championship weighting. */
    static List<Map.Entry<ChampionshipTeam, Double>> gameLeaderboard(
            GameTypeEnum game, List<ChampionshipTeam> roster, List<PlayerPointEntry> entries) {
        Map<Integer, Double> points = new HashMap<>();
        for (PlayerPointEntry entry : entries) {
            if (entry.getGame() == game && entry.getValid() == 1)
                points.merge(entry.getTeamId(), entry.getPoints(), Double::sum);
        }
        Map<ChampionshipTeam, Double> scores = new HashMap<>();
        for (ChampionshipTeam team : roster)
            scores.put(team, points.getOrDefault(team.getId(), 0D));
        List<Map.Entry<ChampionshipTeam, Double>> rows = new ArrayList<>(scores.entrySet());
        rows.sort(Map.Entry.<ChampionshipTeam, Double>comparingByValue().reversed());
        return rows;
    }
}
