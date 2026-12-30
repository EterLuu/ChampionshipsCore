package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.games.iamnotarobot.RobotManager;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SprintStadium;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.structure.Palette;
import org.bukkit.structure.Structure;
import org.bukkit.structure.StructureManager;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

class RobotPrepareFlowTest {
    @TempDir Path folder;
    private Object previousServer;
    private TestPlugin plugin;
    private RobotConfig config;
    private World world;
    private Edits edits;
    private static final Vector ENTRY = new Vector(-6, 80, -119), FINISH = new Vector(9, 80, 150);

    @BeforeEach
    void setup() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        set(plugin, "logger", logger);
        edits = allocate(Edits.class);
        edits.blocks = new HashSet<>();
        edits.writes = new ArrayList<>();
        set(plugin, "worldEditManager", edits);
        world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> "sandbox";
                                    case "getBlockAt" -> {
                                        edits.reads++;
                                        Vector at = new Vector((int) a[0], (int) a[1], (int) a[2]);
                                        yield proxy(
                                                Block.class,
                                                (block, method, args) ->
                                                        switch (method.getName()) {
                                                            case "isEmpty" ->
                                                                    !edits.blocks.contains(at);
                                                            case "isSolid" ->
                                                                    edits.blocks.contains(at);
                                                            case "setType" -> {
                                                                edits.writes.add(at);
                                                                yield null;
                                                            }
                                                            default ->
                                                                    throw new AssertionError(
                                                                            method);
                                                        });
                                    }
                                    case "getNearbyEntities" -> List.of();
                                    default -> throw new AssertionError(m);
                                });
        Palette palette = proxy(Palette.class, (p, m, a) -> List.of());
        Structure structure = proxy(Structure.class, (p, m, a) -> List.of(palette));
        StructureManager structures = proxy(StructureManager.class, (p, m, a) -> structure);
        var scheduler = proxy(BukkitScheduler.class, (p, m, a) -> null);
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getStructureManager" -> structures;
                                    case "getScheduler" -> scheduler;
                                    case "getWorld" -> world;
                                    default -> throw new AssertionError(m);
                                });
        set(plugin, "server", server);
        field(Bukkit.class, "server").set(null, server);
        config = new RobotConfig(plugin, "venue");
        assertTrue(config.createDraft(folder, null));
        config.bindActiveRuntimeWorld("sandbox");
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    private RobotConfig load() {
        var result = new RobotConfig(plugin, "venue");
        assertTrue(result.initializeConfigurationChecked(folder));
        result.bindActiveRuntimeWorld("sandbox");
        return result;
    }

    @SuppressWarnings("unchecked")
    private RobotManager manager(RobotConfig map) throws Exception {
        var manager = new RobotManager(plugin);
        var area = allocate(ArenaSlot.class);
        set(area, "gameConfig", map);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        var areas = (Map<String, ArenaSlot>) field(RobotManager.class, "areas").get(manager);
        areas.put("venue", area);
        return manager;
    }

    private PrepareSession session(RobotConfig map) throws Exception {
        var target = manager(map).getSetupTarget(GameTypeEnum.IAmNotARobot, "venue");
        return new PrepareSession(
                plugin, GameTypeEnum.IAmNotARobot, "venue", target, new RobotPrepareFlow());
    }

    @Test
    void cannotMoveClaimedOrBuiltMasterEvenFromAnAlreadyOpenEditor() throws Exception {
        assertEquals(3, session(config).totalSteps());
        World other = proxy(World.class, (p, m, a) -> "other");
        assertTrue(config.beginMasterInitialization());
        assertTrue(config.completeMasterInitialization());
        edits.addFloors(0);
        config.recordLaneLayout(1);
        assertTrue(config.markPreparePublished());
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, other, config, 2));
        assertEquals("sandbox", config.runtimeWorldName());
        assertEquals("sandbox", load().runtimeWorldName());
        assertTrue(load().isPrepareReady());
        assertTrue(edits.writes.isEmpty());
    }

    @Test
    void runtimeWorldIsPrivateToTheWorkspace() {
        config.bindActiveRuntimeWorld("edit_robot");
        assertTrue(config.saveOptions());
        var loaded = new RobotConfig(plugin, "venue");
        assertTrue(loaded.initializeConfigurationChecked(folder));
        assertEquals("", loaded.runtimeWorldName());
        assertFalse(loaded.getConfiguration().contains("world-name"));
    }

    @ParameterizedTest
    @CsvSource({"-6, -119", "24, -119", "9, 150", "506, -119", "536, -119", "521, 150"})
    void publicationReadsLiveFloorsForEveryLaneButSidebarDoesNotLoadChunks(int x, int z)
            throws Exception {
        config.setLanes(3);
        assertTrue(config.markPrepareWorldBuilt());
        for (int lane = 0; lane < 3; lane++) edits.addFloors(lane);
        var session = session(load());
        var flow = session.getFlow();
        assertTrue(flow.validate(session).isEmpty());
        int reads = edits.reads;
        assertTrue(edits.blocks.remove(new Vector(x, 80, z)));
        assertTrue(flow.validateForDisplay(session).isEmpty());
        assertEquals(reads, edits.reads);
        assertTrue(flow.validate(session).stream().anyMatch(s -> s.contains(x + ", 80, " + z)));
        assertTrue(edits.writes.isEmpty());
    }

    @Test
    void interruptedGrowthBlocksPublicationAcrossRestartAndShrinkRemovesPartialCopies()
            throws Exception {
        Files.createDirectories(plugin.paths().robotStructuresDir());
        Files.createFile(plugin.paths().robotStructureFile(SprintStadium.STRUCTURE));
        config.setLanes(2);
        assertTrue(config.markPrepareWorldBuilt());
        assertTrue(config.markPreparePublished());
        edits.addFloors(0);
        edits.addFloors(1);
        var editor = session(config);
        assertTrue(editor.getFlow().validate(editor).isEmpty());
        edits.failCopy = 2;
        assertTrue(stamp(editor, 3).contains("interrupted copy"));
        // Both original lanes have intact floor samples, but the third paste was interrupted.
        assertTrue(editor.isStamped());
        assertFalse(editor.step("stamp").isSet(editor));
        assertFalse(editor.getFlow().validate(editor).isEmpty());
        var restarted = load();
        assertFalse(restarted.isPrepareReady());
        assertFalse(restarted.markPreparePublished());
        var next = session(restarted);
        assertFalse(next.getFlow().validate(next).isEmpty());
        edits.writes.clear();
        edits.failCopy = 0;
        assertTrue(stamp(next, 1).contains("generated 1"));
        assertEquals(
                List.of(
                        VerificationCourse.VENUE_GRID.origin(1),
                        VerificationCourse.VENUE_GRID.origin(2)),
                edits.writes);
        assertTrue(next.getFlow().validate(next).isEmpty());
        assertTrue(restarted.markPreparePublished());
        assertTrue(load().isPrepareReady());
        assertEquals(1, load().getLanes());
    }

    @Test
    void studioResizesOnlyClaimedLanesAndRefreshesTerrainOnPublish() throws Exception {
        Files.createDirectories(plugin.paths().robotStructuresDir());
        Files.createFile(plugin.paths().robotStructureFile(SprintStadium.STRUCTURE));
        config.setLanes(1);
        assertTrue(config.markPrepareWorldBuilt());
        edits.addFloors(0);
        var editor = session(config);
        editor.replication().changeCount(5);
        editor.replication().changeCount(2);
        assertEquals(1, load().lanesToClear());
        var player =
                proxy(Player.class, (p, m, a) -> m.getName().equals("getWorld") ? world : null);
        String generated = MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED;
        try {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED = "generated %count%";
            StudioReplication.syncReplicas(editor, player);
            assertEquals(List.of(VerificationCourse.VENUE_GRID.origin(1)), edits.writes);
            assertFalse(editor.replicasOutdated());
            editor.sourceChanged(ENTRY);
            assertTrue(editor.replicasOutdated());
            assertTrue(PrepareFixture.create().preparePublication(editor, player));
            assertEquals(2, edits.snapshots);
            assertTrue(
                    edits.writes.stream()
                            .allMatch(VerificationCourse.VENUE_GRID.origin(1)::equals));
        } finally {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED = generated;
        }
    }

    private String stamp(PrepareSession session, int count) {
        String failed = MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED;
        String generated = MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED;
        try {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = "failed %detail%";
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED = "generated %count%";
            var player = proxy(Player.class, (p, m, a) -> world);
            return session.step("stamp").stamp(session, player, count);
        } finally {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = failed;
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED = generated;
        }
    }

    @Test
    void aSilentNoOpPasteCannotBePublishedByThePresetInstaller() throws Exception {
        edits.skipCopy = true;
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 2));
        assertTrue(load().isPrepareWorldBuilt());
        assertFalse(load().markPreparePublished());
        assertFalse(load().isPrepareReady());
    }

    @Test
    void anExistingUnpublishedFileWithoutCreationHistoryNeverGrantsPermissionToPaste() {
        var unknown = new RobotConfig(plugin, "existing");
        assertTrue(unknown.initializeConfigurationChecked(folder));
        assertFalse(unknown.isPrepareWorldBuilt());
        assertFalse(unknown.isPreparePublished());
        assertEquals(0, unknown.getPrepareRevision());
        assertTrue(unknown.markPrepareDirty());
        assertThrows(
                IOException.class,
                () -> RobotPrepareFlow.configureLanes(plugin, world, unknown, 1));
        assertTrue(edits.writes.isEmpty());
        // A real draft may still be initialized after the editor closes and returns later.
        assertDoesNotThrow(() -> RobotPrepareFlow.configureLanes(plugin, world, load(), 1));
        assertTrue(load().isPrepareWorldBuilt());
    }

    @Test
    void rejectedOrUnloadedDefinitionIsNeverInitializedAgain() throws Exception {
        assertTrue(config.markPreparePublished());
        var existing = load();
        assertTrue(existing.isPreparePublished());
        assertFalse(existing.isPrepareWorldBuilt());
        assertFalse(new RobotConfig(plugin, "venue").createDraft(folder, "another"));
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, load(), 2));
        assertTrue(edits.writes.isEmpty());
        assertEquals("sandbox", load().runtimeWorldName());
        assertEquals(1, load().getPrepareRevision());
        assertTrue(load().isPreparePublished());
    }

    @Test
    void missingTemplateCannotMakeAPreviouslyBuiltMasterEligibleForSeeding() throws Exception {
        assertTrue(config.markPrepareWorldBuilt());
        assertTrue(config.markPreparePublished());
        assertTrue(config.markPrepareDirty());
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, load(), 1));
        assertTrue(edits.writes.isEmpty());
        assertTrue(load().isPrepareWorldBuilt());
    }

    @ParameterizedTest
    @CsvSource({"true,true,1", "false,true,4", "true,false,4", "false,false,1"})
    void missingFloorNeverAuthorizesRebuildingEvenWhenShrinkingToOne(
            boolean published, boolean entryMissing, int lanes) {
        config.setLanes(2);
        assertTrue(config.markPrepareWorldBuilt());
        if (published) assertTrue(config.markPreparePublished());
        edits.addFloors(0);
        edits.blocks.remove(entryMissing ? ENTRY : FINISH);
        var failure =
                assertThrows(
                        IOException.class,
                        () -> RobotPrepareFlow.configureLanes(plugin, world, load(), lanes));
        assertTrue(failure.getMessage().contains(entryMissing ? "-119" : "150"));
        assertTrue(edits.writes.isEmpty());
        assertEquals(0, edits.snapshots);
        assertEquals(2, load().getLanes());
        assertFalse(load().isPrepareReady());
        assertFalse(load().markPreparePublished());
    }

    @Test
    void firstStampClaimsTheMasterOnceAndRetriesOnlyGeneratedCopies() throws Exception {
        edits.failSnapshot = true;
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 3));
        assertTrue(edits.writes.contains(SprintStadium.GRID.origin(0)));
        assertTrue(load().isPrepareWorldBuilt());
        assertEquals(1, load().getLanes());
        edits.writes.clear();
        edits.failSnapshot = false;
        RobotPrepareFlow.configureLanes(plugin, world, load(), 3);
        assertEquals(
                List.of(
                        VerificationCourse.VENUE_GRID.origin(1),
                        VerificationCourse.VENUE_GRID.origin(2)),
                edits.writes);
    }

    @Test
    void cannotRetryInterruptedInitializationAsFreshDraftAfterRestart() throws Exception {
        edits.failSeed = true;
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 2));
        assertFalse(load().isPrepareWorldBuilt());
        assertEquals(1, edits.writes.size());
        edits.writes.clear();
        edits.failSeed = false;
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, load(), 2));
        assertTrue(edits.writes.isEmpty());
    }

    @Test
    void validMasterIsSnapshottedBeforeClearingAndOneLaneKeepsItIntact() throws Exception {
        config.setLanes(2);
        assertTrue(config.markPrepareWorldBuilt());
        edits.addFloors(0);
        edits.failSnapshot = true;
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 3));
        assertTrue(edits.writes.isEmpty());
        RobotPrepareFlow.configureLanes(plugin, world, config, 1);
        assertEquals(List.of(VerificationCourse.VENUE_GRID.origin(1)), edits.writes);
        assertEquals(1, edits.snapshots);
    }

    @Test
    void failedMetadataWriteStopsBeforeTheFirstPaste() throws Exception {
        set(config, "configurationPath", folder);
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 2));
        assertTrue(edits.writes.isEmpty());
        assertFalse(load().isPrepareWorldBuilt());
    }

    @Test
    void failedBuildCommitDoesNotRearmInitializationAfterRestart() throws Exception {
        assertTrue(config.beginMasterInitialization());
        set(config, "configurationPath", folder);
        assertFalse(config.completeMasterInitialization());
        // Even when both floor samples have since been removed, the interrupted build owns Copy 0.
        var restarted = load();
        assertFalse(restarted.isPrepareWorldBuilt());
        assertThrows(
                IOException.class,
                () -> RobotPrepareFlow.configureLanes(plugin, world, restarted, 2));
        assertTrue(edits.writes.isEmpty());
    }

    @Test
    void failedPublicationKeepsThePhysicalMasterAsAnUnpublishedDraft() throws Exception {
        RobotPrepareFlow.configureLanes(plugin, world, config, 1);
        config.recordLaneLayout(1);
        set(config, "configurationPath", folder);
        assertFalse(config.markPreparePublished());
        assertFalse(config.isPreparePublished());
        assertFalse(config.isPrepareReady());
        assertTrue(load().isPrepareWorldBuilt());
        assertFalse(load().isPreparePublished());
    }

    @Test
    void missingDraftMetadataOrExistingTerrainCannotAuthorizeInitialization() {
        config.getConfiguration().set("prepare.world-built", null);
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 2));
        edits.blocks.add(ENTRY);
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, load(), 2));
        assertTrue(edits.writes.isEmpty());
    }

    static class Edits extends WorldEditManager {
        Set<Vector> blocks;
        List<Vector> writes;
        int snapshots, reads, failCopy;
        boolean failSeed, failSnapshot, skipCopy;

        Edits() {
            super(null);
        }

        void addFloors(int lane) {
            for (int x : new int[] {-6, 4, 14, 24})
                blocks.add(new Vector(x + 256 * lane, 80, -119));
            blocks.add(new Vector(9 + 256 * lane, 80, VerificationCourse.FINISH));
        }

        @Override
        public Vector getSchematicDimensions(File file) {
            return VerificationCourse.VENUE_SIZE.clone();
        }

        @Override
        public void pasteSchematic(World world, File file, int x, int y, int z) throws IOException {
            writes.add(new Vector(x, y, z));
            if (failSeed) throw new IOException("interrupted");
            if (file.getName().equals("venue.schem")) {
                int lane = (x - VerificationCourse.VENUE_GRID.origin(0).getBlockX()) / 256;
                if (lane == failCopy) throw new IOException("interrupted copy");
                if (!skipCopy) addFloors(lane);
            } else addFloors(0);
        }

        @Override
        public void clearCuboid(World world, Vector origin, Vector size) {
            writes.add(origin);
            blocks.removeIf(point -> point.isInAABB(origin, origin.clone().add(size)));
        }

        @Override
        public void saveCuboidAsSchematic(World world, Vector origin, Vector size, File output)
                throws IOException {
            snapshots++;
            assertEquals(VerificationCourse.VENUE_GRID.origin(0), origin);
            if (failSnapshot) throw new IOException("snapshot failure");
        }
    }
}
