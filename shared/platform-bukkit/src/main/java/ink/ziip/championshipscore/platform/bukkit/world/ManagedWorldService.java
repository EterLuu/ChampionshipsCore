package ink.ziip.championshipscore.platform.bukkit.world;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.world.generation.StructureSaltRandomizer;
import ink.ziip.championshipscore.platform.bukkit.world.lifecycle.CleanGeneration;
import ink.ziip.championshipscore.platform.bukkit.world.lifecycle.ManagedWorldFiles;
import ink.ziip.championshipscore.platform.bukkit.world.lifecycle.WorldLifecycleBackend;
import ink.ziip.championshipscore.platform.bukkit.world.portal.PortalWorldSet;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.World;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.Plugin;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;
import java.util.logging.Level;

/** Global scheduler owns publication, retirement and all server registry mutations. */
public final class ManagedWorldService implements AutoCloseable, Listener {
    private final Plugin plugin;
    private final io.papermc.paper.threadedregions.scheduler.ScheduledTask drainer;
    private final PlatformScheduler scheduler;
    private final WorldLifecycleBackend backend;
    private final ChunkyGenerationScheduler generation;
    private final StructureSaltRandomizer salts;
    private final Map<String, ManagedWorldSlot> slots = new ConcurrentHashMap<>();
    private final Map<WorldTriad, Long> retiring = new HashMap<>();
    // A teleport can target a dimension between backend.mount and publication of the triad.
    private final Map<World, Runnable> entryGuards = new ConcurrentHashMap<>();
    private final Set<String> dirtied = ConcurrentHashMap.newKeySet();
    private final Map<List<String>, List<World>> failedMounts = new HashMap<>();
    private final Path root;
    private final ManagedWorldFiles files;
    private long counter = System.currentTimeMillis();
    private volatile boolean closed;
    private volatile boolean fallback;

    public ManagedWorldService(Plugin plugin, WorldLifecycleBackend backend) {
        this.plugin = plugin;
        this.backend = backend;
        scheduler = new PlatformScheduler(plugin);
        root =
                plugin.getServer()
                        .getWorlds()
                        .getFirst()
                        .getWorldFolder()
                        .toPath()
                        .toAbsolutePath()
                        .normalize()
                        .getParent();
        files =
                new ManagedWorldFiles(
                        root,
                        plugin.getServer().getWorldContainer().toPath(),
                        plugin.getDataFolder().toPath().toAbsolutePath().normalize().getParent());
        backend.installThreadSafeWorldMap();
        generation = new ChunkyGenerationScheduler(plugin);
        salts = new StructureSaltRandomizer(plugin);
        plugin.getServer().getPluginManager().registerEvents(salts, plugin);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        drainer = scheduler.runGlobalTimer(this::drain, 100, 100);
    }

    public boolean needsRestart() {
        return fallback;
    }

