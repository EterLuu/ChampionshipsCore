package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;
import java.util.Objects;

/** One validation result for every round, including the roster and actual selected copies. */
public record EventStartSelection(GameTypeEnum game, List<RoundMap> rounds, EventRoster roster) {
    public EventStartSelection {
        Objects.requireNonNull(game);
        Objects.requireNonNull(roster);
        rounds = List.copyOf(rounds);
        if (rounds.isEmpty()) throw new IllegalArgumentException("No rounds for " + game.name());
        if (game.internalArenas()) {
            var locked = rounds.getFirst().arenas();
            for (int i = 1; i < rounds.size(); i++) {
                var target = rounds.get(i);
                if (!locked.equals(target.arenas()))
                    throw new IllegalArgumentException(
                            "Inconsistent arenas round="
                                    + (i + 1)
                                    + " map="
                                    + target.name()
                                    + " arenas="
                                    + target.arenas().indices()
                                    + " expected="
                                    + locked.indices());
            }
        }
    }

    public boolean usesMap(String name) {
        return rounds.stream().anyMatch(target -> name.equalsIgnoreCase(target.name()));
    }

    public boolean usesCopy(String name, int index) {
        return rounds.stream().anyMatch(target -> target.uses(name, index));
    }

    public void verifyArenas(int round, String map, List<Integer> resolved) {
        var expected = rounds.get(round - 1);
        if (!expected.name().equalsIgnoreCase(map) || !expected.arenas().indices().equals(resolved))
            throw new IllegalStateException(
                    "Inconsistent arenas round="
                            + round
                            + " map="
                            + map
                            + " arenas="
                            + resolved
                            + " expected="
                            + expected);
    }
}
