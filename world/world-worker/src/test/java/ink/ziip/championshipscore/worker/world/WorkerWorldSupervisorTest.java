package ink.ziip.championshipscore.worker.world;

import static ink.ziip.championshipscore.worker.world.WorkerWorldRetirement.MARKER;
import static ink.ziip.championshipscore.worker.world.WorkerWorldRetirement.RECEIPT;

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
            Path.of("..", "..", "scripts", "world-reset-loop.sh").toAbsolutePath().normalize();

    @TempDir Path container;

    @Test
    void preservesOnlyNewestCompleteCleanTriadUntilFirstUse() throws Exception {
        var root = Files.createDirectories(container.resolve("world/dimensions/minecraft"));
        var tasks = Files.createDirectories(container.resolve("plugins/Chunky/tasks"));
        for (String key :
                java.util.List.of(
                        "bingo_g9",
                        "bingo_g10",
                        "minehunt_g11",
                        "bingo_g12",
                        "minehunt_g13",
                        "minehunt_g14",
                        "minehunt_g15",
                        "bingo_g16")) {
            for (String suffix : java.util.List.of("", "_nether", "_the_end")) {
                if (key.equals("minehunt_g13") && suffix.equals("_the_end")) continue;
                String name = key + suffix;
                Path dir =
                        Files.createDirectory(
                                (key.equals("bingo_g16") ? container : root).resolve(name));
                Files.writeString(dir.resolve(".cc_world_managed"), name);
                Files.createFile(dir.resolve(".cc-structure-salt"));
                if (!name.equals("minehunt_g15_nether")) Files.createFile(dir.resolve("level.dat"));
                Files.createFile(tasks.resolve(name + ".properties"));
                if (suffix.isEmpty() && !key.equals("bingo_g12"))
                    Files.writeString(
                            dir.resolve(".cc_world_ready"),
                            "1\n"
                                    + key
                                    + "\n-123\n384\n192\n0\n"
                                    + (key.equals("minehunt_g14") ? "extra" : ""));
            }
        }
        runSupervisor(0, "true");
        try (var paths = Files.list(root)) {
            assertEquals(6, paths.count());
        }
        try (var paths = Files.list(tasks)) {
            assertEquals(0, paths.count());
        }
        assertTrue(Files.notExists(container.resolve("bingo_g16")));
        for (var key : java.util.List.of("bingo_g10", "minehunt_g11"))
            for (String suffix : java.util.List.of("", "_nether", "_the_end"))
                assertTrue(Files.isDirectory(root.resolve(key + suffix)));
        runSupervisor(27, "rm world/dimensions/minecraft/bingo_g10/.cc_world_ready && exit 27");
        try (var paths = Files.list(root)) {
            assertEquals(3, paths.count());
        }
        assertTrue(Files.notExists(root.resolve("bingo_g10")));
        assertTrue(Files.exists(root.resolve("minehunt_g11/.cc_world_ready")));
    }

    @Test
    void syntaxIsValid() throws Exception {
        var process =
                new ProcessBuilder("bash", "-n", SCRIPT.toString())
                        .directory(container.toFile())
                        .start();
        assertEquals(0, process.waitFor());
    }

    @Test
    void childExitSweepsOnlyVerifiedDimensionsAndRegularTasks() throws Exception {
        runSupervisor(
                23,
                """
                set -e
                root=world/dimensions/minecraft
                tasks=plugins/Chunky/tasks
                mkdir -p "$root" "$tasks"
                for name in overworld the_nether the_end bingo_g1 bingo_g1_nether bingo_g1_the_end bingo_g02 bingo_g3_old; do
                    mkdir "$root/$name"
                    printf '%s' "$name" >"$root/$name/.cc_world_managed"
                    touch "$tasks/$name.properties"
                done
                mkdir minehunt_g4_nether minehunt_g5 minehunt_g6 minehunt_g7 foreign
                printf minehunt_g4_nether >minehunt_g4_nether/.cc_world_managed
                touch "$tasks/minehunt_g4_nether.properties" minehunt_g5/level.dat
                printf wrong >minehunt_g6/.cc_world_managed
                printf minehunt_g7 >proof
                ln -s ../proof minehunt_g7/.cc_world_managed
                printf minehunt_g8 >foreign/.cc_world_managed
                ln -s foreign minehunt_g8
                ln -s ../../../../foreign "$root/bingo_g1/link"
                ln -s ../../../proof "$tasks/minehunt_g9.properties"
                mkdir minehunt_g9
                printf minehunt_g9 >minehunt_g9/.cc_world_managed
                exit 23
                """);
        var root = container.resolve("world/dimensions/minecraft");
        var tasks = container.resolve("plugins/Chunky/tasks");
        for (String name :
                java.util.List.of(
                        "bingo_g1", "bingo_g1_nether", "bingo_g1_the_end", "minehunt_g4_nether")) {
            assertTrue(Files.notExists(root.resolve(name)));
            assertTrue(Files.notExists(container.resolve(name)));
            assertTrue(Files.notExists(tasks.resolve(name + ".properties")));
        }
        for (String name :
                java.util.List.of(
                        "overworld", "the_nether", "the_end", "bingo_g02", "bingo_g3_old")) {
            assertTrue(Files.isDirectory(root.resolve(name)));
            assertTrue(Files.exists(tasks.resolve(name + ".properties")));
        }
        assertTrue(Files.exists(container.resolve("minehunt_g5/level.dat")));
        assertTrue(Files.exists(container.resolve("minehunt_g6/.cc_world_managed")));
        assertTrue(Files.isSymbolicLink(container.resolve("minehunt_g7/.cc_world_managed")));
        assertTrue(Files.isSymbolicLink(container.resolve("minehunt_g8")));
        assertTrue(Files.exists(container.resolve("foreign/.cc_world_managed")));
        assertTrue(Files.notExists(container.resolve("minehunt_g9")));
        assertTrue(Files.isSymbolicLink(tasks.resolve("minehunt_g9.properties")));
        assertEquals("minehunt_g7", Files.readString(container.resolve("proof")));
    }

    @Test
    void stopWaitsForFinalChildSaveAndSkipsRelaunch() throws Exception {
        runSupervisor(
                29,
                """
                [[ ! -e stopped ]] || exit 1
                finish() {
                    mkdir bingo_g7
                    printf bingo_g7 >bingo_g7/.cc_world_managed
                    echo dual-idle >.cc-world-restart
                    touch stopped
                    exit 29
                }
                trap finish TERM
                kill -TERM "$PPID"
                for i in {1..100}; do sleep 0.01; done
                exit 2
                """);
        assertTrue(Files.exists(container.resolve("stopped")));
        assertTrue(Files.notExists(container.resolve("bingo_g7")));
    }

    @Test
    void childExitDoesNotFollowLinkedParents() throws Exception {
        runSupervisor(
                0,
                """
                set -e
                mkdir -p foreign/dimensions/minecraft/bingo_g1 other/tasks plugins bingo_g2
                printf bingo_g1 >foreign/dimensions/minecraft/bingo_g1/.cc_world_managed
                printf bingo_g2 >bingo_g2/.cc_world_managed
                touch other/tasks/bingo_g2.properties
                ln -s foreign world
                ln -s ../other plugins/Chunky
                """);
        assertTrue(Files.exists(container.resolve("foreign/dimensions/minecraft/bingo_g1")));
        assertTrue(Files.exists(container.resolve("other/tasks/bingo_g2.properties")));
        assertTrue(Files.notExists(container.resolve("bingo_g2")));
    }

    @Test
    void dualIdleRestartSweepsBeforeRelaunchAndKeepsUnmarkedWorlds() throws Exception {
        var holding = Files.createDirectory(container.resolve("world"));
        var dimension = Files.createDirectory(container.resolve("minehunt_g1_nether"));
        runSupervisor(
                42,
                """
                [[ "$CC_WORLD_SUPERVISED" == 1 ]] || exit 1
                if [[ ! -e first ]]; then
                touch first
                mkdir bingo_g3
                printf bingo_g3 >bingo_g3/.cc_world_managed
                echo dual-idle >.cc-world-restart
                exit 0
                fi
                [[ ! -e .cc-world-restart && ! -e bingo_g3 ]] || exit 2
                exit 42
                """);
        assertTrue(Files.isDirectory(holding));
        assertTrue(Files.isDirectory(dimension));
    }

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

    @Test
    void installsOnlyAbsentDimensionsAndPrunesVerifiedReceipts() throws Exception {
        Path world = container.resolve("bingo");
        Path foreign =
                Files.createDirectory(
                        container.resolve("bingo.cc-reset-" + java.util.UUID.randomUUID()));
        Files.writeString(foreign.resolve(RECEIPT), "foreign");
        var retired = new java.util.ArrayList<Path>();
        for (int i = 0; i < 4; i++) {
            Files.createDirectory(world);
            Path target = new WorkerWorldRetirement(world).prepare();
            Files.setLastModifiedTime(
                    world.resolve(RECEIPT),
                    java.nio.file.attribute.FileTime.fromMillis(1000L * (i + 1)));
            retired.add(target);
            runSupervisor(0, "true", i < 3 ? "0" : "2");
            if (i == 2) assertTrue(Files.exists(retired.getFirst()));
        }
        assertFalse(Files.exists(retired.getFirst()));
        assertFalse(Files.exists(retired.get(1)));
        assertTrue(Files.exists(retired.get(2)));
        assertTrue(Files.exists(retired.getLast()));
        assertTrue(Files.exists(foreign));
        new WorkerWorldRetirement(Files.createDirectory(world)).prepare();
        for (String suffix : java.util.List.of("", "_nether", "_the_end"))
            Files.writeString(
                    Files.createDirectory(container.resolve("bingo" + suffix + ".standby"))
                            .resolve("level.dat"),
                    "warm");
        Files.createDirectory(container.resolve("bingo_the_end"));
        runSupervisor(0, "test -f bingo/level.dat && test -f bingo_nether/level.dat");
        assertFalse(Files.exists(container.resolve("bingo.standby")));
        assertTrue(Files.isDirectory(container.resolve("bingo_the_end.standby")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"root", "level", "lock", "missing"})
    void refusesUnsafeStandby(String kind) throws Exception {
        new WorkerWorldRetirement(Files.createDirectory(container.resolve("bingo"))).prepare();
        Path standby = container.resolve("bingo.standby");
        Path foreign = Files.createDirectory(container.resolve("foreign"));
        Files.writeString(foreign.resolve("level.dat"), "safe");
        if (kind.equals("root")) Files.createSymbolicLink(standby, foreign);
        else {
            Files.createDirectory(standby);
            if (kind.equals("level"))
                Files.createSymbolicLink(
                        standby.resolve("level.dat"), foreign.resolve("level.dat"));
            if (kind.equals("lock")) {
                Files.createFile(standby.resolve("level.dat"));
                Files.createFile(standby.resolve("session.lock"));
            }
        }
        runSupervisor(74, "touch started");
        assertFalse(Files.exists(container.resolve("started")));
        assertEquals("safe", Files.readString(foreign.resolve("level.dat")));
        assertTrue(Files.exists(container.resolve(MARKER)));
    }

    private void runSupervisor(int expected, String command) throws Exception {
        runSupervisor(expected, command, "2");
    }

    private void runSupervisor(int expected, String command, String keep) throws Exception {
        ProcessBuilder builder =
                new ProcessBuilder("bash", SCRIPT.toString(), "--", "bash", "-c", command)
                        .directory(container.toFile())
                        .redirectErrorStream(true);
        builder.environment().remove("BASH_ENV");
        builder.environment().put("CC_BINGO_RETIRED_KEEP", keep);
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
