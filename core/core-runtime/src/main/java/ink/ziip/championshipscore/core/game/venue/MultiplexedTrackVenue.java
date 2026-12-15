package ink.ziip.championshipscore.core.game.venue;

/** Independent match copies occupy exactly the same physical track. No block mutation is safe. */
public final class MultiplexedTrackVenue extends SingleArenaVenue {
    private final int copyIndex;

    public MultiplexedTrackVenue(SingleArenaVenue track, int copyIndex) {
        super(track);
        if (copyIndex < 0) throw new IllegalArgumentException("Negative track index");
        this.copyIndex = copyIndex;
    }

    public int copyIndex() {
        return copyIndex;
    }
}
