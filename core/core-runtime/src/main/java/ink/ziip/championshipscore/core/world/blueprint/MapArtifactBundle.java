package ink.ziip.championshipscore.core.world.blueprint;

import com.google.gson.Gson;

import ink.ziip.championshipscore.core.world.EphemeralWorldClone;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** One immutable, versioned directory. Publication never overwrites a previous release. */
public record MapArtifactBundle(Path directory, Manifest manifest) {
    public record Manifest(
            String game,
            String map,
            String templateWorld,
            String environment,
            List<String> blueprints) {
        public Manifest {
            blueprints = List.copyOf(blueprints);
        }
    }

    public Path template() {
        return directory.resolve("world");
    }

    public static MapArtifactBundle publish(
            Path target,
            Path source,
            String game,
            String map,
            String world,
            String environment,
            Map<String, BinaryBlueprintCodec.Blueprint> blueprints)
            throws IOException {
        if (!target.getFileName().toString().endsWith(".ccmap"))
            throw new IOException("Expected .ccmap");
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(target.toString());
        Path staging = Files.createTempDirectory(target.toAbsolutePath().getParent(), ".ccmap-");
        try {
            EphemeralWorldClone.copyTemplate(source, staging.resolve("world"), false);
            var names = new ArrayList<String>();
            for (var entry : new TreeMap<>(blueprints).entrySet()) {
                if (!entry.getKey().matches("[a-zA-Z0-9_-]+"))
                    throw new IOException("Invalid blueprint id");
                String file = entry.getKey() + ".ccbp";
                BinaryBlueprintCodec.write(staging.resolve(file), entry.getValue());
                names.add(file);
            }
            var manifest = new Manifest(game, map, world, environment, names);
            Files.writeString(staging.resolve("manifest.json"), new Gson().toJson(manifest));
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            return new MapArtifactBundle(target, manifest);
        } finally {
            if (Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) {
                try (var files = Files.walk(staging)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList())
                        Files.delete(path);
                }
            }
        }
    }

    public static MapArtifactBundle open(Path directory) throws IOException {
        var manifest =
                new Gson()
                        .fromJson(
                                Files.readString(directory.resolve("manifest.json")),
                                Manifest.class);
        if (manifest == null
                || !Files.isDirectory(directory.resolve("world"), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Incomplete bundle");
        for (var name : manifest.blueprints()) {
            if (!name.matches("[a-zA-Z0-9_-]+[.]ccbp")
                    || !Files.isRegularFile(directory.resolve(name), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid blueprint reference");
        }
        return new MapArtifactBundle(directory, manifest);
    }
}
