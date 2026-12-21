package ink.ziip.championshipscore.protocol.bingo;

import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;

import java.util.*;
import java.util.stream.Stream;

/** Immutable, canonically ordered layouts. Replacement batches are indexed by refresh number. */
public record BingoDeck(
        List<BingoTaskSpec> base,
        Map<Integer, List<BingoTaskSpec>> teams,
        Map<UUID, List<BingoTaskSpec>> players,
        List<List<BingoTaskSpec>> variations) {
    public BingoDeck {
        base = freeze(base);
        teams = freezeCards(teams);
        players = freezeCards(players);
        variations = variations.stream().map(BingoDeck::freeze).toList();
    }

    public static BingoDeck shared(List<BingoTaskSpec> base) {
        return new BingoDeck(base, Map.of(), Map.of(), List.of());
    }

    private static <K extends Comparable<K>> Map<K, List<BingoTaskSpec>> freezeCards(
            Map<K, List<BingoTaskSpec>> cards) {
        var result = new TreeMap<K, List<BingoTaskSpec>>();
        cards.forEach((key, card) -> result.put(key, freeze(card)));
        return Collections.unmodifiableMap(result);
    }

    private static List<BingoTaskSpec> freeze(List<BingoTaskSpec> card) {
        var sorted =
                card.stream().sorted(Comparator.comparingInt(BingoTaskSpec::cellIndex)).toList();
        var ids = new HashSet<String>();
        for (int i = 0; i < sorted.size(); i++) {
            var spec = sorted.get(i);
            if (spec.cellIndex() != i || !ids.add(spec.taskId()))
                throw new IllegalArgumentException(
                        "Card requires contiguous cells and unique task ids");
        }
        return sorted;
    }

    public Stream<List<BingoTaskSpec>> layouts() {
        return Stream.of(
                        Stream.of(base),
                        teams.values().stream(),
                        players.values().stream(),
                        variations.stream())
                .flatMap(stream -> stream);
    }

    public void validate(
            BingoScoringRules scoring,
            int duration,
            Set<Integer> teamIds,
            List<PlayerSnapshot> participants) {
        int size = Math.multiplyExact(scoring.cardWidth(), scoring.cardWidth());
        if (layouts().anyMatch(card -> card.size() != size))
            throw new IllegalArgumentException("Incorrect Bingo card size");
        BingoRemix remix = scoring.variant().remix();
        boolean differential = remix == BingoRemix.DIFFERENTIAL;
        if (!teams.keySet().equals(differential ? teamIds : Set.of()))
            throw new IllegalArgumentException("Unexpected differential teams");
        Set<UUID> expected = new HashSet<>();
        if (differential)
            for (var participant : participants)
                if (participant.role() == ParticipantRole.PLAYER) expected.add(participant.uuid());
        if (!players.keySet().equals(expected))
            throw new IllegalArgumentException("Unexpected differential players");
        int count = remix == BingoRemix.VARIATION ? RemixSchedule.variationCount(duration) : 0;
        if (variations.size() != count)
            throw new IllegalArgumentException("Unexpected number of variation batches");
    }
}
