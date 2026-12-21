package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Ownership checks for live retirement and crash recovery in both server directory layouts. */
public final class ManagedWorldFiles {
    public static final String MARKER = ".cc_world_managed";
    public static final String READY_MARKER = ".cc_world_ready";
    private final Path root;
    private final List<Path> roots;
    private final List<Path> tasks;

    public ManagedWorldFiles(Path root, Path worldContainer, Path plugins) {
        this.root = root.toAbsolutePath().normalize();
        Path container = worldContainer.toAbsolutePath().normalize();
        roots = this.root.equals(container) ? List.of(this.root) : List.of(this.root, container);
        Path dir = plugins.toAbsolutePath().normalize().resolve("Chunky/tasks");
        tasks = List.of(dir, dir.resolve("minecraft"));
    }

    private static boolean safeDirectory(Path path) {
        for (Path dir = path; dir != null; dir = dir.getParent())
            if (Files.isSymbolicLink(dir)) return false;
        return Files.isDirectory(path, NOFOLLOW_LINKS);
    }

    /** Complete this sweep before a slot can mount a new generation. */
    public ColdRecovery recoverCold(String base, long counter, Predicate<String> loaded)
            throws IOException {
        var dimension =
                Pattern.compile(Pattern.quote(base) + "_g([1-9][0-9]{0,17})(?:_nether|_the_end)?");
        var generations = new TreeSet<Long>(Comparator.reverseOrder());
        var directories = roots.stream().filter(ManagedWorldFiles::safeDirectory).toList();
        for (Path dir : directories) {
            try (var paths = Files.newDirectoryStream(dir)) {
                for (Path path : paths) {
                    var match = dimension.matcher(path.getFileName().toString());
                    if (!match.matches() || !Files.isDirectory(path, NOFOLLOW_LINKS)) continue;
                    long id = Long.parseLong(match.group(1));
                    counter = Math.max(counter, id);
                    generations.add(id);
                }
            }
        }
        CleanGeneration reusable = null;
        for (long id : generations) {
            var names = WorldTriad.names(base, id);
            if (names.stream().anyMatch(loaded)) continue;
            if (reusable == null && directories.size() == roots.size()) {
                reusable = readReady(base, id);
                if (reusable != null) continue;
            }
            for (Path dir : directories)
                for (String name : names) if (owned(dir, name)) deleteDimension(dir, name);
        }
        for (Path dir : tasks) {
            if (!safeDirectory(dir)) continue;
            try (var paths = Files.newDirectoryStream(dir, "*.properties")) {
                for (Path path : paths) {
                    String file = path.getFileName().toString();
                    String name = file.substring(0, file.length() - ".properties".length());
                    if (dimension.matcher(name).matches()
                            && !loaded.test(name)
                            && Files.isRegularFile(path, NOFOLLOW_LINKS))
                        Files.deleteIfExists(path);
                }
            }
        }
        return new ColdRecovery(counter, reusable);
    }

    private static boolean saved(Path dir) {
        Path legacy = dir.resolve("level.dat");
        if (!Files.notExists(legacy, NOFOLLOW_LINKS))
            return Files.isRegularFile(legacy, NOFOLLOW_LINKS);
        // 26.3 stores dimension identity and world generation settings separately.
        return safeDirectory(dir.resolve("data/paper"))
                && safeDirectory(dir.resolve("data/minecraft"))
                && Files.isRegularFile(dir.resolve("data/paper/metadata.dat"), NOFOLLOW_LINKS)
                && Files.isRegularFile(
                        dir.resolve("data/minecraft/world_gen_settings.dat"), NOFOLLOW_LINKS);
    }

    public boolean mountable(String name) throws IOException {
        return safeDirectory(root)
                && owned(root, name)
                && (roots.size() == 1
                        || (safeDirectory(roots.getLast())
                                && Files.notExists(roots.getLast().resolve(name), NOFOLLOW_LINKS)))
                && Files.isRegularFile(
                        root.resolve(name).resolve(".cc-structure-salt"), NOFOLLOW_LINKS)
                && saved(root.resolve(name));
    }

