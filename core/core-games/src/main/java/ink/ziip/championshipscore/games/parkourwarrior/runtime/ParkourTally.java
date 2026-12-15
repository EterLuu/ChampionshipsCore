package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;

import java.util.*;

/** One immutable reading of checkpoint progress for score calculation, DAILY stars and PAPI. */
public record ParkourTally(
        int mainSections,
        int completedMain,
        int threeStar,
        int fourStar,
        int fiveStar,
        Map<String, Integer> branches) {
    static final ParkourTally EMPTY = new ParkourTally(0, 0, 0, 0, 0, Map.of());

    public ParkourTally {
        branches = Map.copyOf(branches);
    }

    static ParkourTally count(Map<PKWCheckpoint, Integer> progress) {
        int main = 0, completed = 0, three = 0, four = 0, five = 0;
        Map<String, Integer> branches = new HashMap<>();
        for (var entry : progress.entrySet()) {
            var checkpoint = entry.getKey();
            int sections = entry.getValue() + 1;
            switch (checkpoint.getType()) {
                case main -> {
                    main += sections;
                    if (sections == checkpoint.getSubCheckpoints().size()) completed++;
                }
                case sub -> {
                    branches.put(checkpoint.getOriginName(), sections);
                    if (sections >= 1) three++;
                    if (sections >= 2) four++;
                    if (sections >= 3) five++;
                }
                case fin -> {} // The finish changes the multiplier only.
            }
        }
        return new ParkourTally(main, completed, three, four, five, branches);
    }

    public int branch(String name) {
        return branches.getOrDefault(name, 0);
    }

    long stars() {
        return 2L * mainSections + 3L * threeStar + 4L * fourStar + 5L * fiveStar;
    }

    long points(ParkourWarriorConfig config) {
        var scoring = config.games().parkourWarrior().scoring();
        int gradient = scoring.gradient();
        return (long) mainSections * scoring.stars2()
                + tier(threeStar, scoring.stars3(), gradient)
                + tier(fourStar, scoring.stars4(), gradient)
                + tier(fiveStar, scoring.stars5(), gradient);
    }

    /** The n-th checkpoint of one difficulty pays base + (n-1)*gradient. */
    private static long tier(long count, int base, int gradient) {
        return count * base + count * (count - 1) / 2 * gradient;
    }
}
