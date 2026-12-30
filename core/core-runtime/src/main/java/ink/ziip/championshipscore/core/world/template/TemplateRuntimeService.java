package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.*;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.CellSpec;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;

/** Main-thread session ownership. Only file staging and deletion run on IO threads. */
public final class TemplateRuntimeService {
    private final MapTemplateStore store;
    private final WorldVirtualizationService registry;
    private final EphemeralWorldClone clones;
    private final Executor main;
    private final Logger logger;
    private final Map<MapTemplateId, Mount> shared = new HashMap<>();
    private final Map<MapTemplateId, Mount> standby = new HashMap<>();
    private final Map<String, Mount> owned = new HashMap<>();
    private final Set<MapTemplateId> warned = new HashSet<>();
    private boolean draining;

    private record Source(
            Path path,
            int revision,
            World.Environment environment,
            int baseX,
            int baseZ,
            boolean compatible) {}

    private record Update(int revision, Runnable applied) {}

    private static final class Mount {
        final String name;
        final List<GridCellBinding> cells;
        final World.Environment environment;
        final CompletableFuture<String> staged;
        boolean retiring;
        Update pending;
        final Map<MapTemplateId, BaseGameConfig> frozen = new HashMap<>();

        Mount(
                String name,
                List<GridCellBinding> cells,
                World.Environment environment,
                CompletableFuture<String> staged) {
            this.name = name;
            this.cells = List.copyOf(cells);
            this.environment = environment;
            this.staged = staged;
        }

        GridCellBinding first() {
            return cells.getFirst();
        }
    }

    public TemplateRuntimeService(
            MapTemplateStore store,
            WorldVirtualizationService registry,
            EphemeralWorldClone clones,
            Executor main,
            Logger logger) {
        this.store = store;
        this.registry = registry;
        this.clones = clones;
        this.main = main;
        this.logger = logger;
    }

    private Source resolve(MapTemplateId id, TemplateConsumptionMode expected) throws IOException {
        var manifest = store.readManifest(id).orElse(null);
        if (manifest == null || manifest.currentRevision() == 0)
            throw new NoSuchFileException("Unpublished template: " + id);
        if (expected != null && manifest.consumptionMode() != expected)
            throw new IllegalArgumentException("Wrong template mode");
        var server = clones.serverFormat();
        boolean compatible = manifest.world().canLink(server);
        if (manifest.world().needsUpgrade(server) && warned.add(id))
            logger.warning(
                    "Detached template copy: "
                            + manifest.world()
                            + " vs "
                            + server
                            + ". Run /cc map upgrade-world "
                            + id.game().commandName()
                            + " "
                            + id.map()
                            + " or /cc map upgrade-world --all");
        return new Source(
                store.revisionWorldDir(id, manifest.currentRevision()),
                manifest.currentRevision(),
                manifest.environment(),
                manifest.baseRegionX(),
                manifest.baseRegionZ(),
                compatible);
    }

    public TemplateInstanceLease acquireNonConsumable(MapTemplateId id) throws IOException {
        var mount = shared.get(id);
        if (mount == null) {
            var source = resolve(id, NON_CONSUMABLE);
            mount = stage(id.instanceWorldName(source.revision()), List.of(id), List.of(source));
            shared.put(id, mount);
            register(mount);
        }
        return acquire(mount);
    }

    public ConsumableWorldLease acquireConsumable(MapTemplateId id) throws IOException {
        return acquireCompositeGrid(id.game(), List.of(id));
    }

    public ConsumableWorldLease acquireCompositeGrid(
            GameTypeEnum game, List<MapTemplateId> roundTemplates) throws IOException {
        var ids = List.copyOf(roundTemplates);
        if (ids.isEmpty() || ids.stream().anyMatch(id -> id.game() != game))
            throw new IllegalArgumentException("Expected maps of one game");
        var first = ids.getFirst();
        Mount mount = ids.size() == 1 ? standby.remove(first) : null;
        if (mount != null) {
            try {
                if (mount.first().revision() != resolve(first, CONSUMABLE).revision()
                        || mount.staged.isCompletedExceptionally()) {
                    retire(mount);
                    mount = null;
                }
            } catch (IOException | RuntimeException failure) {
                retire(mount);
                throw failure;
            }
        }
        if (mount == null) mount = stageRun(ids);
        register(mount);
        return new ConsumableWorldLease(acquire(mount), mount.cells);
    }

    private Mount stageRun(List<MapTemplateId> ids) throws IOException {
        List<Source> sources = new ArrayList<>();
        for (var id : ids) sources.add(resolve(id, CONSUMABLE));
        return stage(
                ids.getFirst().runWorldName(UUID.randomUUID().toString().substring(0, 12)),
                ids,
                sources);
    }

