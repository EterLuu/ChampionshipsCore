package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.core.world.EphemeralWorldClone.deleteTree;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest.Bounds;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** One writer per server. Published directories are immutable, including across rollback. */
public final class MapTemplateStore {
    private final Path root;
    private final PluginPaths paths;

    public MapTemplateStore(Path dataFolder) {
        paths = PluginPaths.of(dataFolder);
        root = paths.templatesDir();
    }

    /** Migration fallback only for legacy snapshots. Never clone a loaded dimension or a draft. */
    Path legacyWorld(MapTemplateId id) throws IOException {
        Path maps = paths.legacyMapsDir();
        for (String name : List.of(id.gameSlug() + "_" + id.map(), id.map())) {
            Path source = maps.resolve(name);
            if (Files.isDirectory(source, NOFOLLOW_LINKS)) return source;
        }
        throw new NoSuchFileException("No published or legacy template for " + id);
    }

    private Path checked(Path path) throws IOException {
        for (Path p = path; p != null; p = p.getParent()) {
            if (Files.isSymbolicLink(p)) throw new IOException("Unexpected template link: " + p);
            if (p.equals(root)) break;
        }
        return path;
    }

    private Path directory(MapTemplateId id) throws IOException {
        return checked(root.resolve(id.gameSlug()).resolve(id.map()));
    }

    public boolean exists(MapTemplateId id) throws IOException {
        return Files.exists(directory(id), NOFOLLOW_LINKS);
    }

    public Path revisionDir(MapTemplateId id, int number) throws IOException {
        if (number <= 0) throw new IllegalArgumentException("Expected published revision");
        return checked(directory(id).resolve("revisions/rev_" + number));
    }

    public Path revisionWorldDir(MapTemplateId id, int number) throws IOException {
        return checked(revisionDir(id, number).resolve("world"));
    }

    public Path revisionConfigFile(MapTemplateId id, int number) throws IOException {
        return checked(revisionDir(id, number).resolve("map.yml"));
    }

    public Path revisionAssetsDir(MapTemplateId id, int number) throws IOException {
        return checked(revisionDir(id, number).resolve("assets"));
    }

    public Path currentWorldDir(MapTemplateId id) throws IOException {
        int number = readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
        if (number == 0) throw new NoSuchFileException("Unpublished template: " + id);
        return revisionWorldDir(id, number);
    }

