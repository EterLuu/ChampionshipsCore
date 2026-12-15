package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.arena.ArenaGrid;

import java.util.List;

/** Each half has independent bounds, spawn positions and spectator anchors. */
public final class DualTrackPairedVenue extends PairedCopyVenue {
    private final SingleArenaVenue second;

    public DualTrackPairedVenue(
            SingleArenaVenue first, SingleArenaVenue second, ArenaGrid grid, int copyIndex) {
        super(first, grid, copyIndex);
        this.second = second.translated(grid.delta(copyIndex));
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return List.of(this, second);
    }
}