    private Mount stage(String name, List<MapTemplateId> ids, List<Source> sources)
            throws IOException {
        if (draining
                || owned.containsKey(name)
                || registry.names().contains(name)
                || registry.mounting(name))
            throw new IllegalStateException("Unavailable runtime world: " + name);
        List<CellSpec> specs = new ArrayList<>();
        List<GridCellBinding> bindings = new ArrayList<>();
        var environment = sources.getFirst().environment();
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get(i);
            if (source.environment() != environment)
                throw new IllegalArgumentException("Mixed grid environments");
            var origin = AnvilGridComposer.gridCellOrigin(i);
            boolean single = sources.size() == 1;
            var spec =
                    new CellSpec(
                            i,
                            source.path(),
                            source.baseX(),
                            source.baseZ(),
                            single ? source.baseX() : origin.x(),
                            single ? source.baseZ() : origin.z());
            specs.add(spec);
            bindings.add(
                    new GridCellBinding(
                            ids.get(i), spec.deltaBlockX(), spec.deltaBlockZ(), source.revision()));
        }
        var mount =
                new Mount(
                        name,
                        bindings,
                        environment,
                        clones.stageRuntime(
                                name, specs, sources.stream().allMatch(Source::compatible)));
        owned.put(name, mount);
        return mount;
    }

    private void register(Mount mount) {
        try {
            registry.registerStaged(
                            mount.name,
                            mount.staged,
                            () -> {
                                if (mount.retiring || owned.get(mount.name) != mount) return false;
                                try {
                                    return clones.mount(mount.name, mount.environment) != null;
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            },
                            () -> {
                                if (shared.get(mount.first().id()) != mount
                                        || mount.pending != null
                                        || mount.retiring) retire(mount);
                            })
                    .whenComplete(
                            (ignored, error) -> {
                                if (error != null) retire(mount);
                            });
        } catch (RuntimeException error) {
            retire(mount);
            throw error;
        }
    }

    private TemplateInstanceLease acquire(Mount mount) {
        if (mount.retiring || draining) throw new IllegalStateException("Retiring world");
        var first = mount.first();
        var arena = registry.acquire(List.of(mount.name));
        return new TemplateInstanceLease(first.id(), first.revision(), mount.name, arena);
    }

    public boolean inUse(MapTemplateId id) {
        return owned.values().stream()
                .anyMatch(
                        mount ->
                                mount.cells.stream().anyMatch(cell -> cell.id().equals(id))
                                        && (!mount.staged.isDone()
                                                || registry.mounting(mount.name)
                                                || registry.leased(mount.name)));
    }

    /** Include in-flight and standby copies when pruning revision snapshots. */
    public Set<Integer> activeRevisions(MapTemplateId id) {
        Set<Integer> revisions = new HashSet<>();
        for (var mount : owned.values())
            for (var cell : mount.cells)
                if (cell.id().equals(id) && cell.revision() > 0) revisions.add(cell.revision());
        return Set.copyOf(revisions);
    }

    /** Later rounds and additional leases on a busy mount must use its original coordinates. */
    public void preserveMountedDefinition(MapTemplateId id, BaseGameConfig definition) {
        for (var mount : owned.values()) {
            if (mount.cells.stream().anyMatch(cell -> cell.id().equals(id)))
                mount.frozen.computeIfAbsent(
                        id, ignored -> definition.runtimeView(mount.name, 0, 0));
        }
    }

    BaseGameConfig project(String name, GridCellBinding cell, BaseGameConfig definition) {
        var mount = owned.get(name);
        if (mount != null) definition = mount.frozen.getOrDefault(cell.id(), definition);
        var view = definition.runtimeView(name, cell.deltaBlockX(), cell.deltaBlockZ());
        if (cell.id().game() == GameTypeEnum.BuildMart && cell.revision() > 0) {
            try {
                Path assets = store.revisionAssetsDir(cell.id(), cell.revision());
                if (Files.isDirectory(assets)) view.bindRuntimeAssets(assets);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return view;
    }

    public boolean releaseForRename(MapTemplateId id) {
        invalidateStandby(id);
        var mount = shared.get(id);
        if (mount != null && !registry.leased(mount.name)) retire(mount);
        return owned.values().stream()
                .noneMatch(m -> m.cells.stream().anyMatch(cell -> cell.id().equals(id)));
    }

    public OptionalInt pendingRevision(MapTemplateId id) {
        var mount = shared.get(id);
        return mount == null || mount.pending == null
                ? OptionalInt.empty()
                : OptionalInt.of(mount.pending.revision());
    }

    /**
     * The latest publication supersedes any earlier pending callback. New users of a busy shared
     * mount stay on its revision until the final reservation closes.
     */
    public void applyPublishedRevision(MapTemplateId id, int newRevision, Runnable onApplied)
            throws IOException {
        if (newRevision <= 0
                || store.readManifest(id).orElseThrow().currentRevision() != newRevision)
            throw new IllegalArgumentException("Revision is not current");
        Runnable activate =
                () -> {
                    onApplied.run();
                    try {
                        store.pruneUnreferencedRevisions(id, activeRevisions(id));
                    } catch (IOException failure) {
                        logger.log(Level.WARNING, "Cannot prune revisions " + id, failure);
                    }
                };
        invalidateStandby(id);
        var mount = shared.get(id);
        if (mount == null || mount.first().revision() == newRevision) {
            if (mount != null) mount.pending = null;
            activate.run();
            return;
        }
        mount.pending = new Update(newRevision, activate);
        if (!registry.leased(mount.name)) retire(mount);
    }

    public CompletableFuture<String> prestageConsumable(MapTemplateId id) throws IOException {
        var mount = standby.get(id);
        if (mount == null || mount.staged.isCompletedExceptionally()) {
            invalidateStandby(id);
            mount = stageRun(List.of(id));
            standby.put(id, mount);
        }
        return mount.staged.copy();
    }

    public void invalidateStandby(MapTemplateId id) {
        var mount = standby.remove(id);
        if (mount != null) retire(mount);
    }

    /** Called by the arena idle sweep after occupancy and lease checks. */
    public boolean retireIdle(String name) {
        var mount = owned.get(name);
        return mount != null && !registry.leased(name) && retire(mount);
    }

    /** A cancelled unload or a failed rename must not leave a permanently unavailable mount. */
    public void retryRetirements() {
        if (owned.isEmpty()) return;
        for (var mount : List.copyOf(owned.values()))
            if (mount.retiring && !registry.leased(mount.name)) retire(mount);
    }

    private boolean retire(Mount mount) {
        if (owned.get(mount.name) != mount) return false;
        if (!mount.retiring) {
            mount.retiring = true;
            if (!mount.staged.isDone()) {
                mount.staged.whenCompleteAsync((ignored, error) -> retire(mount), main);
                return false;
            }
        }
        if (!mount.staged.isDone() || registry.mounting(mount.name) || registry.leased(mount.name))
            return false;
        if (!mount.staged.isCompletedExceptionally()) {
            try {
                clones.disposeEphemeralWorld(mount.name)
                        .whenComplete(
                                (ignored, error) -> {
                                    if (error != null)
                                        logger.log(
                                                Level.SEVERE, "Cannot delete " + mount.name, error);
                                });
            } catch (IOException failure) {
                logger.log(Level.WARNING, "Cannot retire " + mount.name, failure);
                return false;
            }
        }
        owned.remove(mount.name);
        registry.forgetRuntime(mount.name);
        shared.remove(mount.first().id(), mount);
        standby.remove(mount.first().id(), mount);
        if (!draining && mount.pending != null) mount.pending.applied().run();
        return true;
    }

    /** Cancel queued mounts before waiting for file work. Never wait for a Bukkit task. */
    public void drain() {
        draining = true;
        try {
            for (var mount : List.copyOf(owned.values())) {
                mount.pending = null;
                registry.forgetRuntime(mount.name);
                mount.staged.handle((ignored, error) -> null).join();
                retire(mount);
            }
            owned.clear();
            standby.clear();
            shared.clear();
        } finally {
            draining = false;
        }
    }

    /**
     * A disposable grid makes independent copies of the auxiliary templates, including shared
     * lessons.
     */
    ConsumableWorldLease acquireWithAuxiliaries(
            List<MapTemplateId> rounds, List<MapTemplateId> auxiliary) throws IOException {
        var ids = new ArrayList<>(rounds);
        ids.addAll(auxiliary);
        var first = rounds.getFirst();
        if (ids.stream().anyMatch(id -> id.game() != first.game()))
            throw new IllegalArgumentException("Mixed grid games");
        List<Source> sources = new ArrayList<>();
        for (var id : rounds) sources.add(resolve(id, CONSUMABLE));
        for (var id : auxiliary) sources.add(resolve(id, null));
        var mount =
                stage(
                        first.runWorldName(UUID.randomUUID().toString().substring(0, 12)),
                        ids,
                        sources);
        register(mount);
        return new ConsumableWorldLease(acquire(mount), mount.cells);
    }
}
