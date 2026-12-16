package ink.ziip.championshipscore.core.world.template;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/** Read-only inspection. Normalization is restricted to detached staging directories. */
public final class TemplateWorldInspector {
    private TemplateWorldInspector() {}

    public record Chunk(int x, int z, int dataVersion) {}

    public static int paperVersion(Path root) throws IOException {
        Path config = root.resolve("paper-world.yml");
        if (Files.notExists(config)) return 0;
        var yaml = new YamlConfiguration();
        try {
            yaml.load(config.toFile());
            return yaml.getInt("_version", 0);
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid paper-world.yml", invalid);
        }
    }

    /** Paper may leave an unchanged dimension override file at its old version after loading it. */
    static void finishPaperUpgrade(Path root, int current) throws IOException {
        if (current <= 0) return;
        var file = root.resolve("paper-world.yml");
        var yaml = new YamlConfiguration();
        try {
            if (Files.exists(file)) yaml.load(file.toFile());
            if (yaml.getInt("_version", 0) < current) {
                yaml.set("_version", current);
                yaml.save(file.toFile());
            }
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid Paper configuration", invalid);
        }
    }

    public static TemplateWorldFormat inspect(Path root, int serverVersion) throws IOException {
        return inspect(root, serverVersion, chunk -> {});
    }

    public static TemplateWorldFormat inspect(Path root, int serverVersion, Consumer<Chunk> visitor)
            throws IOException {
        Path dimension = TemplateGeometry.dimensionRoot(root);
        Path regions = dimension.resolve("region");
        boolean flat =
                dimension.equals(root)
                        && Files.isDirectory(regions)
                        && Files.isDirectory(root.resolve("data/minecraft"))
                        && !Files.exists(root.resolve("level.dat"))
                        && !Files.exists(root.resolve("level.dat_old"))
                        && !Files.exists(root.resolve("DIM1"))
                        && !Files.exists(root.resolve("DIM-1"))
                        && !Files.exists(root.resolve("dimensions"));
        var stats = new IntSummaryStatistics();
        if (Files.isDirectory(regions, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.newDirectoryStream(regions, "*.mca")) {
                for (Path file : files) {
                    var match = AnvilGridComposer.FILE.matcher(file.getFileName().toString());
                    if (!match.matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Invalid region " + file);
                    int x = Integer.parseInt(match.group(1)) * 32,
                            z = Integer.parseInt(match.group(2)) * 32;
                    AnvilRegion.inspect(
                            file,
                            (slot, version) -> {
                                stats.accept(version);
                                visitor.accept(
                                        new Chunk(x + (slot & 31), z + (slot >> 5), version));
                            });
                }
            }
        }
        return new TemplateWorldFormat(
                flat ? TemplateWorldFormat.CURRENT : 1,
                stats.getCount() == 0 ? 0 : stats.getMin(),
                stats.getCount() == 0 ? 0 : stats.getMax(),
                serverVersion,
                paperVersion(root));
    }

    public static void normalize(Path root) throws IOException {
        Path dimension = TemplateGeometry.dimensionRoot(root);
        if (!dimension.equals(root)) {
            try (var entries = Files.list(dimension)) {
                for (Path entry : entries.toList())
                    Files.move(entry, root.resolve(entry.getFileName()));
            }
            for (Path dir = dimension; !dir.equals(root); dir = dir.getParent()) Files.delete(dir);
        }
        for (String name : List.of("session.lock", "uid.dat", "data/paper/metadata.dat"))
            Files.deleteIfExists(root.resolve(name));
        if (Files.isDirectory(root.resolve("data/minecraft"))) {
            Files.deleteIfExists(root.resolve("level.dat"));
            Files.deleteIfExists(root.resolve("level.dat_old"));
        }
    }
}
