package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

import java.util.*;
import java.util.stream.IntStream;

/** Lane assignment follows roster order, including a reordered explicit selection. */
public final class TeamLaneVenue extends PartitionedGridVenue {
    public TeamLaneVenue(ArenaGrid grid, int count, SingleArenaVenue source) {
        super(grid, count, source);
    }

    public TeamLaneVenue(List<SingleArenaVenue> lanes) {
        super(lanes, IntStream.range(0, lanes.size()).boxed().toList());
    }

    @Override
    public SubArenaPolicy subArenaPolicy() {
        return SubArenaPolicy.TEAM_LANE;
    }

    @Override
    public void validateSubArenas(List<Integer> selected, int teams) {
        super.validateSubArenas(selected, teams);
        if (selected.size() < teams) throw new IllegalArgumentException("Insufficient team lanes");
    }

    public <T> Map<T, Integer> assign(List<T> teams, List<Integer> active) {
        return assign(teams, active, false);
    }

    public <T> Map<T, Integer> assign(List<T> teams, List<Integer> active, boolean share) {
        validateSubArenas(active, share ? active.size() : teams.size());
        Map<T, Integer> lanes = new LinkedHashMap<>();
        for (int i = 0; i < teams.size(); i++)
            if (lanes.put(teams.get(i), active.get(i % active.size())) != null)
                throw new IllegalArgumentException("Duplicate team");
        return Map.copyOf(lanes);
    }
}
