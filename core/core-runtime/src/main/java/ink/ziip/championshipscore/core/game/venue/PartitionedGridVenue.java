package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

import java.util.*;
import java.util.stream.IntStream;

/**
 * One match across generated copies or independently configured cells. Empty cells keep their
 * numbers.
 */
public sealed class PartitionedGridVenue implements VenueLayout permits TeamLaneVenue {
    private final List<SingleArenaVenue> cells;
    private final List<Integer> playable;

    public PartitionedGridVenue(List<SingleArenaVenue> cells, List<Integer> playable) {
        this.cells = List.copyOf(cells);
        this.playable = List.copyOf(playable);
        if (new HashSet<>(playable).size() != playable.size()
                || playable.stream().anyMatch(i -> i < 0 || i >= cells.size()))
            throw new IllegalArgumentException("Invalid physical indices");
    }

    public PartitionedGridVenue(ArenaGrid grid, int count, SingleArenaVenue source) {
        this(
                IntStream.range(0, count).mapToObj(i -> source.translated(grid.delta(i))).toList(),
                IntStream.range(0, count).boxed().toList());
    }

    public PartitionedGridVenue(FourArenaConfig config, SingleArenaVenue source) {
        this(config.getCopyGrid(), FourArenaConfig.ARENA_COUNT, source);
    }

    @Override
    public int subArenaCount() {
        return cells.size();
    }

    @Override
    public List<Integer> playableSubArenaIndices() {
        return playable;
    }

    @Override
    public SubArenaPolicy subArenaPolicy() {
        return SubArenaPolicy.PARTITIONED_GRID;
    }

    @Override
    public void validateSubArenas(List<Integer> selected, int teams) {
        if (selected.isEmpty() || !playable.containsAll(selected))
            throw new IllegalArgumentException("Unavailable sub-arena");
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return active.stream().map(cells::get).toList();
    }
}