    private MapTemplateManifest read(Path file) throws IOException {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(checked(file).toFile());
            return MapTemplateManifest.parse(yaml);
        } catch (InvalidConfigurationException | RuntimeException e) {
            throw new IOException("Invalid manifest: " + file, e);
        }
    }

    public Optional<MapTemplateManifest> readManifest(MapTemplateId id) throws IOException {
        Path file = directory(id).resolve("manifest.yml");
        if (Files.notExists(file, NOFOLLOW_LINKS)) return Optional.empty();
        var manifest = read(file);
        if (manifest.game() != id.game() || !manifest.map().equals(id.map()))
            throw new IOException("Template identity mismatch");
        return Optional.of(manifest);
    }

    public boolean hasPublishedRevision(MapTemplateId id) throws IOException {
        int n = readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
        return n > 0 && Files.isDirectory(revisionWorldDir(id, n), NOFOLLOW_LINKS);
    }

    private static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, REPLACE_EXISTING);
        }
    }

    private static void write(Path dir, MapTemplateManifest manifest) throws IOException {
        Path temp = Files.createTempFile(dir, ".manifest-", ".tmp");
        try {
            manifest.yaml().save(temp.toFile());
            replace(temp, dir.resolve("manifest.yml"));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void snapshot(Path stage, Path world, Path config, Path assets)
            throws IOException {
        EphemeralWorldClone.copyTemplate(world, stage.resolve("world"), false);
        if (config != null) {
            if (!Files.isRegularFile(config, NOFOLLOW_LINKS))
                throw new IOException("Missing map config");
            Files.copy(config, stage.resolve("map.yml"));
        }
        if (assets != null) {
            if (!Files.isDirectory(assets, NOFOLLOW_LINKS)
                    || stage.toRealPath().startsWith(assets.toRealPath()))
                throw new IOException("Invalid asset directory");
            try (var paths = Files.walk(assets)) {
                for (Path p : (Iterable<Path>) paths::iterator) {
                    if (Files.isSymbolicLink(p)) throw new IOException("Unexpected asset link");
                    Files.copy(
                            p,
                            stage.resolve("assets").resolve(assets.relativize(p)),
                            COPY_ATTRIBUTES,
                            NOFOLLOW_LINKS);
                }
            }
        }
    }

    private static Map<Integer, Path> revisions(Path dir) throws IOException {
        Map<Integer, Path> result = new HashMap<>();
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return result;
        try (var paths = Files.newDirectoryStream(dir, "rev_*")) {
            for (Path p : paths) {
                String name = p.getFileName().toString();
                if (name.matches("rev_[1-9][0-9]{0,8}") && Files.isDirectory(p, NOFOLLOW_LINKS))
                    result.put(Integer.parseInt(name.substring(4)), p);
            }
        }
        return result;
    }

    public synchronized int nextRevision(MapTemplateId id) throws IOException {
        int old = readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
        return Math.incrementExact(
                Math.max(
                        old,
                        revisions(checked(directory(id).resolve("revisions"))).keySet().stream()
                                .mapToInt(Integer::intValue)
                                .max()
                                .orElse(0)));
    }

    public synchronized MapTemplateManifest publishRevision(
            MapTemplateId id,
            Path sourceWorldDir,
            @Nullable Path sourceMapConfig,
            @Nullable Path sourceAssetsDir,
            TemplateConsumptionMode mode,
            World.Environment environment,
            int baseRegionX,
            int baseRegionZ,
            @Nullable Bounds bounds)
            throws IOException {
        return publishRevision(
                id,
                sourceWorldDir,
                sourceMapConfig,
                sourceAssetsDir,
                mode,
                environment,
                baseRegionX,
                baseRegionZ,
                bounds,
                manifest -> {});
    }

    @FunctionalInterface
    public interface Activation {
        void apply(MapTemplateManifest manifest) throws IOException;
    }

    /** Preserve the old pointer and draft if installation of the live configuration fails. */
    public synchronized MapTemplateManifest publishRevision(
            MapTemplateId id,
            Path sourceWorldDir,
            @Nullable Path sourceMapConfig,
            @Nullable Path sourceAssetsDir,
            TemplateConsumptionMode mode,
            World.Environment environment,
            int baseRegionX,
            int baseRegionZ,
            @Nullable Bounds bounds,
            Activation activation)
            throws IOException {
        Path dir = directory(id);
        draftDir(id); // Validate the pointer before committing any publication.
        var previous = readManifest(id);
        int old = previous.map(MapTemplateManifest::currentRevision).orElse(0);
        Files.createDirectories(checked(dir.resolve("revisions")));
        int next = nextRevision(id);
        var manifest =
                new MapTemplateManifest(
                        1,
                        id.game(),
                        id.map(),
                        mode,
                        environment,
                        next,
                        old,
                        System.currentTimeMillis(),
                        baseRegionX,
                        baseRegionZ,
                        bounds);
        Path destination = revisionDir(id, next);
        Path stage = Files.createDirectory(dir.resolve(".staging-" + UUID.randomUUID()));
        try {
            snapshot(stage, sourceWorldDir, sourceMapConfig, sourceAssetsDir);
            manifest.yaml().save(stage.resolve("revision.yml").toFile());
            Files.move(stage, destination, ATOMIC_MOVE);
            try {
                write(dir, manifest);
            } catch (IOException failure) {
                deleteTree(destination);
                throw failure;
            }
            try {
                activation.apply(manifest);
            } catch (IOException | RuntimeException failure) {
                if (previous.isPresent()) write(dir, previous.get());
                else Files.delete(dir.resolve("manifest.yml"));
                deleteTree(destination);
                throw failure;
            }
            discardDraft(id);
            return manifest;
        } finally {
            if (Files.exists(stage, NOFOLLOW_LINKS)) deleteTree(stage);
        }
    }

    /** Only a local, generated relative pointer may select a draft generation. */
    private Path generation(Path draft) throws IOException {
        if (!Files.isSymbolicLink(draft)) return draft;
        Path target = Files.readSymbolicLink(draft);
        if (!target.toString().matches("[.]draft-[0-9a-f-]{36}"))
            throw new IOException("Invalid draft pointer");
        return checked(draft.resolveSibling(target));
    }

    public Path draftDir(MapTemplateId id) throws IOException {
        Path draft = directory(id).resolve("draft");
        generation(draft);
        return draft;
    }

    private Path draftEntry(MapTemplateId id, String entry) throws IOException {
        Path path = draftDir(id).resolve(entry);
        if (Files.isSymbolicLink(path)) throw new IOException("Invalid draft entry: " + path);
        return path;
    }

    public Path draftConfigFile(MapTemplateId id) throws IOException {
        return draftEntry(id, "map.yml");
    }

    public Path draftAssetsDir(MapTemplateId id) throws IOException {
        return draftEntry(id, "assets");
    }

    public synchronized boolean hasDraft(MapTemplateId id) throws IOException {
        return Files.isRegularFile(draftConfigFile(id), NOFOLLOW_LINKS)
                || Files.isDirectory(draftEntry(id, "world"), NOFOLLOW_LINKS);
    }

    public synchronized void saveDraftConfig(MapTemplateId id, Path mapYml) throws IOException {
        if (!Files.isRegularFile(mapYml, NOFOLLOW_LINKS))
            throw new IOException("Missing draft document");
        Path target = draftConfigFile(id);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".map-", ".tmp");
        try {
            Files.copy(mapYml, temp, REPLACE_EXISTING);
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public record Definition(Path configFile, Path assetsDir) {}

    public synchronized Definition activeDefinition(MapTemplateId id) throws IOException {
        int current = readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
        if (current > 0 && Files.isRegularFile(revisionConfigFile(id, current), NOFOLLOW_LINKS))
            return new Definition(revisionConfigFile(id, current), revisionAssetsDir(id, current));
        return new Definition(draftConfigFile(id), draftAssetsDir(id));
    }

    public Path activeConfigFile(MapTemplateId id) throws IOException {
        return activeDefinition(id).configFile();
    }

    public Path activeAssetsDir(MapTemplateId id) throws IOException {
        return activeDefinition(id).assetsDir();
    }

    public List<String> listMaps(GameTypeEnum game) throws IOException {
        return listMaps(
                game,
                (name, error) ->
                        java.util.logging.Logger.getLogger(MapTemplateStore.class.getName())
                                .log(
                                        java.util.logging.Level.WARNING,
                                        "Skipping invalid template " + name,
                                        error));
    }

    public synchronized List<String> listMaps(
            GameTypeEnum game, java.util.function.BiConsumer<String, Exception> onInvalid)
            throws IOException {
        Path dir = checked(root.resolve(MapTemplateId.gameDirectory(game)));
        if (!Files.isDirectory(dir)) return List.of();
        List<String> names = new ArrayList<>();
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (name.startsWith("_")
                        || name.startsWith(".")
                        || !Files.isDirectory(entry, NOFOLLOW_LINKS)) continue;
                try {
                    var id = new MapTemplateId(game, name);
                    if (Files.isRegularFile(activeConfigFile(id), NOFOLLOW_LINKS)) names.add(name);
                } catch (IOException | IllegalArgumentException e) {
                    onInvalid.accept(name, e);
                }
            }
        }
        names.sort(Comparator.naturalOrder());
        return List.copyOf(names);
    }

    public boolean wasRenamed(MapTemplateId id) throws IOException {
        int current = readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
        if (current == 0) return false;
        Path original = checked(revisionDir(id, current).resolve("revision.yml"));
        return Files.isRegularFile(original, NOFOLLOW_LINKS)
                && !read(original).map().equals(id.map());
    }

    public synchronized boolean deleteTemplate(MapTemplateId id) throws IOException {
        Path dir = directory(id);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false;
        Path retired = dir.resolveSibling(".deleted-" + UUID.randomUUID());
        Files.move(dir, retired, ATOMIC_MOVE);
        deleteTree(retired);
        return true;
    }

    /** Atomically switch a relative link so readers never see a partially replaced directory. */
    public synchronized void saveDraft(
            MapTemplateId id,
            Path sourceWorldDir,
            @Nullable Path sourceMapConfig,
            @Nullable Path sourceAssetsDir,
            int basedOnRevision)
            throws IOException {
        if (basedOnRevision < 0) throw new IllegalArgumentException("Negative draft revision");
        Path dir = Files.createDirectories(directory(id));
        Path draft = draftDir(id);
        Path old = generation(draft);
        Path stage = Files.createDirectory(dir.resolve(".draft-" + UUID.randomUUID()));
        Path pointer = dir.resolve(".staging-" + UUID.randomUUID());
        boolean installed = false;
        try {
            snapshot(stage, sourceWorldDir, sourceMapConfig, sourceAssetsDir);
            var meta = new YamlConfiguration();
            meta.set("based-on-revision", basedOnRevision);
            meta.set("saved-at", System.currentTimeMillis());
            meta.save(stage.resolve("draft-meta.yml").toFile());
            Files.createSymbolicLink(pointer, stage.getFileName());
            // An initial config-only draft may still be a real directory.
            if (old.equals(draft) && Files.isDirectory(draft, NOFOLLOW_LINKS)) {
                old = dir.resolve(".draft-" + UUID.randomUUID());
                Files.move(draft, old, ATOMIC_MOVE);
                try {
                    replace(pointer, draft);
                } catch (IOException failure) {
                    Files.move(old, draft, ATOMIC_MOVE);
                    throw failure;
                }
            } else replace(pointer, draft);
            installed = true;
            if (!old.equals(draft) && Files.exists(old, NOFOLLOW_LINKS)) deleteTree(old);
        } finally {
            Files.deleteIfExists(pointer);
            if (!installed) deleteTree(stage);
        }
    }

    public synchronized boolean discardDraft(MapTemplateId id) throws IOException {
        Path draft = draftDir(id);
        if (Files.notExists(draft, NOFOLLOW_LINKS)) return false;
        Path old = generation(draft);
        if (!old.equals(draft)) Files.delete(draft);
        if (Files.exists(old, NOFOLLOW_LINKS)) deleteTree(old);
        return true;
    }

    /**
     * Swap the two pointers, restoring the selected snapshot's metadata. A second call undoes the
     * swap.
     */
    public synchronized Optional<MapTemplateManifest> rollbackRevision(MapTemplateId id)
            throws IOException {
        var current = readManifest(id).orElse(null);
        if (current == null || current.previousRevision() == 0) return Optional.empty();
        int previous = current.previousRevision();
        if (!Files.isDirectory(revisionWorldDir(id, previous))) return Optional.empty();
        Path metadata = checked(revisionDir(id, previous).resolve("revision.yml"));
        var restored =
                Files.exists(metadata)
                        ? read(metadata).withIdentity(id, current.currentRevision())
                        : new MapTemplateManifest(
                                1,
                                id.game(),
                                id.map(),
                                current.consumptionMode(),
                                current.environment(),
                                previous,
                                current.currentRevision(),
                                current.publishedAt(),
                                current.baseRegionX(),
                                current.baseRegionZ(),
                                current.bounds());
        if (restored.currentRevision() != previous) throw new IOException("Mismatched snapshot");
        write(directory(id), restored);
        return Optional.of(restored);
    }

    public synchronized void pruneUnreferencedRevisions(
            MapTemplateId id, Set<Integer> activeRevisions) throws IOException {
        var manifest = readManifest(id).orElse(null);
        if (manifest == null) return;
        for (var entry : revisions(checked(directory(id).resolve("revisions"))).entrySet()) {
            int n = entry.getKey();
            if (n != manifest.currentRevision()
                    && n != manifest.previousRevision()
                    && !activeRevisions.contains(n)) deleteTree(entry.getValue());
        }
    }

    public synchronized boolean renameTemplate(MapTemplateId oldId, MapTemplateId newId)
            throws IOException {
        Path source = directory(oldId), destination = directory(newId);
        if (oldId.game() != newId.game()
                || !Files.isDirectory(source)
                || Files.exists(destination, NOFOLLOW_LINKS)) return false;
        var manifest = readManifest(oldId).orElse(null);
        Files.move(source, destination, ATOMIC_MOVE);
        try {
            if (manifest != null)
                write(destination, manifest.withIdentity(newId, manifest.previousRevision()));
            return true;
        } catch (IOException | RuntimeException e) {
            try {
                Files.move(destination, source, ATOMIC_MOVE);
            } catch (IOException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    public synchronized List<MapTemplateId> listTemplates(GameTypeEnum game) throws IOException {
        Path dir = checked(root.resolve(MapTemplateId.gameDirectory(game)));
        if (!Files.isDirectory(dir)) return List.of();
        var result = new ArrayList<MapTemplateId>();
        try (var paths = Files.newDirectoryStream(dir)) {
            for (Path p : paths) {
                if (!Files.isDirectory(p, NOFOLLOW_LINKS)
                        || p.getFileName().toString().startsWith(".")) continue;
                var id = new MapTemplateId(game, p.getFileName().toString());
                if (readManifest(id).isPresent() || hasDraft(id)) result.add(id);
            }
        }
        result.sort(Comparator.comparing(MapTemplateId::map));
        return List.copyOf(result);
    }
}
