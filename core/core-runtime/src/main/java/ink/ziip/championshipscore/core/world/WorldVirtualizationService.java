package ink.ziip.championshipscore.core.world;

import java.util.*;
import java.util.function.*;

/** Main-thread mount registry. World lifetimes are independent of individual runtime copies. */
public final class WorldVirtualizationService {
    private final Predicate<String> loaded, protectedWorld, unload;
    private final LongSupplier seconds;
    private final Map<String, BooleanSupplier> mounts = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> leases = new HashMap<>();
    private final Map<String, Long> idleSince = new HashMap<>();
    private final Set<String> mounting = new HashSet<>();

    WorldVirtualizationService(
            Predicate<String> loaded,
            Predicate<String> protectedWorld,
            Predicate<String> unload,
            LongSupplier seconds) {
        this.loaded = loaded;
        this.protectedWorld = protectedWorld;
        this.unload = unload;
        this.seconds = seconds;
    }

    public void register(String name, BooleanSupplier mount) {
        if (!WorldManager.isValidWorldName(name))
            throw new IllegalArgumentException("Invalid arena name");
        mounts.put(name, mount);
        idleSince.remove(name);
    }

    public Set<String> names() {
        return Set.copyOf(mounts.keySet());
    }

    public void forget(String name) {
        mounts.remove(name);
        idleSince.remove(name);
        leases.remove(name);
    }

    void clear() {
        mounts.clear();
        idleSince.clear();
        leases.clear();
    }

    public boolean ensureWorldLoaded(String name) {
        idleSince.remove(name);
        if (mounting.contains(name)) return false;
        if (loaded.test(name)) return true;
        var mount = mounts.get(name);
        if (mount == null) return false;
        mounting.add(name);
        try {
            return mount.getAsBoolean() && loaded.test(name);
        } finally {
            mounting.remove(name);
        }
    }

    public boolean acquireArenaWorld(String name, String leaseKey) {
        Objects.requireNonNull(leaseKey);
        if (!ensureWorldLoaded(name)) return false;
        leases.computeIfAbsent(name, k -> new HashMap<>()).merge(leaseKey, 1, Math::addExact);
        return true;
    }

    public void releaseArenaWorld(String name, String leaseKey) {
        var keys = leases.get(name);
        if (keys == null) return;
        keys.computeIfPresent(leaseKey, (key, count) -> count == 1 ? null : count - 1);
        if (keys.isEmpty()) {
            leases.remove(name);
            if (mounts.containsKey(name)) idleSince.put(name, seconds.getAsLong());
        }
    }

    public boolean leased(String name) {
        return leases.containsKey(name);
    }

    public void unloadIdle(long timeout) {
        long now = seconds.getAsLong();
        for (String name : names()) {
            if (!loaded.test(name)
                    || leased(name)
                    || mounting.contains(name)
                    || protectedWorld.test(name)) {
                idleSince.remove(name);
                continue;
            }
            if (now - idleSince.computeIfAbsent(name, k -> now) >= timeout && unload.test(name))
                idleSince.remove(name);
        }
    }
}
