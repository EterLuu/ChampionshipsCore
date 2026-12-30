package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.persistence.PersistentDataType;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/**
 * One detached dimension at a time. All Bukkit operations and final activation run on the main
 * thread.
 */
public final class TemplateWorldUpgrade {
    private static final int BATCH = 4;
    private final RuntimePlugin plugin;
    private final WorldManager worlds;
    private final MapTemplateStore store;
    private final TemplateWorldFormat.Server server;
    private final CommandSender sender;
    private final Executor tick;
    private final Publication publication;
    private final boolean dryRun;
    private volatile boolean closed;
    private CompletableFuture<MapTemplateStore.Candidate> staging;

    @FunctionalInterface
    public interface Publication {
        Optional<MapTemplateStore.Activation> check(MapTemplateId id) throws IOException;
    }

    public TemplateWorldUpgrade(
            RuntimePlugin plugin, CommandSender sender, boolean dryRun, Publication publication) {
        this.plugin = plugin;
        this.sender = sender;
        worlds = plugin.getWorldManager();
        store = worlds.templates();
        server = worlds.serverFormat();
        this.dryRun = dryRun;
        this.publication = publication;
        tick =
                task -> {
                    if (!closed)
                        plugin.getServer()
                                .getScheduler()
                                .runTask(
                                        plugin,
                                        () -> {
                                            if (!closed) task.run();
                                        });
                };
    }

    public void close() {
        closed = true;
        if (staging != null)
            staging.thenAccept(
                    candidate -> {
                        try {
                            candidate.close();
                        } catch (IOException failure) {
                            plugin.getLogger()
                                    .log(Level.WARNING, "Cannot clean upgrade stage", failure);
                        }
                    });
    }

