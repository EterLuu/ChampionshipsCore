package ink.ziip.championshipscore.shared.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.IntConsumer;

/** Platform-independent file replacement. The owning plugin parses and validates its own YAML. */
public final class ConfigUpgrade {
    private ConfigUpgrade() {}

    public static final String VERSION = "dont-edit-this.version";

    public static void requireVersion(Object actual, int expected) {
        upgrade(actual, expected, ignored -> {});
    }

    /**
     * Append one step per release, starting at the fixed baseline. Each step edits the owning
     * parser's in-memory document (including any explicit removals). Persist only after this method
     * returns true. Never include raw configuration values in version errors.
     */
    public static boolean upgrade(
            Object actual, int baseline, IntConsumer setVersion, Runnable... steps) {
        int latest = baseline + steps.length;
        if (!(actual instanceof Integer version) || version < baseline || version > latest)
            throw new IllegalArgumentException(
                    "Unsupported "
                            + VERSION
                            + ", expected "
                            + baseline
                            + (latest == baseline ? "" : " through " + latest));
        for (int current = version; current < latest; current++) {
            steps[current - baseline].run();
            setVersion.accept(current + 1);
        }
        return version < latest;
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
