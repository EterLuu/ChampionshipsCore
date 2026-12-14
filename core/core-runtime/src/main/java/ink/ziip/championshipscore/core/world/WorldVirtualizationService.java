package ink.ziip.championshipscore.core.world;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Main-thread registry. Only the file operation returned by a stage factory runs on IO. */
public final class WorldVirtualizationService {
    private final Predicate<String> loaded, protectedWorld, unload;
    private final LongSupplier seconds;
    private final Executor io, main;

    private record Mount(
            Supplier<BooleanSupplier> stage, BooleanSupplier mount, Runnable lastRelease) {}

    private final Map<String, Mount> mounts = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> leases = new HashMap<>();
    private final Map<String, Long> idleSince = new HashMap<>();
    private final Map<String, CompletableFuture<Boolean>> replacements = new HashMap<>();
    private final Map<String, CompletableFuture<Void>> mounting = new HashMap<>();

    WorldVirtualizationService(
            Predicate<String> loaded,
            Predicate<String> protectedWorld,
            Predicate<String> unload,
            LongSupplier seconds) {
        this(
                loaded,
                protectedWorld,
                unload,
                seconds,
                ForkJoinPool.commonPool(),
                task -> {
                    throw new IllegalStateException("No main executor");
                });
    }

    WorldVirtualizationService(
            Predicate<String> loaded,
            Predicate<String> protectedWorld,
            Predicate<String> unload,
            LongSupplier seconds,
            Executor io,
            Executor main) {
        this.loaded = loaded;
        this.protectedWorld = protectedWorld;
        this.unload = unload;
        this.seconds = seconds;
        this.io = io;
        this.main = main;
    }

    public void register(String name, BooleanSupplier mount) {
        register(name, null, mount);
    }

    public void register(String name, Supplier<BooleanSupplier> stage, BooleanSupplier mount) {
        if (!WorldManager.isValidWorldName(name))
            throw new IllegalArgumentException("Invalid arena name");
        mounts.put(name, new Mount(stage, mount, null));
        idleSince.remove(name);
    }

    /** Bind an already running, ownership-checked file copy to the same lease and idle registry. */
    public CompletableFuture<Void> registerStaged(
            String name,
            CompletableFuture<String> staged,
            BooleanSupplier mount,
            Runnable lastRelease) {
        if (!WorldManager.isValidWorldName(name) || !EphemeralWorldClone.runtime(name))
            throw new IllegalArgumentException("Invalid runtime name");
        if (mounting(name) || mounts.containsKey(name) || loaded.test(name))
            throw new IllegalStateException("World already registered: " + name);
        var plan = new Mount(null, mount, lastRelease);
        mounts.put(name, plan);
        var pending = new CompletableFuture<Void>();
        mounting.put(name, pending);
        staged.whenCompleteAsync(
                (result, error) -> finish(name, plan, pending, name.equals(result), error), main);
        return pending.copy();
    }

    public void forgetRuntime(String name) {
        if (!EphemeralWorldClone.runtime(name))
            throw new IllegalArgumentException("Not a runtime world");
        forget(name);
        leases.remove(name);
        var pending = mounting.remove(name);
        if (pending != null) pending.cancel(false);
    }

    public Set<String> names() {
        return Set.copyOf(mounts.keySet());
    }

    public void forget(String name) {
        mounts.remove(name);
        idleSince.remove(name);
    }

    void clear() {
        replacements.clear();
        mounts.clear();
        idleSince.clear();
        leases.clear();
        var pending = List.copyOf(mounting.values());
        mounting.clear();
        pending.forEach(f -> f.cancel(false));
    }

    /** Prevent concurrent mounts from observing a partially restored map directory. */
    public boolean reserveReplacement(String name, CompletableFuture<Boolean> operation) {
        if (mounting(name) && replacements.get(name) != operation) return false;
        replacements.put(name, operation);
        return true;
    }

    private boolean replacing(String name) {
        var operation = replacements.get(name);
        if (operation == null) return false;
        if (!operation.isDone()) return true;
        replacements.remove(name);
        return false;
    }

    public boolean mounting(String name) {
        return mounting.containsKey(name) || replacing(name);
    }

