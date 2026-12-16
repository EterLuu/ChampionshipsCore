package ink.ziip.championshipscore.platform.bukkit.scheduler;

import org.bukkit.Bukkit;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** Game time only. Frame budgets, leases and transport deadlines use independent clocks. */
public final class ServerTickClock {
    public static final ServerTickClock SERVER = new ServerTickClock(ServerTickClock::currentTick);
    private final LongSupplier source;

    public ServerTickClock(LongSupplier source) {
        this.source = Objects.requireNonNull(source);
    }

    /** Folia's current tick is region-local. Share one global task for the plugin's lifetime. */
    public static ServerTickClock global(PlatformScheduler scheduler) {
        var ticks = new AtomicLong();
        scheduler.runGlobalTimer(ticks::incrementAndGet, 1L, 1L);
        return new ServerTickClock(ticks::get);
    }

    public static long currentTick() {
        if (Bukkit.getServer() != null) {
            try {
                return Integer.toUnsignedLong(Bukkit.getCurrentTick());
            } catch (UnsupportedOperationException
                    | AbstractMethodError
                    | NoSuchMethodError unsupported) {
                // Lightweight server implementations may not expose Paper's tick counter.
            }
        }
        return System.nanoTime() / 50_000_000L;
    }

    public long tick() {
        return source.getAsLong();
    }

    public long millis() {
        return tick() * 50L;
    }

    public long nanos() {
        return tick() * 50_000_000L;
    }
}
