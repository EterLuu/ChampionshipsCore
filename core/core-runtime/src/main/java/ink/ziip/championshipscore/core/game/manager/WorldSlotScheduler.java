package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Route;

import java.util.*;

/** A predecessor and its acknowledged successor may overlap only on the same formal Bingo slot. */
public final class WorldSlotScheduler {
    public record Claim(Route route, UUID matchId, long epoch) {
        public Claim {
            Objects.requireNonNull(matchId);
            Objects.requireNonNull(route);
            if (epoch <= 0) throw new IllegalArgumentException("Invalid epoch");
        }

        public static Claim from(MatchManifest manifest) {
            return new Claim(
                    new Route(manifest.workerId(), manifest.slotId()),
                    manifest.matchId(),
                    manifest.epoch());
        }
    }

    private final Map<Route, Set<Claim>> owners = new HashMap<>();

    public synchronized boolean available(Route route) {
        return !owners.containsKey(route);
    }

    public synchronized boolean reserve(Claim next, Claim predecessor) {
        var held = owners.get(next.route);
        if (predecessor == null) {
            if (held != null) return false;
            owners.put(next.route, new HashSet<>(Set.of(next)));
            return true;
        }
        return next.route.slotId().equals(GameType.BINGO.slotId())
                && !next.matchId.equals(predecessor.matchId)
                && held != null
                && held.equals(Set.of(predecessor))
                && held.add(next);
    }

    public synchronized void released(Claim claim) {
        var held = owners.get(claim.route);
        if (held != null && held.remove(claim) && held.isEmpty()) owners.remove(claim.route);
    }
}
