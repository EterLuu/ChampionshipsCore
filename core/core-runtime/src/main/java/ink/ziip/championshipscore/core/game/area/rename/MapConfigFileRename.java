package ink.ziip.championshipscore.core.game.area.rename;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Crash-conscious config filename + internal name rewrite with an in-memory rollback image. */
final class MapConfigFileRename {
    record State(@NotNull Path oldPath, @NotNull Path newPath, byte @NotNull [] originalBytes) {}

    private MapConfigFileRename() {}

    static @NotNull State rename(
            @NotNull Path oldPath, @NotNull Path newPath, @NotNull String newName)
            throws Exception {
        if (!Files.isRegularFile(oldPath))
            throw new IllegalStateException(
                    MessageConfig.codeText("studio.map-config-file-rename.rename-1", oldPath));
        if (Files.exists(newPath))
            throw new IllegalStateException(
                    MessageConfig.codeText("studio.map-config-file-rename.rename-2", newPath));
        byte[] original = Files.readAllBytes(oldPath);
        Path temporary =
                oldPath.resolveSibling(
                        "." + oldPath.getFileName() + ".rename-" + UUID.randomUUID());
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(oldPath.toFile());
            yaml.set("name", newName);
            yaml.save(temporary.toFile());
            Files.move(temporary, newPath);
            try {
                Files.delete(oldPath);
            } catch (Exception exception) {
                Files.deleteIfExists(newPath);
                throw exception;
            }
            return new State(oldPath, newPath, original);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void rollback(@NotNull State state) throws Exception {
        Path temporary =
                state.oldPath()
                        .resolveSibling(
                                "."
                                        + state.oldPath().getFileName()
                                        + ".rollback-"
                                        + UUID.randomUUID());
        try {
            Files.write(temporary, state.originalBytes());
            Files.move(temporary, state.oldPath());
            Files.deleteIfExists(state.newPath());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