    public void start(List<MapTemplateId> ids, Runnable done) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (var id : ids) chain = chain.thenComposeAsync(ignored -> new Job(id).run(), tick);
        chain.whenCompleteAsync((ignored, error) -> done.run(), tick);
    }

    private final class Job {
        final MapTemplateId id;
        final String label;
        final Queue<TemplateWorldInspector.Chunk> outdated = new ArrayDeque<>();
        MapTemplateManifest original;
        Path source;
        String clone;

        Job(MapTemplateId id) {
            this.id = id;
            label = id.game().commandName() + " " + id.map();
        }

        CompletableFuture<Void> run() {
            return CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    original = store.readManifest(id).orElseThrow();
                                    source = store.revisionWorldDir(id, original.currentRevision());
                                    return TemplateWorldInspector.inspect(
                                            source,
                                            server.dataVersion(),
                                            chunk -> {
                                                if (!dryRun
                                                        && chunk.dataVersion()
                                                                < server.dataVersion())
                                                    outdated.add(chunk);
                                            });
                                } catch (IOException failure) {
                                    throw new UncheckedIOException(failure);
                                }
                            })
                    .thenComposeAsync(this::upgrade, tick)
                    .handleAsync(
                            (ignored, error) -> {
                                if (clone != null)
                                    try {
                                        worlds.clones().disposeEphemeralWorld(clone);
                                    } catch (IOException failure) {
                                        plugin.getLogger()
                                                .log(
                                                        Level.WARNING,
                                                        "Cannot retire upgrade world",
                                                        failure);
                                    }
                                if (error != null) {
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "World upgrade failed for " + id,
                                                    error);
                                    sender.sendMessage(
                                            MessageConfig.codeText(
                                                    "studio.template.upgrade-failed", label));
                                }
                                return null;
                            },
                            tick);
        }

        Optional<MapTemplateStore.Activation> available() throws IOException {
            return store.readManifest(id).filter(original::equals).isPresent()
                            && !store.hasDraft(id)
                            && worlds.templateRuntime().activeRevisions(id).isEmpty()
                    ? publication.check(id)
                    : Optional.empty();
        }

        CompletableFuture<Void> upgrade(TemplateWorldFormat actual) {
            boolean needs = actual.needsUpgrade(server);
            sender.sendMessage(
                    MessageConfig.codeText(
                            "studio.template.upgrade-status",
                            label,
                            needs ? "NEEDS_UPGRADE" : "UP_TO_DATE",
                            actual.formatVersion(),
                            TemplateWorldFormat.CURRENT,
                            actual.minDataVersion() + ".." + actual.maxDataVersion(),
                            server.dataVersion(),
                            actual.paperWorldVersion(),
                            server.paperWorldVersion()));
            if (dryRun || !needs) return CompletableFuture.completedFuture(null);
            try {
                if (available().isEmpty()) {
                    sender.sendMessage(
                            MessageConfig.codeText("studio.template.upgrade-busy", label));
                    return CompletableFuture.completedFuture(null);
                }
                if (actual.maxDataVersion() > server.dataVersion()
                        || actual.formatVersion() > TemplateWorldFormat.CURRENT
                        || server.paperWorldVersion() > 0
                                && actual.paperWorldVersion() > server.paperWorldVersion())
                    throw new IOException("Refusing world downgrade");
                return worlds.clones()
                        .stageUpgrade(source)
                        .thenComposeAsync(
                                name -> {
                                    clone = name;
                                    try {
                                        World world =
                                                worlds.clones().mount(name, original.environment());
                                        world.setAutoSave(true);
                                        return batch(world)
                                                .thenComposeAsync(ignored -> stage(world), tick);
                                    } catch (IOException failure) {
                                        throw new UncheckedIOException(failure);
                                    }
                                },
                                tick)
                        .thenAcceptAsync(this::install, tick);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        CompletableFuture<Void> batch(World world) {
            if (outdated.isEmpty()) return CompletableFuture.completedFuture(null);
            List<CompletableFuture<Chunk>> requests = new ArrayList<>();
            while (requests.size() < BATCH && !outdated.isEmpty()) {
                var chunk = outdated.remove();
                requests.add(world.getChunkAtAsync(chunk.x(), chunk.z(), false));
            }
            return CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new))
                    .thenComposeAsync(
                            ignored -> {
                                var marker =
                                        new NamespacedKey(plugin, "upgrade_" + UUID.randomUUID());
                                for (var request : requests) {
                                    var chunk =
                                            Objects.requireNonNull(
                                                    request.join(), "Missing existing chunk");
                                    var data = chunk.getPersistentDataContainer();
                                    data.set(marker, PersistentDataType.BYTE, (byte) 1);
                                    data.remove(marker);
                                    world.unloadChunkRequest(chunk.getX(), chunk.getZ());
                                }
                                return batch(world);
                            },
                            tick);
        }

        CompletableFuture<MapTemplateStore.Candidate> stage(World world) {
            Path folder = world.getWorldFolder().toPath();
            world.save();
            if (!worlds.unloadWorld(clone, true))
                throw new IllegalStateException("Upgrade unload failed");
            staging =
                    CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    retainOriginalSlots(source, folder);
                                    TemplateWorldInspector.finishPaperUpgrade(
                                            folder, server.paperWorldVersion());
                                    return store.stageUpgrade(id, original, folder);
                                } catch (IOException failure) {
                                    throw new UncheckedIOException(failure);
                                }
                            });
            return staging;
        }

        void install(MapTemplateStore.Candidate candidate) {
            staging = null;
            try (candidate) {
                var result = candidate.manifest().world();
                if (result.formatVersion() != TemplateWorldFormat.CURRENT
                        || result.needsUpgrade(server)
                        || result.paperWorldVersion() < server.paperWorldVersion())
                    throw new IOException("Incomplete world upgrade: " + result);
                var activation = available();
                if (activation.isEmpty()) {
                    sender.sendMessage(
                            MessageConfig.codeText("studio.template.upgrade-busy", label));
                    return;
                }
                var published = store.publishRevision(candidate, activation.orElseThrow());
                sender.sendMessage(
                        MessageConfig.codeText(
                                "studio.template.upgrade-done",
                                label,
                                published.currentRevision()));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    /** Paper may generate spawn chunks during mount. Never publish them or accept a lost slot. */
    static void retainOriginalSlots(Path source, Path target) throws IOException {
        Path root = TemplateGeometry.dimensionRoot(source);
        for (String kind : List.of("region", "entities", "poi")) {
            Path before = root.resolve(kind), after = target.resolve(kind);
            if (Files.isDirectory(after))
                try (var files = Files.newDirectoryStream(after, "*.mca")) {
                    for (Path file : files) {
                        Path old = before.resolve(file.getFileName());
                        if (Files.notExists(old)) {
                            Files.delete(file);
                            continue;
                        }
                        BitSet keep = slots(old);
                        if (keep.equals(slots(file))) continue;
                        if (keep.isEmpty()) {
                            Files.copy(old, file, StandardCopyOption.REPLACE_EXISTING);
                            continue;
                        }
                        Path temp = Files.createTempFile(after, ".trim-", ".tmp");
                        AnvilRegion.rewrite(file, temp, keep::get, null);
                        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            if (Files.isDirectory(before))
                try (var files = Files.newDirectoryStream(before, "*.mca")) {
                    for (Path file : files) {
                        if (!slots(file).equals(slots(after.resolve(file.getFileName()))))
                            throw new IOException("Lost world data in " + file.getFileName());
                    }
                }
        }
    }

    private static BitSet slots(Path file) throws IOException {
        BitSet result = new BitSet(1024);
        if (Files.size(file) > 0)
            try (var header =
                    new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
                for (int i = 0; i < 1024; i++) if (header.readInt() != 0) result.set(i);
            }
        return result;
    }
}
