package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerWorldRetirement.MARKER;
import static ink.ziip.championshipscore.worker.WorkerWorldRetirement.RECEIPT;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Run the deployed Bash contract against real Worker receipts, never against a live world. */
@EnabledOnOs(OS.LINUX)
class WorkerWorldSupervisorTest {
    private static final Path SCRIPT =
            Path.of("..", "scripts", "bingo-reset-loop.sh").toAbsolutePath().normalize();

    @TempDir Path container;

    @Test
    void waitsForChildThenMovesOnceAndPreservesExitStatus() throws Exception {
        Path world = Files.createDirectory(container.resolve("Bingo arena"));
        Path retired = new WorkerWorldRetirement(world).prepare();
        Files.move(container.resolve(MARKER), container.resolve("request"));
        runSupervisor(
                42,
                """
                if [[ -e request ]]; then
                    mv request .championships-bingo-reset
                    echo saved >'Bingo arena/last-save'
                    exit 0
                fi
                mkdir 'Bingo arena' || exit 1
                exit 42
                """);
        assertEquals("saved\n", Files.readString(retired.resolve("last-save")));
        assertFalse(Files.exists(container.resolve(MARKER)));
        assertTrue(Files.isRegularFile(retired.resolve(RECEIPT)));
        new WorkerWorldRetirement(world).clean(Logger.getAnonymousLogger());
        assertFalse(Files.exists(retired));
        assertTrue(Files.isDirectory(world));
    }

    @Test
    void restartAfterMoveConsumesOnlyTheMatchingOuterLink() throws Exception {
        Path world = Files.createDirectory(container.resolve("bingo"));
        Path retired = new WorkerWorldRetirement(world).prepare();
        Files.move(world, retired);
        runSupervisor(0, "mkdir bingo");
        assertTrue(Files.isDirectory(world));
        assertFalse(Files.exists(container.resolve(MARKER)));
        assertTrue(Files.isRegularFile(retired.resolve(RECEIPT)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing",
                "copy",
                "link",
                "stale",
                "conflict",
                "marker-link",
                "world-link",
                "retired-link"
            })
    void refusesUnownedOrAmbiguousMoves(String state) throws Exception {
        Path world = Files.createDirectory(container.resolve("bingo"));
        Path retired = new WorkerWorldRetirement(world).prepare();
        Path marker = container.resolve(MARKER);
        Path receipt = world.resolve(RECEIPT);
        switch (state) {
            case "missing" -> Files.delete(receipt);
            case "copy" -> {
                Files.delete(receipt);
                Files.copy(marker, receipt);
            }
            case "link" -> {
                Files.delete(receipt);
                Files.createSymbolicLink(receipt, marker);
            }
            case "stale" -> {
                Files.move(world, retired);
                Files.delete(retired.resolve(RECEIPT));
            }
            case "conflict" -> Files.createDirectory(retired);
            case "world-link", "retired-link" -> {
                Path target = Files.move(world, container.resolve("foreign"));
                Files.createSymbolicLink(state.equals("world-link") ? world : retired, target);
            }
            case "marker-link" -> {
                Files.delete(marker);
                Files.createSymbolicLink(marker, receipt);
            }
            default -> fail(state);
        }
        boolean liveBefore = Files.isDirectory(world);
        boolean retiredBefore = Files.isDirectory(retired);
        byte[] expected = Files.readAllBytes(marker);
        runSupervisor(74, "touch started");
        assertArrayEquals(expected, Files.readAllBytes(marker));
        assertFalse(Files.exists(container.resolve("started")));
        assertEquals(liveBefore, Files.isDirectory(world));
        assertEquals(retiredBefore, Files.isDirectory(retired));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "suffix",
                "no-newline",
                "extra",
                "nul",
                "control",
                "different-root",
                "bad-version"
            })
    void rejectsMalformedEvenWithHardLink(String state) throws Exception {
        String name = state.equals("control") ? "bingo\t" : "bingo";
        Path world = Files.createDirectory(container.resolve(name));
        String suffix =
                state.equals("suffix") ? "1-2-3-4-5" : "00112233-4455-6677-8899-aabbccddeeff";
        String version = state.equals("bad-version") ? "2" : "1";
        String target = state.equals("different-root") ? "unknown" : name;
        String payload = version + "\n" + name + "\n" + target + ".cc-reset-" + suffix;
        payload +=
                switch (state) {
                    case "no-newline" -> "";
                    case "extra" -> "\n\n";
                    case "nul" -> "\0\n";
                    default -> "\n";
                };
        Path marker = Files.writeString(container.resolve(MARKER), payload);
        Files.createLink(world.resolve(RECEIPT), marker);
        runSupervisor(74, "touch started");
        assertFalse(Files.exists(container.resolve("started")));
        assertTrue(Files.isSameFile(world.resolve(RECEIPT), marker));
        assertEquals(payload, Files.readString(marker));
    }

    private void runSupervisor(int expected, String command) throws Exception {
        ProcessBuilder builder =
                new ProcessBuilder("bash", SCRIPT.toString(), "--", "bash", "-c", command)
                        .directory(container.toFile())
                        .redirectErrorStream(true);
        builder.environment().remove("BASH_ENV");
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(5, TimeUnit.SECONDS), "supervisor timeout");
            assertEquals(
                    expected,
                    process.exitValue(),
                    () -> process.inputReader().lines().toList().toString());
        } finally {
            process.destroyForcibly();
        }
    }
}
