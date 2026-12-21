package ink.ziip.championshipscore.bingo.engine;

import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;

import java.util.*;
import java.util.function.IntUnaryOperator;

/**
 * Live card decisions. World adapters project the returned changes onto items and objective
 * trackers.
 */
public final class BingoBoard {
    public enum End {
        WIN,
        CLAIMED,
        EXHAUSTED
    }

    public record Change(List<Integer> cells, int revision, End end) {
        public Change {
            cells = List.copyOf(cells);
        }
    }

    private final BingoScoringEngine scoring;
    private final BingoVariantRules variant;
    private final int size;
    private final Map<Integer, ParallaxOrder> orders = new HashMap<>();
    private final BitSet hidden = new BitSet();
    private final BitSet locked = new BitSet();
    private final BitSet claimed = new BitSet();
    private final SplittableRandom random;

    /** Task replacement epoch, independent of card repaints. */
    private int revision;

    private long displayRevision;
    private BingoResult outcome;
    private End end;

    BingoBoard(
            BingoScoringEngine scoring,
            BingoVariantRules variant,
            int size,
            Set<Integer> teams,
            long seed,
            IntUnaryOperator displayTeam) {
        this.scoring = scoring;
        this.variant = variant;
        this.size = size;
        random = new SplittableRandom(seed);
        if (variant.remix() == BingoRemix.BLIND) hidden.set(0, size);
        if (variant.remix() == BingoRemix.PARALLAX)
            for (int team : teams)
                orders.put(team, new ParallaxOrder(size, seed, displayTeam.applyAsInt(team)));
    }

    public synchronized boolean canAttempt(int team, int cell) {
        return outcome == null
                && end == null
                && cell >= 0
                && cell < size
                && !locked.get(cell)
                && scoring.canAttempt(team, cell);
    }

    /**
     * Versioned observations prevent a slow objective evaluation from claiming a replacement cell.
     */
    public synchronized Optional<ScoringDecision> complete(
            int expectedRevision, int team, UUID player, int cell, long tick) {
        if (expectedRevision != revision || !canAttempt(team, cell)) return Optional.empty();
        var decision = scoring.observe(team, player, cell, tick);
        if (!decision.accepted()) return Optional.empty();
        displayRevision++;
        hidden.clear(cell);
        claimed.set(cell);
        var order = orders.get(team);
        if (order != null) order.settle(cell);
        if (scoring.hasWon(team)) end = End.WIN;
        else if ((variant.mode() == BingoMode.POINTS || variant.mode() == BingoMode.DOMINATION)
                && scoring.boardFullyClaimed()) end = End.CLAIMED;
        else checkFinale();
        return Optional.of(decision);
    }

    private void checkFinale() {
        if (variant.remix() == BingoRemix.FINALE
                && claimed.cardinality() + locked.cardinality() == size) end = End.EXHAUSTED;
    }

    /** Ascending indices make a seeded draw independent of platform collection iteration order. */
    public synchronized Change advance() {
        List<Integer> cells = new ArrayList<>();
        if (outcome != null || end != null) return new Change(cells, revision, end);
        switch (variant.remix()) {
            case BLIND -> {
                if (!hidden.isEmpty()) {
                    int cell =
                            hidden.stream()
                                    .skip(random.nextInt(hidden.cardinality()))
                                    .findFirst()
                                    .orElseThrow();
                    hidden.clear(cell);
                    cells.add(cell);
                }
            }
            case FINALE, VARIATION -> {
                for (int i = 0; i < size; i++) if (!claimed.get(i) && !locked.get(i)) cells.add(i);
                if (variant.remix() == BingoRemix.VARIATION) {
                    if (!cells.isEmpty()) revision++;
                } else {
                    if (!cells.isEmpty()) {
                        int cell = cells.get(random.nextInt(cells.size()));
                        locked.set(cell);
                        cells = List.of(cell);
                    }
                    checkFinale();
                }
            }
            default -> throw new IllegalStateException("Remix has no timer: " + variant.remix());
        }
        if (!cells.isEmpty()) displayRevision++;
        return new Change(cells, revision, end);
    }

    public synchronized End end() {
        return end;
    }

    public synchronized int revision() {
        return revision;
    }

    public synchronized Set<Integer> hidden() {
        return Set.copyOf(hidden.stream().boxed().toList());
    }

    public synchronized Set<Integer> locked() {
        return Set.copyOf(locked.stream().boxed().toList());
    }

    public synchronized int[] displayOrder(int team) {
        var order = orders.get(team);
        return order == null ? null : order.snapshot();
    }

    public synchronized long displayRevision() {
        return displayRevision;
    }

    /** Freeze the score and reveal the canonical layout even on a timeout or draw. */
    public synchronized BingoResult finish() {
        if (outcome == null) {
            outcome = scoring.result();
            orders.values().forEach(ParallaxOrder::reveal);
            displayRevision++;
        }
        return outcome;
    }

    public synchronized boolean finished() {
        return outcome != null;
    }

    public synchronized boolean wonByLines() {
        return end == End.WIN && variant.mode().linesWin() && variant.remix() != BingoRemix.COOP;
    }
}
