package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import java.util.concurrent.CompletableFuture;

/** Main-thread handle. Readiness completes after the Bukkit mount. */
public final class TemplateInstanceLease implements AutoCloseable {
    private final MapTemplateId id;
    private final int revision;
    private final String name;
    private final ArenaLease arena;
    private final CompletableFuture<String> ready;

    TemplateInstanceLease(MapTemplateId id, int revision, String name, ArenaLease arena) {
        this.id = id;
        this.name = name;
        this.revision = revision;
        this.arena = arena;
        ready = arena.ready().thenApply(ignored -> name);
    }

    public MapTemplateId id() {
        return id;
    }

    public int revision() {
        return revision;
    }

    public String worldName() {
        return name;
    }

    public CompletableFuture<String> readyWorldName() {
        return ready.copy();
    }

    @Override
    public void close() {
        arena.close();
    }
}