    /** Synchronous callers can use a mounted world or an already staged working copy only. */
    public boolean ensureWorldLoaded(String name) {
        if (mounting(name)) return false;
        idleSince.remove(name);
        if (loaded.test(name)) return true;
        var plan = mounts.get(name);
        if (plan == null || plan.stage() != null) return false;
        return !startMount(name, plan).isCompletedExceptionally();
    }

    private CompletableFuture<Void> request(String name) {
        if (replacing(name))
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Map replacement in progress: " + name));
        if (mounting.containsKey(name)) return mounting.get(name);
        if (loaded.test(name)) return CompletableFuture.completedFuture(null);
        var plan = mounts.get(name);
        if (plan == null)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Unknown world: " + name));
        return startMount(name, plan);
    }

    private CompletableFuture<Void> startMount(String name, Mount plan) {
        var pending = new CompletableFuture<Void>();
        mounting.put(name, pending);
        try {
            if (plan.stage() == null) finish(name, plan, pending, true, null);
            else {
                var operation = plan.stage().get();
                CompletableFuture.supplyAsync(operation::getAsBoolean, io)
                        .whenCompleteAsync(
                                (ok, error) ->
                                        finish(name, plan, pending, Boolean.TRUE.equals(ok), error),
                                main);
            }
        } catch (RuntimeException error) {
            finish(name, plan, pending, false, error);
        }
        return pending;
    }

    private void finish(
            String name,
            Mount plan,
            CompletableFuture<Void> pending,
            boolean staged,
            Throwable error) {
        if (mounting.get(name) != pending) return;
        try {
            if (error == null) {
                if (!staged
                        || mounts.get(name) != plan
                        || !plan.mount().getAsBoolean()
                        || !loaded.test(name))
                    throw new IllegalStateException("Cannot mount " + name);
                // Subsequent idle remounts preserve edits to the working copy.
                mounts.replace(name, plan, new Mount(null, plan.mount(), plan.lastRelease()));
            }
        } catch (Throwable failure) {
            error = failure;
        }
        mounting.remove(name, pending);
        if (error == null) pending.complete(null);
        else pending.completeExceptionally(error);
    }

    public ArenaLease acquire(Collection<String> names) {
        var worlds = Set.copyOf(names);
        String key = UUID.randomUUID().toString();
        for (String name : worlds) retain(name, key);
        var ready = new CompletableFuture<Void>();
        var handle =
                new ArenaLease(
                        ready,
                        () -> {
                            worlds.forEach(name -> releaseArenaWorld(name, key));
                            ready.cancel(false);
                        });
        try {
            var requests = worlds.stream().map(this::request).toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(requests)
                    .whenComplete(
                            (unused, error) -> {
                                if (error == null) ready.complete(null);
                                else {
                                    ready.completeExceptionally(error);
                                    handle.close();
                                }
                            });
            return handle;
        } catch (RuntimeException failure) {
            handle.close();
            throw failure;
        }
    }

    public boolean acquireArenaWorld(String name, String key) {
        Objects.requireNonNull(key);
        if (!ensureWorldLoaded(name)) return false;
        retain(name, key);
        return true;
    }

    private void retain(String name, String key) {
        idleSince.remove(name);
        leases.computeIfAbsent(name, k -> new HashMap<>()).merge(key, 1, Math::addExact);
    }

    public void releaseArenaWorld(String name, String key) {
        var keys = leases.get(name);
        if (keys == null) return;
        keys.computeIfPresent(key, (ignored, count) -> count == 1 ? null : count - 1);
        if (keys.isEmpty()) {
            leases.remove(name);
            var plan = mounts.get(name);
            if (plan != null) {
                idleSince.put(name, seconds.getAsLong());
                if (plan.lastRelease() != null) plan.lastRelease().run();
            }
        }
    }

    public boolean leased(String name) {
        return leases.containsKey(name);
    }

    public void unloadIdle(long timeout) {
        unloadIdle(timeout, name -> true);
    }

    void unloadIdle(long timeout, Predicate<String> eligible) {
        long now = seconds.getAsLong();
        for (String name : names()) {
            if (!eligible.test(name)) continue;
            if (!loaded.test(name) || leased(name) || mounting(name) || protectedWorld.test(name)) {
                idleSince.remove(name);
                continue;
            }
            if (now - idleSince.computeIfAbsent(name, k -> now) >= timeout && unload.test(name))
                idleSince.remove(name);
        }
    }
}
