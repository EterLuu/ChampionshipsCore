package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.arena.ArenaGrid;

import java.util.List;

/** Two opponents share a translated physical copy. */
public sealed class PairedCopyVenue extends SingleArenaVenue permits DualTrackPairedVenue {
    private final int copyIndex;

    public PairedCopyVenue(SingleArenaVenue source, ArenaGrid grid, int copyIndex) {
        super(source.translated(grid.delta(copyIndex)));
        if (copyIndex < 0) throw new IllegalArgumentException("Negative duel index");
        this.copyIndex = copyIndex;
    }

    public int copyIndex() {
        return copyIndex;
    }

    @Override
    public void validateSubArenas(List<Integer> selected, int teams) {
        if (teams != 2) throw new IllegalArgumentException("Two opponents required");
    }
}
