package ink.ziip.championshipscore.core.world;

import java.util.concurrent.CompletableFuture;

/** One main-thread reservation. Protection starts before staging and lasts until close. */
public final class ArenaLease implements AutoCloseable {
    private final CompletableFuture<Void> ready;
    private Runnable release;

    public ArenaLease(CompletableFuture<Void> ready, Runnable release) {
        this.ready = ready;
        this.release = release;
    }

    public static ArenaLease empty() {
        return new ArenaLease(CompletableFuture.completedFuture(null), () -> {});
    }

    public CompletableFuture<Void> ready() {
        return ready.copy();
    }

    @Override
    public void close() {
        var action = release;
        release = null;
        if (action != null) action.run();
    }
}