    public ManagedWorldSlot register(
            GameType game, WorldBorderSpec spec, LongSupplier seeds, Consumer<World> freeze) {
        if (closed) throw new IllegalStateException("Closed world service");
        String base = game.slotId();
        if (slots.containsKey(base)) throw new IllegalStateException("Duplicate slot " + base);
        AtomicReference<CleanGeneration> reusable;
        try {
            var recovery =
                    files.recoverCold(
                            base, counter, name -> plugin.getServer().getWorld(name) != null);
            counter = recovery.counter();
            reusable = new AtomicReference<>(recovery.reusable());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var slot =
                new ManagedWorldSlot(
                        spec,
                        border -> {
                            var clean = reusable.getAndSet(null);
                            return clean == null
                                    ? build(game, border, seeds, freeze)
                                    : reuseOrBuild(game, clean, border, seeds, freeze);
                        },
                        this::retire,
                        this::markDirty);
        slots.put(base, slot);
        return slot;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        entered(event.getPlayer().getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        entered(event.getPlayer().getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null) entered(event.getTo().getWorld());
    }

    private void entered(World world) {
        var triad = active(world);
        if (triad != null) slots.get(triad.base()).markUsed(triad);
        else if (world != null) {
            var guard = entryGuards.get(world);
            if (guard != null) guard.run();
        }
    }

    private void markDirty(WorldTriad triad) {
        markDirty(triad.base(), triad.generation());
    }

    private synchronized void markDirty(String base, long id) {
        String key = WorldTriad.names(base, id).getFirst();
        if (dirtied.contains(key)) return;
        try {
            files.clearReady(base, id);
            dirtied.add(key);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private synchronized void publishReceipt(WorldTriad triad, CleanGeneration warmed) {
        if (closed) throw new CancellationException();
        try {
            if (dirtied.contains(triad.overworld().getName()))
                files.clearReady(triad.base(), triad.generation());
            else files.writeMountedReady(triad, warmed);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public WorldTriad portalWorlds(World world) {
        for (var slot : slots.values()) {
            var passage = slot.passage(world);
            if (passage != null) return passage.worlds();
        }
        return null;
    }

    public void departing(org.bukkit.entity.Entity entity, org.bukkit.Location from, World to) {
        for (var slot : slots.values()) {
            var passage = slot.passage(from.getWorld());
            if (passage != null && passage.worlds().contains(to)) {
                passage.listener().departing(entity, from, to);
                return;
            }
        }
    }

    public WorldTriad active(World world) {
        for (var slot : slots.values()) {
            var triad = slot.active();
            if (triad != null && triad.contains(world)) return triad;
        }
        return null;
    }

    private CompletableFuture<WorldTriad> build(
            GameType game, WorldBorderSpec spec, LongSupplier seeds, Consumer<World> freeze) {
        long id = ++counter;
        var names = WorldTriad.names(game.slotId(), id);
        var mounted = new ArrayList<World>();
        return mount(
                        game.slotId(),
                        id,
                        scheduler.supplyAsync(seeds::getAsLong),
                        spec,
                        freeze,
                        null,
                        mounted)
                .whenComplete(
                        (v, error) -> {
                            if (error != null && !closed) {
                                fallback = true;
                                retireFailedMounts(names, mounted);
                                plugin.getLogger()
                                        .log(
                                                Level.SEVERE,
                                                "Generation unavailable " + names,
                                                error);
                            }
                        });
    }

    private CompletableFuture<WorldTriad> reuseOrBuild(
            GameType game,
            CleanGeneration clean,
            WorldBorderSpec spec,
            LongSupplier seeds,
            Consumer<World> freeze) {
        String base = game.slotId();
        var names = WorldTriad.names(base, clean.generation());
        var mounted = new ArrayList<World>();
        try {
            // A crash during remount or a radius increase must not certify unfinished work.
            files.clearReady(base, clean.generation());
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        return mount(
                        base,
                        clean.generation(),
                        CompletableFuture.completedFuture(clean.seed()),
                        spec,
                        freeze,
                        clean,
                        mounted)
                .exceptionallyCompose(
                        error -> {
                            if (closed) return CompletableFuture.failedFuture(error);
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Cannot reuse " + names + ", building fresh worlds",
                                            error);
                            retireFailedMounts(names, mounted);
                            return build(game, spec, seeds, freeze);
                        });
    }

    private CompletableFuture<WorldTriad> mount(
            String base,
            long id,
            CompletableFuture<Long> steps,
            WorldBorderSpec spec,
            Consumer<World> freeze,
            CleanGeneration clean,
            List<World> dimensions) {
        var names = WorldTriad.names(base, id);
        for (int i = 0; i < 3; i++) {
            String name = names.get(i);
            var environment = WorldTriad.ENVIRONMENTS.get(i);
            steps =
                    steps.thenCompose(
                            seed ->
                                    scheduler.supplyGlobal(
                                            () -> {
                                                var world =
                                                        mountDimension(
                                                                name,
                                                                environment,
                                                                seed,
                                                                clean != null,
                                                                dimensions);
                                                entryGuards.put(world, () -> markDirty(base, id));
                                                freeze.accept(world);
                                                return seed;
                                            }));
        }
        return steps.thenCompose(
                seed -> {
                    var triad =
                            new WorldTriad(
                                    base,
                                    id,
                                    seed,
                                    dimensions.get(0),
                                    dimensions.get(1),
                                    dimensions.get(2));
                    triad.borders(spec);
                    var prior = clean == null ? new CleanGeneration(id, seed, 0, 0, 0) : clean;
                    return preGenerate(triad, prior.remaining(spec))
                            .thenApply(
                                    ignored -> {
                                        publishReceipt(triad, prior.warmed(spec));
                                        return triad;
                                    });
                });
    }

    private World mountDimension(
            String name,
            World.Environment environment,
            long seed,
            boolean reuse,
            List<World> dimensions) {
        if (closed) throw new CancellationException();
        Path expected = root.resolve(name);
        try {
            if (reuse) {
                if (!files.mountable(name)) throw new IOException("Unsafe remount " + name);
            } else if (!Files.notExists(expected, LinkOption.NOFOLLOW_LINKS)
                    || !Files.notExists(
                            plugin.getServer().getWorldContainer().toPath().resolve(name),
                            LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Occupied world path " + name);
            salts.arm(name);
            try {
                World world = backend.mount(name, environment, seed);
                // Even a failed salt or folder check must leave the world available for draining.
                dimensions.add(world);
                if (!world.getWorldFolder().toPath().toAbsolutePath().normalize().equals(expected)
                        || Files.isSymbolicLink(expected))
                    throw new IOException("Unexpected world folder " + name);
                if (!reuse)
                    Files.writeString(
                            expected.resolve(ManagedWorldFiles.MARKER),
                            name,
                            StandardOpenOption.CREATE_NEW);
                salts.verify(name);
                return world;
            } finally {
                salts.disarm(name);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Persistent Paper maps use the same throttled queue without transferring world ownership. */
    public CompletableFuture<Void> preGenerate(PortalWorldSet worlds, WorldBorderSpec spec) {
        return CompletableFuture.allOf(
                generation.submit(worlds.overworld(), spec.overworldRadius()),
                generation.submit(worlds.nether(), spec.netherRadius()),
                generation.submit(worlds.end(), spec.endRadius()));
    }

    private void retire(WorldTriad old) {
        old.worlds().forEach(entryGuards::remove);
        retiring.put(old, System.nanoTime());
        for (var world : old.worlds()) {
            try {
                generation.cancel(world);
                world.removePluginChunkTickets(plugin);
            } catch (RuntimeException e) {
                fallback = true;
                plugin.getLogger().log(Level.WARNING, "Retirement cleanup deferred", e);
            }
        }
    }

    private void drain() {
        if (closed) return;
        drainFailedMounts();
        for (var entry : List.copyOf(retiring.entrySet())) {
            var old = entry.getKey();
            if (entry.getValue() == Long.MIN_VALUE) continue;
            try {
                if (!old.worlds().stream().allMatch(backend::drained)) {
                    if (System.nanoTime() - entry.getValue() > TimeUnit.MINUTES.toNanos(10))
                        fallback = true;
                    continue;
                }
                if (!backend.close(old.worlds()))
                    throw new IllegalStateException("World close vetoed");
                retiring.remove(old);
                dirtied.remove(old.overworld().getName());
                deleteClosed(WorldTriad.names(old.base(), old.generation()));
            } catch (RuntimeException | LinkageError ex) {
                retiring.put(old, Long.MIN_VALUE);
                fallback = true;
                plugin.getLogger()
                        .log(Level.WARNING, "RETIRING until both slots are idle: " + old.ids(), ex);
            }
        }
    }

    private void retireFailedMounts(List<String> names, List<World> mounted) {
        if (mounted.isEmpty()) return;
        failedMounts.put(names, List.copyOf(mounted));
        for (World world : mounted) {
            entryGuards.remove(world);
            try {
                generation.cancel(world);
            } catch (RuntimeException | LinkageError failure) {
                fallback = true;
                plugin.getLogger().log(Level.WARNING, "Could not cancel world generation", failure);
            }
        }
        dirtied.remove(names.getFirst());

        drainFailedMounts();
    }

    private void drainFailedMounts() {
        for (var entry : List.copyOf(failedMounts.entrySet())) {
            var names = entry.getKey();
            try {
                var worlds =
                        entry.getValue().stream()
                                .filter(w -> plugin.getServer().getWorld(w.getName()) == w)
                                .toList();
                if (!worlds.isEmpty()
                        && (!worlds.stream().allMatch(backend::drained)
                                || !backend.closeFailedMount(worlds))) continue;
                failedMounts.remove(names);
                if (names.stream().noneMatch(n -> plugin.getServer().getWorld(n) != null))
                    deleteClosed(names);
                else fallback = true;
            } catch (RuntimeException | LinkageError error) {
                fallback = true;
                plugin.getLogger()
                        .log(Level.WARNING, "Deferring failed mount cleanup " + names, error);
            }
        }
    }

    private void deleteClosed(List<String> names) {
        scheduler.runAsync(
                () -> {
                    try {
                        files.deleteManaged(names);
                    } catch (IOException failure) {
                        plugin.getLogger()
                                .log(
                                        Level.WARNING,
                                        "Retired generation retained: " + names,
                                        failure);
                    }
                });
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        drainer.cancel();
        HandlerList.unregisterAll(salts);
        HandlerList.unregisterAll(this);
        entryGuards.clear();
        slots.values().forEach(ManagedWorldSlot::stop);
        generation.close();
    }
}
