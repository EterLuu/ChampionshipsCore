package ink.ziip.championshipscore.api.game.start;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.List;
import java.util.Objects;

/** One validation result for every round, including the roster and actual selected copies. */
public record EventStartSelection(GameTypeEnum game, List<RoundMap> rounds, EventRoster roster) {
    public EventStartSelection {
        Objects.requireNonNull(game);
        Objects.requireNonNull(roster);
        rounds = List.copyOf(rounds);
        if (rounds.isEmpty()) throw new IllegalArgumentException("No rounds for " + game.name());
    }

    public boolean usesMap(String name) {
        return rounds.stream().anyMatch(target -> name.equalsIgnoreCase(target.name()));
    }

    public boolean usesCopy(String name, int index) {
        return rounds.stream().anyMatch(target -> target.uses(name, index));
    }
}
