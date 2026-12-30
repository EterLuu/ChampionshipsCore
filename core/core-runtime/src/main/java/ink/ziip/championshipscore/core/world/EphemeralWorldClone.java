package ink.ziip.championshipscore.core.world;

import ink.ziip.championshipscore.core.world.template.AnvilGridComposer;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.CellSpec;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.core.world.template.TemplateWorldFormat;
import ink.ziip.championshipscore.core.world.template.TemplateWorldInspector;

import org.bukkit.World;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Only directories created by this service can be mounted or retired through it. */
public final class EphemeralWorldClone {
    private final WorldManager worlds;

    private record Ownership(Object identity) {}

    private final Set<CompletableFuture<String>> creations = new HashSet<>();

    private final Map<String, Ownership> owned = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<CompletableFuture<Void>> deletions = new HashSet<>();

    public EphemeralWorldClone(WorldManager worlds) {
        this.worlds = worlds;
    }

    public static boolean reserved(String name) {
        if (name == null) return false;
        String key = name.toLowerCase(Locale.ROOT);
        return key.startsWith("draft_") || key.startsWith("edit_") || runtime(key);
    }

    public static boolean edit(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).startsWith("edit_");
    }

    public CompletableFuture<String> stageEdit(
            Path source, ink.ziip.championshipscore.spi.world.MapTemplateId id) throws IOException {
        return create(source, id.editWorldName());
    }

    public CompletableFuture<String> stageUpgrade(Path source) throws IOException {
        return create(source, "draft_upgrade_" + UUID.randomUUID().toString().replace("-", ""));
    }

    public static boolean runtime(String name) {
        if (name == null) return false;
        String key = name.toLowerCase(Locale.ROOT);
        return key.startsWith("inst_") || key.startsWith("run_");
    }

    private static String segment(String value) {
        String safe = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "_");
        if (safe.isBlank()) throw new IllegalArgumentException("Missing world component");
        return safe;
    }

    public CompletableFuture<String> run(Path source, String game) throws IOException {
        return create(
                source,
                "run_" + segment(game) + "_" + UUID.randomUUID().toString().substring(0, 8));
    }

    private CompletableFuture<String> create(Path source, String name) throws IOException {
        return stage(name, List.of(new CellSpec(0, source, 0, 0, 0, 0)), false);
    }

    public TemplateWorldFormat.Server serverFormat() {
        return worlds.serverFormat();
    }

    public CompletableFuture<String> stageRuntime(
            String name, List<CellSpec> cells, boolean compatible) throws IOException {
        if (!runtime(name) || !WorldManager.isValidWorldName(name))
            throw new IllegalArgumentException("Invalid runtime name");
        return stage(name, List.copyOf(cells), compatible);
    }

    private CompletableFuture<String> stage(String name, List<CellSpec> cells, boolean compatible)
            throws IOException {
        Path target = worlds.getWorldFolder(name).toPath();
        if (worlds.loaded(name) != null || owned.containsKey(name))
            throw new FileAlreadyExistsException(name);
        boolean linked = compatible && worlds.cloneWithLinks();
        var creation =
                CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                AnvilGridComposer.compose(cells, target, linked);
                                try {
                                    if (name.startsWith("draft_upgrade_")) {
                                        TemplateWorldInspector.normalize(target);
                                        Files.deleteIfExists(target.resolve("level.dat"));
                                        Files.deleteIfExists(target.resolve("level.dat_old"));
                                    } else prepareDimensionRoot(target);
                                    if (!worlds.prepareWorldForFirstLoad(name))
                                        throw new IOException("Clone preparation failed");
                                    owned.put(name, new Ownership(identity(target)));
                                    return name;
                                } catch (IOException | RuntimeException failure) {
                                    deleteTree(target);
                                    throw failure;
                                }
                            } catch (IOException failure) {
                                throw new UncheckedIOException(failure);
                            }
                        });
        creations.removeIf(CompletableFuture::isDone);
        creations.add(creation);
        return creation.copy();
    }

    /**
     * Paper mounts a custom dimension directly under dimensions/minecraft/<name>. Legacy Bukkit
     * templates nest their chunk stores one directory deeper. Only relocate the detached clone,
     * never an authored or published template.
     */
    static void prepareDimensionRoot(Path clone) throws IOException {
        Path dimension = TemplateGeometry.dimensionRoot(clone);
        if (dimension.equals(clone)) return;
        var stores = List.of("region", "entities", "poi");
        for (String store : stores) {
            if (Files.exists(clone.resolve(store), LinkOption.NOFOLLOW_LINKS))
                throw new FileAlreadyExistsException(clone.resolve(store).toString());
        }
        for (String store : stores) {
            Path source = dimension.resolve(store);
            if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS))
                Files.move(source, clone.resolve(store));
        }
    }

    private static Object identity(Path path) throws IOException {
        var attributes =
                Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isDirectory() || attributes.fileKey() == null)
            throw new IOException("Unverifiable clone");
        return attributes.fileKey();
    }

    private Path verified(String name) throws IOException {
        if (!WorldManager.isValidWorldName(name) || !reserved(name) || !owned.containsKey(name))
            throw new IllegalArgumentException("Unowned world");
        Path path = worlds.getWorldFolder(name).toPath();
        if (!identity(path).equals(owned.get(name).identity()))
            throw new IOException("Clone was replaced");
        return path;
    }

    /**
     * Hardlinks are immutable staging only. Paper can write region files even with autosave off.
     */
    public World mount(String name, World.Environment environment) throws IOException {
        verified(name);
        if (worlds.loaded(name) != null) throw new IOException("Already mounted");
        if (!worlds.loadWorld(name, environment, runtime(name)))
            throw new IOException("Clone mount failed");
        return worlds.loaded(name);
    }

    /**
     * Flush chunks, entities and saved data before closing the editor for copying or remounting.
     */
    public Path flushEditor(String name, World world) throws IOException {
        Path root = verified(name);
        if (!edit(name)
                || worlds.loaded(name) != world
                || !world.getPlayers().isEmpty()
                || !root.toRealPath().equals(world.getWorldFolder().toPath().toRealPath()))
            throw new IOException("Not an idle owned editor");
        world.setAutoSave(true);
        world.save(true);
        if (!worlds.saveAndCloseEditor(world) || worlds.loaded(name) != null)
            throw new IOException("Editor did not finish saving");
        return verified(name);
    }

    public CompletableFuture<Void> disposeEphemeralWorld(String name) throws IOException {
        Path root = verified(name);
        World world = worlds.loaded(name);
        if (world != null
                && (worlds.isMainWorld(world)
                        || !world.getWorldFolder().toPath().toRealPath().equals(root.toRealPath())
                        || !worlds.unloadWorld(name, false)))
            throw new IOException("Cannot retire mounted clone");
        verified(name);
        Path retired =
                Files.move(
                        root,
                        root.resolveSibling(".retired-" + UUID.randomUUID()),
                        StandardCopyOption.ATOMIC_MOVE);
        owned.remove(name);
        worlds.forgetPreparation(name);
        deletions.removeIf(task -> task.isDone() && !task.isCompletedExceptionally());
        var deletion =
                CompletableFuture.runAsync(
                        () -> {
                            try {
                                deleteTree(retired);
                            } catch (IOException error) {
                                throw new UncheckedIOException(error);
                            }
                        });
        deletions.add(deletion);
        return deletion;
    }

    void drain() {
        for (var creation : creations) creation.handle((name, error) -> null).join();
        creations.clear();
        for (String name : List.copyOf(owned.keySet())) {
            try {
                disposeEphemeralWorld(name);
            } catch (IOException failure) {
                worlds.reportCleanupFailure(name, failure);
            }
        }
        CompletableFuture.allOf(deletions.toArray(CompletableFuture[]::new)).join();
        deletions.clear();
    }

    // Paper 26.3 persists the dimension UUID separately from level.dat. Copying it
    // prevents the source and a second mount from being loaded at the same time.
    static boolean isWorldIdentity(Path path) {
        return path.endsWith("data/paper/metadata.dat") || path.endsWith("uid.dat");
    }

    private static boolean region(Path path) {
        return path.getFileName().toString().endsWith(".mca")
                && Set.of("region", "entities", "poi")
                        .contains(path.getParent().getFileName().toString());
    }

    public static void copyTemplate(Path source, Path target, boolean link) throws IOException {
        copyTree(source, target, link, Set.of("playerdata", "advancements", "stats"));
    }

    public static void copyMetadata(Path source, Path target) throws IOException {
        copyTree(
                source,
                target,
                false,
                Set.of("playerdata", "advancements", "stats", "region", "entities", "poi"));
    }

    private static void copyTree(Path source, Path target, boolean link, Set<String> excluded)
            throws IOException {
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
                || target.getParent().toRealPath().startsWith(source.toRealPath()))
            throw new IOException("Invalid template");
        Files.createDirectory(target);
        try {
            Files.walkFileTree(
                    source,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult preVisitDirectory(
                                Path path, BasicFileAttributes attrs) throws IOException {
                            if (!path.equals(source)
                                    && excluded.contains(path.getFileName().toString()))
                                return FileVisitResult.SKIP_SUBTREE;
                            if (!path.equals(source))
                                Files.createDirectory(target.resolve(source.relativize(path)));
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFile(Path path, BasicFileAttributes attrs)
                                throws IOException {
                            if (!attrs.isRegularFile()
                                    || isWorldIdentity(path)
                                    || path.endsWith("session.lock"))
                                return FileVisitResult.CONTINUE;
                            Path dest = target.resolve(source.relativize(path));
                            if (link && region(path)) {
                                try {
                                    Files.createLink(dest, path);
                                    return FileVisitResult.CONTINUE;
                                } catch (IOException | UnsupportedOperationException unsupported) {
                                    /* Cross-device copy below. */
                                }
                            }
                            copyWritableFile(path, dest);
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException | RuntimeException failure) {
            deleteTree(target);
            throw failure;
        }
    }

    // Paper opens region files for writing even on a read. Copy bytes into a new
    // file so a read-only published revision cannot make the mount read-only.
    public static void copyWritableFile(Path source, Path destination) throws IOException {
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(input, destination);
        }
    }

    public static void detachRegions(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(EphemeralWorldClone::region).toList()) {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Invalid region");
                Path temp = Files.createTempFile(path.getParent(), ".region-", ".tmp");
                try {
                    try (var output = Files.newOutputStream(temp)) {
                        Files.copy(path, output);
                    }
                    Files.move(
                            temp,
                            path,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        }
    }

    public static void deleteTree(Path root) throws IOException {
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                            throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException error)
                            throws IOException {
                        if (error != null) throw error;
                        Files.delete(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }
}