    private CleanGeneration readReady(String base, long id) throws IOException {
        var names = WorldTriad.names(base, id);
        for (String name : names) if (!mountable(name)) return null;
        var ready = root.resolve(names.getFirst()).resolve(READY_MARKER);
        if (!Files.isRegularFile(ready, NOFOLLOW_LINKS) || Files.size(ready) > 160) return null;
        String receipt;
        try (var input = Files.newInputStream(ready, NOFOLLOW_LINKS)) {
            receipt = new String(input.readNBytes(161), StandardCharsets.US_ASCII);
        }
        if (!receipt.matches("1\n" + names.getFirst() + "\n-?[0-9]{1,20}\n(?:[0-9]{1,10}\n){3}"))
            return null;
        var lines = receipt.split("\n");
        try {
            return new CleanGeneration(
                    id,
                    Long.parseLong(lines[2]),
                    Integer.parseInt(lines[3]),
                    Integer.parseInt(lines[4]),
                    Integer.parseInt(lines[5]));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    public void writeReady(String base, long generation, long seed, int ow, int ne, int en)
            throws IOException {
        writeReady(base, new CleanGeneration(generation, seed, ow, ne, en), false);
    }

    /** On 26.3 the first save can follow pregen. Recovery still requires both persisted files. */
    public void writeMountedReady(WorldTriad triad, CleanGeneration clean) throws IOException {
        if (triad.generation() != clean.generation() || triad.seed() != clean.seed())
            throw new IOException("Generation mismatch");
        writeReady(triad.base(), clean, true);
    }

    private void writeReady(String base, CleanGeneration clean, boolean mounted)
            throws IOException {
        var names = WorldTriad.names(base, clean.generation());
        if (!safeDirectory(root)) throw new IOException("Unsafe dimension root");
        for (String name : names) {
            Path dir = root.resolve(name);
            if (!owned(root, name)
                    || !Files.isRegularFile(dir.resolve(".cc-structure-salt"), NOFOLLOW_LINKS)
                    || !(saved(dir)
                            || (mounted
                                    && Files.notExists(dir.resolve("level.dat"), NOFOLLOW_LINKS)
                                    && Files.isRegularFile(
                                            dir.resolve("paper-world.yml"), NOFOLLOW_LINKS))))
                throw new IOException("Incomplete managed world " + name);
        }
        Path dir = root.resolve(names.getFirst());
        Path ready = dir.resolve(READY_MARKER);
        if (!Files.notExists(ready, NOFOLLOW_LINKS) && !Files.isRegularFile(ready, NOFOLLOW_LINKS))
            throw new IOException("Unsafe ready marker");
        Path temp = Files.createTempFile(dir, READY_MARKER, ".tmp");
        try {
            Files.writeString(
                    temp,
                    "1\n"
                            + names.getFirst()
                            + "\n"
                            + clean.seed()
                            + "\n"
                            + clean.overworldRadius()
                            + "\n"
                            + clean.netherRadius()
                            + "\n"
                            + clean.endRadius()
                            + "\n",
                    StandardCharsets.US_ASCII,
                    NOFOLLOW_LINKS);
            for (String name : names) deleteTask(name);
            Files.move(
                    temp,
                    ready,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public void clearReady(String base, long generation) throws IOException {
        Path dir = root.resolve(WorldTriad.names(base, generation).getFirst());
        Path ready = dir.resolve(READY_MARKER);
        if (safeDirectory(dir) && Files.isRegularFile(ready, NOFOLLOW_LINKS))
            Files.deleteIfExists(ready);
    }

    /** Live retirement requires proof for the entire triad before removing its first file. */
    public void deleteManaged(List<String> names) throws IOException {
        if (names.size() != 3
                || !names.get(0).matches("[a-z][a-z0-9_]*_g[1-9][0-9]*")
                || !names.get(1).equals(names.get(0) + "_nether")
                || !names.get(2).equals(names.get(0) + "_the_end")
                || !safeDirectory(root)) throw new IOException("Invalid generation");
        for (String name : names)
            if (!owned(root, name)) throw new IOException("Unverified dimension " + name);
        for (String name : names) deleteDimension(root, name);
    }

    private static boolean owned(Path parent, String name) throws IOException {
        Path dir = parent.resolve(name);
        Path marker = dir.resolve(MARKER);
        return Files.isDirectory(dir, NOFOLLOW_LINKS)
                && Files.isRegularFile(marker, NOFOLLOW_LINKS)
                && Files.size(marker) == name.length()
                && Arrays.equals(
                        Files.readAllBytes(marker), name.getBytes(StandardCharsets.US_ASCII));
    }

    private void deleteDimension(Path parent, String name) throws IOException {
        try (var paths = Files.walk(parent.resolve(name))) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
        deleteTask(name);
    }

    private void deleteTask(String name) throws IOException {
        for (Path dir : tasks) {
            Path task = dir.resolve(name + ".properties");
            if (safeDirectory(dir) && Files.isRegularFile(task, NOFOLLOW_LINKS))
                Files.deleteIfExists(task);
        }
    }
}
