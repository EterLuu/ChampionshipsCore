package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.spi.game.SubArenaCapable;

import org.bukkit.Location;

import java.util.*;

/** Physical space only. A layout never owns timers, scores or participant identity. */
public sealed interface VenueLayout extends SubArenaCapable
        permits SingleArenaVenue,
                PartitionedGridVenue,
                HubAndTeamPlotsVenue,
                ProceduralCourseVenue,
                RemoteClusterVenue {
    List<SingleArenaVenue> regions(List<Integer> activeSubArenas);

    default List<Integer> resolve(ArenaSelection selection, int teams) {
        var active =
                SubArenaScalingPolicy.resolve(
                        subArenaPolicy(),
                        selection,
                        subArenaCount(),
                        playableSubArenaIndices(),
                        teams);
        validateSubArenas(active, teams);
        return active;
    }

    default Collection<Location> preloadLocations(List<Integer> activeSubArenas) {
        return regions(activeSubArenas).stream()
                .flatMap(region -> region.landings().stream())
                .toList();
    }

    default boolean contains(Location location, List<Integer> activeSubArenas) {
        return location != null
                && regions(activeSubArenas).stream().anyMatch(region -> region.inside(location));
    }

    default Map<Integer, Location> spectatorLocations(List<Integer> active) {
        Map<Integer, Location> result = new LinkedHashMap<>();
        var regions = regions(active);
        for (int i = 0; i < regions.size(); i++) {
            var location = regions.get(i).spectator();
            if (location != null)
                result.put(regions.size() == active.size() ? active.get(i) : i, location);
        }
        return Collections.unmodifiableMap(result);
    }
}
