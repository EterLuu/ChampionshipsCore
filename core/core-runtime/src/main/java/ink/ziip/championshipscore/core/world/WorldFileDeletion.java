package ink.ziip.championshipscore.core.world;

import ink.ziip.championshipscore.core.config.PluginPaths;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

final class WorldFileDeletion extends SimpleFileVisitor<Path> {
    static boolean delete(Path path, Path dimensions, Path main, PluginPaths paths) {
        for (Path part : path) if (part.toString().equals("..")) return false;
        Path target = path.toAbsolutePath().normalize();
        Path parent = target.getParent();
        boolean legacy = paths.legacyMapsDir().toAbsolutePath().normalize().equals(parent);
        if (!legacy && !dimensions.toAbsolutePath().normalize().equals(parent)) return false;
        try {
            if (!parent.toRealPath().equals(parent)) return false;
            if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return true;
            if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) return false;
            Path real = target.toRealPath();
            if (!real.equals(target)) return false;
            for (Path protectedPath : List.of(main, paths.root(), paths.templatesDir())) {
                if (Files.notExists(protectedPath, LinkOption.NOFOLLOW_LINKS)) continue;
                Path protectedRoot = protectedPath.toRealPath();
                if (protectedRoot.startsWith(real)
                        || (real.startsWith(protectedRoot)
                                && !(legacy && protectedPath.equals(paths.root())))) return false;
            }
            Files.walkFileTree(target, new WorldFileDeletion());
            return true;
        } catch (IOException | SecurityException failure) {
            return false;
        }
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
        Files.deleteIfExists(file);
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult postVisitDirectory(Path directory, IOException failure)
            throws IOException {
        if (failure != null) throw failure;
        Files.deleteIfExists(directory);
        return FileVisitResult.CONTINUE;
    }
}
