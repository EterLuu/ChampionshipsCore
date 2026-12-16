package ink.ziip.championshipscore.core.world.template;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Revision assets have stable names so a registration rename never rewrites historical snapshots.
 */
public final class TemplateAssets {
    private TemplateAssets() {}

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

                Files.copy(
                        path,
                        target.resolve(source.relativize(path)),
                        StandardCopyOption.COPY_ATTRIBUTES,
                        LinkOption.NOFOLLOW_LINKS);
            }
        }
    }
}
