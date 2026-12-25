package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.world.EphemeralWorldClone;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Revision assets have stable names so a registration rename never rewrites historical snapshots.
 */
public final class TemplateAssets {
    private TemplateAssets() {}

    static void normalizeMaterialManifest(Path assets) throws IOException {
        Path file = assets.resolve("material-manifest.yml");
        if (Files.notExists(file)) return;
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        try {
            yaml.load(file.toFile());
            if (TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(yaml))
                yaml.save(file.toFile());
        } catch (org.bukkit.configuration.InvalidConfigurationException
                | IllegalArgumentException invalid) {
            throw new IOException("Invalid material manifest", invalid);
        }
    }

    public static void copyAssets(Path source, Path target) throws IOException {
        if (Files.exists(source, LinkOption.NOFOLLOW_LINKS)
                && !Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid assets root");
        if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) return;
        Files.createDirectories(target.getParent());
        try (var files = Files.walk(source)) {
            for (var path : (Iterable<Path>) files::iterator) {
                if (Files.isSymbolicLink(path))
                    throw new IOException("Unexpected asset link " + path);

                Path copy = target.resolve(source.relativize(path));
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(copy);
                else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    EphemeralWorldClone.copyWritableFile(path, copy);
                else throw new IOException("Unexpected asset type " + path);
            }
        }
    }
}
