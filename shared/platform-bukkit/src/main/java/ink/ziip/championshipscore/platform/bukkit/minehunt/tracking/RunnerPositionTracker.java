package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer;
import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer.Source;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Each runner publishes from their entity thread. Readers never touch foreign entities. */
public final class RunnerPositionTracker {
    public record Target(Source source, RunnerPositionSnapshot position) {}

    private record Portal(UUID runner, String world) {}

    private final ConcurrentHashMap<UUID, RunnerPositionSnapshot> live = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Portal, RunnerPositionSnapshot> departures =
            new ConcurrentHashMap<>();
    private final Set<UUID> transitioning = ConcurrentHashMap.newKeySet();

    public void publish(UUID runner, RunnerPositionSnapshot position) {
        transitioning.remove(runner);
        live.put(runner, position);
    }

    public void depart(UUID runner, RunnerPositionSnapshot position) {
        departures.put(new Portal(runner, position.world()), position);
        transitioning.add(runner);
        live.remove(runner);
    }

    public void offline(UUID runner) {
        transitioning.remove(runner);
        live.remove(runner);
    }

    public Target resolve(UUID runner, String hunterWorld) {
        var current = live.get(runner);
        var portal = departures.get(new Portal(runner, hunterWorld));
        if (current == null) {
            if (transitioning.contains(runner) && portal != null)
                return new Target(Source.PORTAL, portal);
            return new Target(Source.UNAVAILABLE, null);
        }
        var source = CompassVectorQuantizer.resolve(hunterWorld, current.world(), portal != null);
        return new Target(
                source,
                switch (source) {
                    case LIVE -> current;
                    case PORTAL -> portal;
                    case UNAVAILABLE -> null;
                });
    }
}
