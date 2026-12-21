package ink.ziip.championshipscore.platform.bukkit.world;

import ink.ziip.championshipscore.platform.bukkit.world.portal.PortalDepartureListener;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * A single writer on the global scheduler, with a volatile active generation for region readers.
 */
public final class ManagedWorldSlot {
    private final Function<WorldBorderSpec, CompletableFuture<WorldTriad>> build;
    private final Consumer<WorldTriad> retire;
    private volatile WorldTriad active;
    private final Consumer<WorldTriad> use;
    private WorldTriad used;

    public synchronized void markUsed(WorldTriad expected) {
        var current = passage;
        if (expected == null
                || expected == used
                || (expected != active && (current == null || current.worlds() != expected)))
            return;
        use.accept(expected);
        used = expected;
    }

    record Passage(WorldTriad worlds, PortalDepartureListener listener) {}

    private volatile Passage passage;

    /** Called on the global thread. A delayed release can only close its own match's passage. */
    public Runnable openPortals(WorldTriad expected, PortalDepartureListener listener) {
        if (!ready() || expected != active)
            throw new IllegalStateException("Generation unavailable for portal travel");
        var current = new Passage(expected, Objects.requireNonNull(listener));
        markUsed(expected);
        passage = current;
        return () -> {
            if (passage == current) passage = null;
        };
    }

    Passage passage(org.bukkit.World world) {
        var current = passage;
        return current != null && current.worlds().contains(world) ? current : null;
    }

    private CompletableFuture<Void> transition;
    private WorldBorderSpec next;
    private boolean stopped;
    private boolean published;

    ManagedWorldSlot(
            WorldBorderSpec spec,
            Function<WorldBorderSpec, CompletableFuture<WorldTriad>> build,
            Consumer<WorldTriad> retire) {
        this(spec, build, retire, ignored -> {});
    }

    ManagedWorldSlot(
            WorldBorderSpec spec,
            Function<WorldBorderSpec, CompletableFuture<WorldTriad>> build,
            Consumer<WorldTriad> retire,
            Consumer<WorldTriad> use) {
        this.use = use;
        this.next = spec;
        this.build = build;
        this.retire = retire;
    }

    public boolean ready() {
        return published && !stopped && active != null && transition == null && passage == null;
    }

    /** Observe the current promotion without creating a generation or acquiring a portal lease. */
    public CompletionStage<Boolean> awaitReady() {
        return transition == null
                ? CompletableFuture.completedFuture(ready())
                : transition.thenApply(ignored -> ready());
    }

    public WorldTriad active() {
        return active;
    }

    public void configure(WorldBorderSpec spec) {
        if (Objects.requireNonNull(spec).equals(next)) return;
        next = spec;
        // Radius changes apply to the next build. Never resize a match or a promotion in flight.
        if (ready()) active.borders(spec);
    }

    public CompletionStage<Void> promote() {
        if (stopped)
            return CompletableFuture.failedFuture(new IllegalStateException("Closed world slot"));
        if (transition != null) return transition.copy();
        try {
            markUsed(active);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        published = false;
        passage = null;
        var before = active;
        var pending = new CompletableFuture<Void>();
        transition = pending;
        buildGeneration()
                .whenComplete(
                        (ready, error) -> {
                            if (stopped) return;
                            transition = null;
                            if (error != null) {
                                pending.completeExceptionally(error);
                                return;
                            }
                            if (before != null
                                    && (before.generation() >= ready.generation()
                                            || !before.base().equals(ready.base())
                                            || !Collections.disjoint(
                                                    before.ids().values(), ready.ids().values()))) {
                                pending.completeExceptionally(
                                        new IllegalStateException("Generation identity conflict"));
                                return;
                            }
                            synchronized (this) {
                                active = ready;
                                used = null;
                            }
                            try {
                                if (before != null) retire.accept(before);
                            } catch (RuntimeException | LinkageError failure) {
                                pending.completeExceptionally(failure);
                                return;
                            }
                            published = true;
                            pending.complete(null);
                        });
        return pending.copy();
    }

    private CompletableFuture<WorldTriad> buildGeneration() {
        try {
            return Objects.requireNonNull(build.apply(next));
        } catch (RuntimeException | LinkageError e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    void stop() {
        stopped = true;
        passage = null;
        if (transition != null) transition.cancel(false);
    }
}
