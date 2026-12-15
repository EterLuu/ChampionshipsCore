package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.spi.game.MatchDriver;

import java.util.*;

/** Worlds and spectator destinations belong exclusively to the worker. */
public record RemoteClusterVenue(MatchDriver.Remote<?> worker) implements VenueLayout {
    public RemoteClusterVenue {
        Objects.requireNonNull(worker);
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return List.of();
    }
}
