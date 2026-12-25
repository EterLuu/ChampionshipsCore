package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Pairing rules shared by the formal 1v1-team games. */
public final class FormalPairingScheduler {
    private static final int MAX_ROUNDS = 9;

    private FormalPairingScheduler() {}

    public static int totalRounds(int teamCount) {
        return teamCount < 2 ? 0 : Math.min(MAX_ROUNDS, teamCount - 1 + teamCount % 2);
    }

    /** Number of rounds that are drawn before any results exist. */
    public static int seededRounds(int teamCount) {
        return (totalRounds(teamCount) + 1) / 2;
    }

    public static List<List<TwoVTwoVector>> roundRobin(List<ChampionshipTeam> teams, int count) {
        return cycle(teams, teams == null ? 0 : Math.min(count, totalRounds(teams.size())));
    }

    static List<List<TwoVTwoVector>> openingDraw(List<ChampionshipTeam> teams, int plannedDraws) {
        int count = teams.size();
        if (plannedDraws > totalRounds(count) && plannedDraws == count - 1 && count % 2 == 0)
            return cycle(teams, plannedDraws);
        return roundRobin(teams, seededRounds(count));
    }

    private static List<List<TwoVTwoVector>> cycle(List<ChampionshipTeam> teams, int count) {
        if (teams == null
                || teams.size() < 2
                || teams.stream().anyMatch(Objects::isNull)
                || new HashSet<>(teams).size() != teams.size()
                || count <= 0) return List.of();
        List<ChampionshipTeam> ring = new ArrayList<>(teams);
        if (ring.size() % 2 != 0) ring.add(null);
        List<List<TwoVTwoVector>> rounds = new ArrayList<>();
        for (int round = 0; round < count; round++) {
            List<TwoVTwoVector> pairs = new ArrayList<>();
            for (int pair = 0; pair < ring.size() / 2; pair++) {
                var first = ring.get(pair);
                var second = ring.get(ring.size() - 1 - pair);
                if (first != null && second != null) pairs.add(new TwoVTwoVector(first, second));
            }
            rounds.add(List.copyOf(pairs));
            ring.add(1, ring.removeLast());
        }
        return List.copyOf(rounds);
    }

    /**
     * Creates one standings round. Teams are ordered by score, then by the supplied list order. A
     * backtracking matching keeps adjacent standings together while guaranteeing no old pair is
     * used again whenever a valid matching exists.
     */
    public static List<TwoVTwoVector> standingsRound(
            List<ChampionshipTeam> teams,
            Map<ChampionshipTeam, Double> scores,
            Set<String> previousOpponents) {
        if (teams == null
                || teams.size() < 2
                || new HashSet<>(teams).size() != teams.size()
                || teams.stream().anyMatch(Objects::isNull)) return List.of();
        List<ChampionshipTeam> ordered = new ArrayList<>(teams);
        Map<ChampionshipTeam, Integer> seedOrder = new HashMap<>();
        for (int i = 0; i < ordered.size(); i++) seedOrder.put(ordered.get(i), i);
        ordered.sort(
                Comparator.comparingDouble((ChampionshipTeam team) -> scores.getOrDefault(team, 0D))
                        .reversed()
                        .thenComparingInt(seedOrder::get));

        var history = previousOpponents == null ? Set.<String>of() : previousOpponents;
        return draw(
                ordered,
                scores,
                history,
                totalRounds(teams.size()) - history.size() / (teams.size() / 2));
    }

    public static ChampionshipTeam bye(List<ChampionshipTeam> teams, List<TwoVTwoVector> pairs) {
        if (teams.size() % 2 == 0) return null;
        var idle = new LinkedHashSet<>(teams);
        for (var pair : pairs) {
            idle.remove(pair.getTeamOne());
            idle.remove(pair.getTeamTwo());
        }
        if (idle.size() != 1) throw new IllegalArgumentException("Incomplete round");
        return idle.getFirst();
    }

    // With no repeat opponents, rounds played is the degree in the opponent graph.
    // Highest degree means fewest byes. Reverse standings breaks ties by score then seed.
    private static List<TwoVTwoVector> draw(
            List<ChampionshipTeam> order,
            Map<ChampionshipTeam, Double> scores,
            Set<String> history,
            int remaining) {
        List<ChampionshipTeam> active = new ArrayList<>(order);
        if (order.size() % 2 != 0) {
            ChampionshipTeam idle = null;
            int mostPlayed = -1;
            for (var team : order.reversed()) {
                int played = 0;
                for (var other : order)
                    if (other != team && history.contains(opponentKey(team, other))) played++;
                if (played > mostPlayed) {
                    mostPlayed = played;
                    idle = team;
                }
            }
            active.remove(idle);
        }
        var result = new ArrayList<TwoVTwoVector>();
        // A locally valid draw can strand the last two rounds in odd cycles. Prove that
        // the remaining rounds fit, but redraw them from the actual standings later.
        boolean found =
                match(
                        active,
                        scores,
                        history,
                        new HashSet<>(),
                        result,
                        () -> {
                            if (remaining <= 1) return true;
                            var next = new HashSet<>(history);
                            rememberOpponents(result, next);
                            return !draw(order, scores, next, remaining - 1).isEmpty();
                        });
        return found ? List.copyOf(result) : List.of();
    }

    private static boolean match(
            List<ChampionshipTeam> ordered,
            Map<ChampionshipTeam, Double> scores,
            Set<String> previous,
            Set<ChampionshipTeam> used,
            List<TwoVTwoVector> result,
            BooleanSupplier feasible) {
        if (used.size() == ordered.size()) return feasible.getAsBoolean();
        ChampionshipTeam first =
                ordered.stream().filter(team -> !used.contains(team)).findFirst().orElse(null);
        if (first == null) return true;
        int firstIndex = ordered.indexOf(first);
        List<ChampionshipTeam> candidates =
                ordered.stream()
                        .filter(
                                team ->
                                        !used.contains(team)
                                                && team != first
                                                && !previous.contains(opponentKey(first, team)))
                        .sorted(
                                Comparator.comparingDouble(
                                                (ChampionshipTeam team) ->
                                                        Math.abs(
                                                                scores.getOrDefault(first, 0D)
                                                                        - scores.getOrDefault(
                                                                                team, 0D)))
                                        .thenComparingInt(
                                                team ->
                                                        Math.abs(
                                                                ordered.indexOf(team)
                                                                        - firstIndex)))
                        .toList();
        for (ChampionshipTeam second : candidates) {
            used.add(first);
            used.add(second);
            result.add(new TwoVTwoVector(first, second));
            if (match(ordered, scores, previous, used, result, feasible)) return true;
            result.removeLast();
            used.remove(first);
            used.remove(second);
        }
        return false;
    }

    public static String opponentKey(ChampionshipTeam first, ChampionshipTeam second) {
        String left = first.getName();
        String right = second.getName();
        return left.compareTo(right) <= 0 ? left + "\u0000" + right : right + "\u0000" + left;
    }

    public static void rememberOpponents(Collection<TwoVTwoVector> pairs, Set<String> target) {
        for (TwoVTwoVector pair : pairs)
            target.add(opponentKey(pair.getTeamOne(), pair.getTeamTwo()));
    }
}
