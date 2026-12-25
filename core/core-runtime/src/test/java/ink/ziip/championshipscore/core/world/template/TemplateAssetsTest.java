package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

class TemplateAssetsTest {
    @Test
    void editorCanModifyPrivateCopiesOfReadOnlyAssets(@TempDir Path root) throws IOException {
        Assumptions.assumeTrue(Files.getFileStore(root).supportsFileAttributeView("posix"));
        var source = Files.createDirectory(root.resolve("source"));
        var nested = Files.createDirectory(source.resolve("nested"));
        var file = Files.writeString(nested.resolve("asset"), "published");
        var readOnly = Set.of(PosixFilePermission.OWNER_READ);
        Files.setPosixFilePermissions(file, readOnly);
        var permissions = Files.getPosixFilePermissions(source);
        Files.setPosixFilePermissions(
                source, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
        try {
            var target = root.resolve("workspace");
            TemplateAssets.copyAssets(source, target);
            Files.writeString(target.resolve("nested/asset"), "draft");
            assertEquals("published", Files.readString(file));
            assertEquals(readOnly, Files.getPosixFilePermissions(file));
            assertTrue(
                    Files.getPosixFilePermissions(target)
                            .contains(PosixFilePermission.OWNER_WRITE));
            assertFalse(
                    Files.getPosixFilePermissions(source)
                            .contains(PosixFilePermission.OWNER_WRITE));
        } finally {
            Files.setPosixFilePermissions(source, permissions);
        }
    }
}
