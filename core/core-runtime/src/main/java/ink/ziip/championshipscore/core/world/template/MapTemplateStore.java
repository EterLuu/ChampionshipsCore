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

    private final java.util.function.IntSupplier serverDataVersion;

    public MapTemplateStore(Path dataFolder) {
        this(dataFolder, () -> 0);
    }

    public MapTemplateStore(Path dataFolder, java.util.function.IntSupplier serverDataVersion) {
        this.serverDataVersion = serverDataVersion;
        root = PluginPaths.of(dataFolder).templatesDir();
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

    public synchronized Optional<MapTemplateManifest> readManifest(MapTemplateId id)
            throws IOException {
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
        try (var candidate =
                stageRevision(
                        id,
                        sourceWorldDir,
                        sourceMapConfig,
                        sourceAssetsDir,
                        mode,
                        environment,
                        baseRegionX,
                        baseRegionZ,
                        bounds)) {
            return publishRevision(candidate, activation);
        }
    }

    record Candidate(
            MapTemplateId id,
            Path stage,
            Optional<MapTemplateManifest> previous,
            MapTemplateManifest manifest)
            implements AutoCloseable {
        @Override
        public void close() throws IOException {
            if (Files.exists(stage, NOFOLLOW_LINKS)) deleteTree(stage);
        }
    }

    Candidate stageUpgrade(MapTemplateId id, MapTemplateManifest original, Path world)
            throws IOException {
        int revision = original.currentRevision();
        Path config = revisionConfigFile(id, revision), assets = revisionAssetsDir(id, revision);
        var candidate =
                stageRevision(
                        id,
                        world,
                        Files.exists(config) ? config : null,
                        Files.exists(assets) ? assets : null,
                        original.consumptionMode(),
                        original.environment(),
                        original.baseRegionX(),
                        original.baseRegionZ(),
                        original.bounds());
        try {
            if (!candidate.previous().orElseThrow().equals(original))
                throw new IOException("Template changed");
            Path file = candidate.stage().resolve("map.yml");
            if (Files.exists(file)) {
                var yaml = new YamlConfiguration();
                yaml.load(file.toFile());
                TemplateConfigNormalizer.normalizeMapYaml(
                        id.game(), yaml, candidate.manifest().currentRevision());
                yaml.set("prepare.revision", candidate.manifest().currentRevision());
                yaml.save(file.toFile());
            }
            return candidate;
        } catch (InvalidConfigurationException | IOException | RuntimeException failure) {
            candidate.close();
            throw new IOException("Invalid upgrade candidate", failure);
        }
    }

    private Candidate stageRevision(
            MapTemplateId id,
            Path sourceWorldDir,
            Path sourceMapConfig,
            Path sourceAssetsDir,
            TemplateConsumptionMode mode,
            World.Environment environment,
            int baseRegionX,
            int baseRegionZ,
            Bounds bounds)
            throws IOException {
        Path dir = directory(id);
        draftDir(id); // Validate the pointer before committing any publication.
        var previous = readManifest(id);
        int old = previous.map(MapTemplateManifest::currentRevision).orElse(0);
        Files.createDirectories(checked(dir.resolve("revisions")));
        int next = nextRevision(id);
        Path stage = Files.createDirectory(dir.resolve(".staging-" + UUID.randomUUID()));
        try {
            snapshot(stage, sourceWorldDir, sourceMapConfig, sourceAssetsDir);
            Path snapshotWorld = stage.resolve("world");
            TemplateWorldInspector.normalize(snapshotWorld);
            TemplateAssets.normalizeMaterialManifest(stage.resolve("assets"));
            var manifest =
                    new MapTemplateManifest(
                            2,
                            id.game(),
                            id.map(),
                            mode,
                            environment,
                            next,
                            old,
                            System.currentTimeMillis(),
                            baseRegionX,
                            baseRegionZ,
                            bounds,
                            TemplateWorldInspector.inspect(
                                    snapshotWorld, serverDataVersion.getAsInt()));
            manifest.yaml().save(stage.resolve("revision.yml").toFile());
            return new Candidate(id, stage, previous, manifest);
        } catch (IOException | RuntimeException failure) {
            deleteTree(stage);
            throw failure;
        }
    }

    synchronized MapTemplateManifest publishRevision(Candidate candidate, Activation activation)
            throws IOException {
        var id = candidate.id();
        Path dir = directory(id), stage = candidate.stage();
        var manifest = candidate.manifest();
        var previous = candidate.previous();
        if (!readManifest(id).equals(previous) || nextRevision(id) != manifest.currentRevision())
            throw new IOException("Template changed during staging");
        Path destination = revisionDir(id, manifest.currentRevision());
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
        try {
            discardDraft(id);
        } catch (IOException failure) {
            java.util.logging.Logger.getLogger(MapTemplateStore.class.getName())
                    .log(
                            java.util.logging.Level.WARNING,
                            "Revision activated, draft cleanup deferred for " + id,
                            failure);
        }
        return manifest;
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

    /**
     * The draft's map.yml inside the generation the pointer selects. Upgrades that refuse linked
     * files use this path, because a saved draft is always reached through the store's own link.
     */
    public Path draftGenerationConfigFile(MapTemplateId id) throws IOException {
        draftConfigFile(id);
        return generation(draftDir(id)).resolve("map.yml");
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
        if (current > 0)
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
            meta.set(ink.ziip.championshipscore.shared.config.ConfigUpgrade.VERSION, 2);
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
            if (!old.equals(draft))
                try {
                    if (Files.exists(old, NOFOLLOW_LINKS)) deleteTree(old);
                } catch (IOException failure) {
                    java.util.logging.Logger.getLogger(MapTemplateStore.class.getName())
                            .log(
                                    java.util.logging.Level.WARNING,
                                    "Draft activated, old generation cleanup deferred for " + id,
                                    failure);
                }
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
    public Optional<MapTemplateManifest> rollbackRevision(MapTemplateId id) throws IOException {
        return rollbackRevision(id, ignored -> {});
    }

    public synchronized Optional<MapTemplateManifest> rollbackRevision(
            MapTemplateId id, Activation activation) throws IOException {
        var current = readManifest(id).orElse(null);
        if (current == null || current.previousRevision() == 0) return Optional.empty();
        int previous = current.previousRevision();
        if (!Files.isDirectory(revisionWorldDir(id, previous))) return Optional.empty();
        Path metadata = checked(revisionDir(id, previous).resolve("revision.yml"));
        var restored =
                Files.exists(metadata)
                        ? read(metadata).withIdentity(id, current.currentRevision())
                        : new MapTemplateManifest(
                                2,
                                id.game(),
                                id.map(),
                                current.consumptionMode(),
                                current.environment(),
                                previous,
                                current.currentRevision(),
                                current.publishedAt(),
                                current.baseRegionX(),
                                current.baseRegionZ(),
                                current.bounds(),
                                TemplateWorldInspector.inspect(revisionWorldDir(id, previous), 0));
        if (restored.currentRevision() != previous) throw new IOException("Mismatched snapshot");
        write(directory(id), restored);
        try {
            activation.apply(restored);
        } catch (IOException | RuntimeException failure) {
            try {
                write(directory(id), current);
            } catch (IOException restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
        return Optional.of(restored);
    }

    @FunctionalInterface
    public interface RecoveryPublication {
        int publish() throws IOException;
    }

    /**
     * Retain the rejected tree intact. Only an identified, rolled-back last publication may be
     * retried, and only after the caller has drained all its leases and verified a fresh edit.
     */
    public synchronized int retryRolledBackPublication(
            MapTemplateId id, int rejected, long time, RecoveryPublication recovery)
            throws IOException {
        var before = readManifest(id).orElseThrow();
        var failed = revisionDir(id, rejected);
        var metadata = read(failed.resolve("revision.yml"));
        if (before.currentRevision() != rejected - 1
                || before.previousRevision() != rejected
                || metadata.currentRevision() != rejected
                || metadata.previousRevision() != before.currentRevision()
                || metadata.publishedAt() != time
                || !metadata.map().equals(id.map())
                || metadata.game() != id.game()
                || nextRevision(id) != rejected + 1
                || hasDraft(id)) throw new IOException("Unexpected recovery source");
        var preserved = failed.resolveSibling(".rejected-rev_" + rejected + "-" + time);
        if (Files.exists(preserved, NOFOLLOW_LINKS))
            throw new IOException("Recovery already attempted");
        var dir = directory(id);
        write(dir, before.withIdentity(id, 0));
        try {
            Files.move(failed, preserved, ATOMIC_MOVE);
            return recovery.publish();
        } catch (IOException | RuntimeException failure) {
            if (readManifest(id).orElseThrow().currentRevision() == before.currentRevision()) {
                if (Files.notExists(failed, NOFOLLOW_LINKS))
                    Files.move(preserved, failed, ATOMIC_MOVE);
                write(dir, before);
            }
            throw failure;
        }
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
