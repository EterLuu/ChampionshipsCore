package ink.ziip.championshipscore.core.game.venue;

import java.util.List;

/** Seed dimensions share one roster and one match clock. */
public final class BingoVenue extends SingleArenaVenue {
    private final List<SingleArenaVenue> dimensions;

    public BingoVenue(SingleArenaVenue overworld, SingleArenaVenue nether, SingleArenaVenue end) {
        super(overworld);
        dimensions = List.of(overworld, nether, end);
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return dimensions;
    }
}
