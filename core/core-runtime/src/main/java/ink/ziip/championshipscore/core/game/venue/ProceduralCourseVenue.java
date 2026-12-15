package ink.ziip.championshipscore.core.game.venue;

import java.util.*;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/** Materialize each generated stage exactly once for this session. */
public record ProceduralCourseVenue(List<SingleArenaVenue> stages) implements VenueLayout {
    public ProceduralCourseVenue {
        stages = List.copyOf(stages);
        if (stages.isEmpty()) throw new IllegalArgumentException("Empty course");
    }

    public ProceduralCourseVenue(int count, IntFunction<SingleArenaVenue> generator) {
        this(IntStream.range(0, count).mapToObj(generator).toList());
    }

    public SingleArenaVenue stage(int index) {
        return stages.get(index);
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return stages;
    }
}
