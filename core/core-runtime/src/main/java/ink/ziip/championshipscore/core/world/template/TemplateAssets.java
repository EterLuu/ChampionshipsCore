package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Revision assets have stable names so a registration rename never rewrites historical snapshots.
 */
public final class TemplateAssets {
    private TemplateAssets() {}

    private static Map<String, Path> paths(Path root, MapTemplateId id, String displayName) {
        Path game = root.resolve(id.gameSlug());
        Map<String, Path> paths = new LinkedHashMap<>();
        paths.put("schematics", game.resolve("schematics").resolve(id.map()));
        if (id.game() == GameTypeEnum.CraftingFeast)
            paths.put("restaurant.schem", game.resolve("schematics").resolve(id.map() + ".schem"));
        if (id.game() == GameTypeEnum.BuildMart) {
            // The base schematic follows registration, while material zones follow the display
            // name.
            String name = new MapTemplateId(id.game(), displayName).map();
            if (!id.map().equals(name))
                paths.put(
                        "schematics/material-zones",
                        game.resolve("schematics").resolve(name).resolve("material-zones"));
            paths.put(
                    "material-manifest.yml",
                    game.resolve("material-manifests").resolve(name + ".yml"));
        }
        return paths;
    }

    public static void capture(Path root, MapTemplateId id, String displayName, Path assets)
            throws IOException {
        Files.createDirectories(assets);
        var paths = paths(root, id, displayName);
        for (var entry : paths.entrySet()) {
            check(root, entry.getValue());
            copy(
                    entry.getValue(),
                    assets.resolve(entry.getKey()),
                    separateZones(paths, entry.getKey()));
        }
    }

    public static void install(Path assets, MapTemplateId id, String displayName, Path root)
            throws IOException {
        if (Files.isSymbolicLink(assets)) throw new IOException("Invalid assets root");
        var paths = paths(root, id, displayName);
        for (var entry : paths.entrySet()) {
            Path source = assets.resolve(entry.getKey()), target = entry.getValue();
            check(root, target);
            if (Files.notExists(target) && Files.notExists(source)) continue;
            Files.createDirectories(target.getParent());
            Path stage = Files.createTempDirectory(target.getParent(), ".install-");
            try {
                Path next = stage.resolve("next"), old = stage.resolve("old");
                copy(source, next, separateZones(paths, entry.getKey()));
                if (Files.exists(target)) Files.move(target, old, StandardCopyOption.ATOMIC_MOVE);
                try {
                    if (Files.exists(next))
                        Files.move(next, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException failure) {
                    if (Files.exists(old)) Files.move(old, target);
                    throw failure;
                }
            } finally {
                EphemeralWorldClone.deleteTree(stage);
            }
        }
    }

    private static void check(Path root, Path target) throws IOException {
        for (Path path = target; !path.equals(root); path = path.getParent())
            if (Files.isSymbolicLink(path)) throw new IOException("Unexpected asset link " + path);
    }

    private static boolean separateZones(Map<String, Path> paths, String key) {
        return key.equals("schematics") && paths.containsKey("schematics/material-zones");
    }

    private static void copy(Path source, Path target, boolean separateZones) throws IOException {
        if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) return;
        Files.createDirectories(target.getParent());
        try (var files = Files.walk(source)) {
            for (var path : (Iterable<Path>) files::iterator) {
                if (Files.isSymbolicLink(path))
                    throw new IOException("Unexpected asset link " + path);
                if (separateZones && path.startsWith(source.resolve("material-zones"))) continue;
                Files.copy(
                        path,
                        target.resolve(source.relativize(path)),
                        StandardCopyOption.COPY_ATTRIBUTES,
                        LinkOption.NOFOLLOW_LINKS);
            }
        }
    }
}
