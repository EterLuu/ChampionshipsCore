package ink.ziip.championshipscore.games.buildmart.mechanics;

import ink.ziip.championshipscore.games.buildmart.state.TeamBuildState;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Computes the end-of-game Build Mart awards from the per-team build stats: entrepreneur (most
 * total stars), chef (most completed builds) and quality assurance (highest average stars). Each
 * ranking is sorted descending and excludes teams that scored nothing on that metric, so a sparse
 * round doesn't hand out awards for zero work.
 */
public final class BuildMartScorer {

    private BuildMartScorer() {}

    public static List<Rank> rankByEntrepreneur(Collection<TeamBuildState> states) {
        return ranked(states, TeamBuildState::getTotalStars);
    }

    public static List<Rank> rankByChef(Collection<TeamBuildState> states) {
        return ranked(states, TeamBuildState::getCompletedCount);
    }

    public static List<Rank> rankByQuality(Collection<TeamBuildState> states) {
        return ranked(states, TeamBuildState::averageStars);
    }

    /** Equal metrics share the same one-based competition place. */
    public record Rank(TeamBuildState state, int place) {}

    private static List<Rank> ranked(
            Collection<TeamBuildState> states, ToDoubleFunction<TeamBuildState> metric) {
        List<TeamBuildState> list = new ArrayList<>();
        for (TeamBuildState state : states) {
            if (metric.applyAsDouble(state) > 0) list.add(state);
        }
        list.sort(
                Comparator.comparingDouble(metric)
                        .reversed()
                        .thenComparingInt(s -> s.getTeam().getId())
                        .thenComparing(s -> s.getTeam().getName()));
        List<Rank> ranks = new ArrayList<>();
        int place = 0;
        double previous = 0;
        for (var state : list) {
            double score = metric.applyAsDouble(state);
            if (score != previous) place = ranks.size() + 1;
            ranks.add(new Rank(state, place));
            previous = score;
        }
        return ranks;
    }
}
