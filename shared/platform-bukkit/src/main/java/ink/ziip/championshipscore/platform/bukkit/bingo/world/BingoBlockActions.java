package ink.ziip.championshipscore.platform.bukkit.bingo.world;

import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import org.bukkit.Location;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Short-lived block actions on one Bingo layout. No live player, block or world references. */
public final class BingoBlockActions {
    private record Action(UUID world, int x, int y, int z, long time) {
        Action(Location at, long time) {
            this(at.getWorld().getUID(), at.getBlockX(), at.getBlockY(), at.getBlockZ(), time);
        }

        boolean matches(Location location, double radius) {
            if (!world.equals(location.getWorld().getUID())) return false;
            double dx = x - location.getX(), dy = y - location.getY(), dz = z - location.getZ();
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }
    }

    private final Map<UUID, Action> brushes = new HashMap<>();
    private final Map<UUID, Action> pumpkins = new HashMap<>();
    private final LongSupplier nanos;

    public BingoBlockActions() {
        this(ServerTickClock.SERVER::nanos);
    }

    public BingoBlockActions(LongSupplier nanos) {
        this.nanos = nanos;
    }

    public synchronized void brush(UUID player, Location block) {
        brushes.put(player, new Action(block, nanos.getAsLong()));
    }

    public synchronized boolean completeBrush(UUID player, Location block) {
        var action = brushes.get(player);
        if (action == null || !action.matches(block, 0)) return false;
        brushes.remove(player);
        return nanos.getAsLong() - action.time() <= TimeUnit.SECONDS.toNanos(15);
    }

    public synchronized void placePumpkin(UUID player, Location block) {
        pumpkins.put(player, new Action(block, nanos.getAsLong()));
    }

    public synchronized UUID recentPlacer(Location spawn) {
        long now = nanos.getAsLong();
        pumpkins.values().removeIf(placed -> now - placed.time() > TimeUnit.SECONDS.toNanos(5));
        UUID player = null;
        long age = Long.MAX_VALUE;
        for (var entry : pumpkins.entrySet()) {
            var placed = entry.getValue();
            long elapsed = now - placed.time();
            if (elapsed < age && placed.matches(spawn, 8)) {
                player = entry.getKey();
                age = elapsed;
            }
        }
        return player;
    }

    public synchronized void forget(UUID id) {
        brushes.remove(id);
        pumpkins.remove(id);
    }
}
