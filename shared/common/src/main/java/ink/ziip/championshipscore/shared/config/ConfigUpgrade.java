package ink.ziip.championshipscore.shared.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Platform-independent file replacement. The owning plugin parses and validates its own YAML. */
public final class ConfigUpgrade {
    private ConfigUpgrade() {}

    public static final String VERSION = "dont-edit-this.version";

    public static void requireVersion(Object actual, int expected) {
        if (!Integer.valueOf(expected).equals(actual)) {
            throw new IllegalArgumentException("Expected " + VERSION + " = " + expected);
        }
    }

    public static void replace(Path file, String yaml) throws IOException {
        Path temp = Files.createTempFile(file.toAbsolutePath().getParent(), ".config-", ".tmp");
        try {
            Files.writeString(temp, yaml);
            Files.move(
                    temp,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
