package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer;
import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer.Source;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Each runner publishes from their entity thread. Readers never touch foreign entities. */
public final class RunnerPositionTracker {
    public record Target(Source source, RunnerPositionSnapshot position) {}

    private record Portal(UUID runner, String world) {}

    private final ConcurrentHashMap<UUID, RunnerPositionSnapshot> live = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Portal, RunnerPositionSnapshot> departures =
            new ConcurrentHashMap<>();

    public void publish(UUID runner, RunnerPositionSnapshot position) {
        live.put(runner, position);
    }

    public void depart(UUID runner, RunnerPositionSnapshot position) {
        departures.put(new Portal(runner, position.world()), position);
        live.remove(runner);
    }

    public void offline(UUID runner) {
        live.remove(runner);
    }

    public Target resolve(UUID runner, String hunterWorld) {
        var current = live.get(runner);
        if (current == null) return new Target(Source.UNAVAILABLE, null);
        var portal = departures.get(new Portal(runner, hunterWorld));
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
