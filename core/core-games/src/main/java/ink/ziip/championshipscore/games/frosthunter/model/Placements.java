package ink.ziip.championshipscore.games.frosthunter.model;

import java.util.*;

public final class Placements {
    private Placements() {}

    /** Only teams admitted at the attendance cutoff are ranked. */
    public record Result(int team, int living, long wipedAt) {
        public Result {
            if (living < 0 || living > 4 || (living == 0) != (wipedAt >= 0))
                throw new IllegalArgumentException("Inconsistent team result");
        }
    }

    /** The entire team total for addSharedTeamPoints, before splitting over the match roster. */
    public record Placement(int team, int firstRank, int lastRank, double teamTotal) {}

    private static final Comparator<Result> STANDING =
            Comparator.comparingInt(Result::living)
                    .thenComparingLong(r -> r.living == 0 ? r.wipedAt : -1)
                    .reversed();

    public static List<Placement> rank(Collection<Result> results, List<Integer> totals) {
        var sorted = results.stream().sorted(STANDING.thenComparingInt(Result::team)).toList();
        var awards = new ArrayList<Placement>();
        for (int start = 0; start < sorted.size(); ) {
            int end = start;
            long pool = 0;
            while (end < sorted.size()
                    && STANDING.compare(sorted.get(start), sorted.get(end)) == 0) {
                if (end < totals.size()) pool += totals.get(end);
                end++;
            }
            double mean = (double) pool / (end - start);
            for (int i = start; i < end; i++)
                awards.add(new Placement(sorted.get(i).team, start + 1, end, mean));
            start = end;
        }
        return List.copyOf(awards);
    }
}
