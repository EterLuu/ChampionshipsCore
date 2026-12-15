package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.arena.ArenaGrid;

import java.util.*;
import java.util.stream.IntStream;

/** Grid position zero is reserved. The match owns only its occupied plots plus the shared hub. */
public record HubAndTeamPlotsVenue(SingleArenaVenue hub, List<SingleArenaVenue> plots)
        implements VenueLayout {
    public HubAndTeamPlotsVenue {
        plots = List.copyOf(plots);
    }

    public HubAndTeamPlotsVenue(
            SingleArenaVenue hub, ArenaGrid grid, SingleArenaVenue source, int teams) {
        this(
                hub,
                IntStream.rangeClosed(1, teams)
                        .mapToObj(i -> source.translated(grid.delta(i)))
                        .toList());
    }

    public SingleArenaVenue teamPlot(int teamIndex) {
        return plots.get(teamIndex);
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        var all = new ArrayList<>(plots);
        all.addFirst(hub);
        return List.copyOf(all);
    }
}
