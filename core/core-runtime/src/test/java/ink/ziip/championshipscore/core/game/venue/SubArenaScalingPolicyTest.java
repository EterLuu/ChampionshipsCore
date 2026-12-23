package ink.ziip.championshipscore.core.game.venue;

import static ink.ziip.championshipscore.core.game.venue.SubArenaScalingPolicy.resolve;
import static ink.ziip.championshipscore.spi.game.SubArenaPolicy.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class SubArenaScalingPolicyTest {
    @Test
    void everyRosterSizeUsesTheMinimumGridAndOneLanePerTeam() {
        for (int teams = 1; teams <= 16; teams++) {
            for (int n : List.of(1, 2, 4, 8)) {
                var all = IntStream.range(0, n).boxed().toList();
                var expected = all.subList(0, 1 + (teams - 1) / (16 / n));
                assertEquals(expected, resolve(PARTITIONED_GRID, ArenaSelection.auto(), n, teams));
                assertEquals(all, resolve(PARTITIONED_GRID, ArenaSelection.all(), n, teams));
            }
            var partial = List.of(1, 3);
            assertEquals(
                    teams <= 8 ? List.of(1) : partial,
                    resolve(PARTITIONED_GRID, ArenaSelection.auto(), 4, partial, teams));
            assertEquals(
                    IntStream.range(0, teams).boxed().toList(),
                    resolve(TEAM_LANE, ArenaSelection.auto(), 16, teams));
            for (var policy : List.of(TEAM_LANE, PARTITIONED_GRID)) {
                assertEquals(
                        List.of(0, 1, 2, 3),
                        resolve(policy, ArenaSelection.all(), 4, partial, teams));
                assertEquals(
                        List.of(3, 0),
                        resolve(policy, ArenaSelection.parse("4,1"), 4, partial, teams));
            }
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> resolve(PARTITIONED_GRID, ArenaSelection.auto(), 4, List.of(), 2));
        assertEquals(List.of(0), resolve(NONE, ArenaSelection.auto(), 1, 16));
    }

    @Test
    void boundsLandingsAndSpectatorChoicesUseOnlyTheSelectedPhysicalCells() {
        var grid = new RowArenaGrid(new Vector(), new Vector(100, 0, 0));
        var source =
                new SingleArenaVenue(
                        List.of(new Location(null, 2, 0, 0)),
                        new Location(null, 3, 0, 0),
                        at -> Math.abs(at.getX()) <= 5);
        var venue = new PartitionedGridVenue(grid, 4, source);
        var active = venue.resolve(ArenaSelection.parse("4,2"), 2);
        assertEquals(List.of(3, 1), new ArrayList<>(venue.spectatorLocations(active).keySet()));
        assertEquals(
                List.of(302, 303, 102, 103),
                venue.preloadLocations(active).stream().map(Location::getBlockX).toList());
        for (int i = 0; i < 4; i++)
            assertEquals(
                    active.contains(i), venue.contains(new Location(null, i * 100, 0, 0), active));
        var lanes = new TeamLaneVenue(grid, 2, source);
        assertThrows(IllegalArgumentException.class, () -> lanes.resolve(ArenaSelection.auto(), 3));
        assertThrows(
                IllegalArgumentException.class, () -> lanes.resolve(ArenaSelection.parse("1"), 2));
        assertEquals(Map.of("a", 1, "b", 0), lanes.assign(List.of("a", "b"), List.of(1, 0)));
        var hub = new HubAndTeamPlotsVenue(source, grid, source, 2);
        assertEquals(103, hub.teamPlot(0).spectator().getBlockX());
        assertEquals(203, hub.teamPlot(1).spectator().getBlockX());
    }

    @Test
    void automaticLaneSelectionRejectsShortageBeforeAssignment() {
        assertThrows(
                IllegalArgumentException.class,
                () -> resolve(TEAM_LANE, ArenaSelection.auto(), 4, 5));
        assertEquals(List.of(0, 1, 2, 3, 4), resolve(TEAM_LANE, ArenaSelection.auto(), 8, 5));
    }
}
