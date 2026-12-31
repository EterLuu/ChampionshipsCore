package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.RobotManager;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.*;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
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
    private final Map<Vector, Material> changes = new HashMap<>();
    private int reads, checkedSpots;
    private int supportedSpots = Integer.MAX_VALUE;
    private Player player;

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

        edits.writes = new ArrayList<>();
        set(plugin, "worldEditManager", edits);
        var solid =
                proxy(
                        Switch.class,
                        (o, m, a) ->
                                switch (m.getName()) {
                                    case "isFaceSturdy" -> true;
                                    case "isSupported" -> ++checkedSpots <= supportedSpots;
                                    case "setAttachedFace", "setFacing" -> null;
                                    default -> throw new AssertionError(m);
                                });
        var cube = proxy(VoxelShape.class, (o, m, a) -> List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
        world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> "sandbox";
                                    case "rayTraceBlocks" -> {
                                        assertEquals(FluidCollisionMode.NEVER, a[3]);
                                        assertEquals(false, a[4]);
                                        yield (double) a[2] > 5
                                                ? new RayTraceResult(new Vector())
                                                : null;
                                    }
                                    case "getBlockAt" -> {
                                        reads++;
                                        Vector point =
                                                new Vector((int) a[0], (int) a[1], (int) a[2]);
                                        var type = changes.getOrDefault(point, material(point));
                                        yield proxy(
                                                Block.class,
                                                (block, method, args) ->
                                                        switch (method.getName()) {
                                                            case "isSolid" -> type != Material.AIR;
                                                            case "isPassable" ->
                                                                    type == Material.AIR;
                                                            case "isLiquid" -> false;
                                                            case "getType" -> type;
                                                            case "getBlockData" -> solid;
                                                            case "getCollisionShape" -> cube;
                                                            default ->
                                                                    throw new AssertionError(
                                                                            method);
                                                        });
                                    }
                                    case "getNearbyEntities" -> List.of();
                                    default -> throw new AssertionError(m);
                                });
        player = proxy(Player.class, (p, m, a) -> m.getName().equals("getWorld") ? world : null);
        var scheduler = proxy(BukkitScheduler.class, (p, m, a) -> null);
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getScheduler" -> scheduler;
                                    case "createBlockData" -> solid;
                                    case "getWorld" -> world;
                                    default -> throw new AssertionError(m);
                                });
        set(plugin, "server", server);
        field(Bukkit.class, "server").set(null, server);
        CourseFixture.yaml().save(folder.resolve("map.yml").toFile());
        config = load();
        edits.course = config.getCourse();
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    private RobotConfig load() {
        var result = new RobotConfig(plugin, "venue");
        assertTrue(
                result.initializeTemplateConfiguration(
                        folder.resolve("map.yml"), folder.resolve("assets")));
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

    private Material material(Vector at) {
        var c = config.getCourse();
        int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
        int lane = Math.round(x / -123f);
        x += lane * 123;
        var w = c.warehouse();
        if (w.barrel(x, y, z)) return Material.BARREL;
        if (w.chest(0).at(x, y, z) || w.chest(3).at(x, y, z)) return Material.CHEST;
        if (w.stockSlot(x, y, z) >= 0) return Material.GOLD_BLOCK;
        for (var s : c.slider().stations()) {
            if (z == s.trench() && x == s.railX(0) && y == 0) return Material.OCHRE_FROGLIGHT;
            if (z == s.screen().z() && y >= 5) return Material.QUARTZ_BLOCK;
        }
        if (y == 0) return Material.STONE;
        var j = c.joint();
        if (j.button().contains(x, y, z)) return JointPlaza.BUTTON_IDLE;
        if (z == 50 && y <= 3 && (x == 8 || x == 12)) return JointPlaza.LAMP_OFF;
        if (j.gray().contains(x, y, z)) return j.loadMaterial(JointPlaza.Side.WEST, x);
        if (j.white().contains(x, y, z)) return j.loadMaterial(JointPlaza.Side.EAST, x);
        if (z >= 60 && z <= 66 && y >= 2 && y <= 8 && (x == -5 || x == 22))
            return (z == 60 || z == 66) && (y == 2 || y == 8)
                    ? Material.IRON_BLOCK
                    : Material.OAK_PLANKS;
        if (z == -25 || z == -6 || z == -5 || z == 14 || z == 19 || z == 38 || z == 82 || z == 141)
            return Material.RED_STAINED_GLASS;
        return Material.AIR;
    }

    @Test
    void emptyVenueOrWrongWorldNeverStartsACopy() throws Exception {
        World other = proxy(World.class, (p, m, a) -> "other");
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, other, config, 2));
        var blank = new RobotConfig(plugin, "empty");
        assertTrue(
                blank.createTemplateDraft(
                        folder.resolve("empty/map.yml"), folder.resolve("empty/assets")));
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, blank, 2));
        assertEquals(0, reads);
        var doc = CourseFixture.yaml();
        StudioReplication.invalidateImport(GameTypeEnum.IAmNotARobot, doc);
        config.loadFromConfiguration(doc);
        assertFalse(config.isPrepareReady());
        changes.put(new Vector(-6, 0, -27), Material.AIR);
        assertThrows(
                IOException.class, () -> RobotPrepareFlow.configureLanes(plugin, world, config, 2));
        assertTrue(edits.writes.isEmpty());
        assertEquals(0, edits.snapshots);
    }

    @Test
    void publicationChecksAllLanesWhileChecklistDoesNotLoadChunks() throws Exception {
        config.setLanes(3);
        var editor = session(config);
        var flow = editor.getFlow();
        assertEquals(List.of(), flow.validate(editor));
        for (var fault :
                List.of(
                        new Vector(-6, 0, -27),
                        new Vector(4, 0, -17),
                        new Vector(7, 0, 154),
                        new Vector(7, 0, 83),
                        new Vector(7, 1, 141),
                        new Vector(7, 0, 41),
                        new Vector(-6, 2, -6),
                        new Vector(-8, 2, -6),
                        new Vector(4, 1, 11),
                        new Vector(-8, 2, 4),
                        new Vector(0, 1, -1),
                        new Vector(5, 0, 20),
                        new Vector(0, 6, 19),
                        new Vector(4, 2, 60),
                        new Vector(13, 2, 60),
                        new Vector(10, 1, 50),
                        new Vector(12, 3, 50))) {
            var point = fault.clone().add(config.laneDelta(2));
            changes.put(point, Material.AIR);
            int before = reads;
            assertTrue(flow.validateForDisplay(editor).isEmpty());
            assertEquals(before, reads);
            var errors = flow.validate(editor);
            String coords = point.getBlockX() + ", " + point.getBlockY() + ", " + point.getBlockZ();
            assertTrue(errors.stream().anyMatch(e -> e.contains(coords)), coords + errors);
            changes.clear();
        }
        changes.put(new Vector(14, 2, -12), Material.STONE);
        assertFalse(flow.validate(editor).isEmpty());
        changes.clear();
        for (int x = 5; x <= 12; x++) changes.put(new Vector(x, 1, 149), Material.STONE);
        assertFalse(flow.validate(editor).isEmpty());
        assertTrue(edits.writes.isEmpty());
    }

    @Test
    void publicationStopsAtFortyAndReportsTheActualShortfall() {
        // Include the whole inspection with synthetic collision and outline queries. Report the
        // median across lanes without making test success depend on JVM warm-up or runner load.
        config.setLanes(5);
        for (int available : List.of(40, 13)) {
            supportedSpots = available;
            long[] times = new long[config.getLanes()];
            for (int lane = 0; lane < times.length; lane++) {
                checkedSpots = 0;
                var inspection = new CourseInspection(world, config.laneDelta(lane));
                long start = System.nanoTime();
                var errors = inspection.check(config.getCourse());
                times[lane] = System.nanoTime() - start;
                if (available == 40) {
                    assertTrue(errors.isEmpty(), errors::toString);
                    assertEquals(40, checkedSpots);
                } else {
                    assertEquals(1, errors.size());
                    assertTrue(
                            errors.getFirst().contains("13") && errors.getFirst().contains("40"),
                            errors::toString);
                }
            }
            Arrays.sort(times);
            System.out.printf(
                    Locale.ROOT,
                    "Synthetic park 41x13x58, %d spots, median %.1f ms per lane%n",
                    available,
                    times[times.length / 2] / 1e6);
        }
    }

    @Test
    void parkRejectsDecorativeButtonsAndBlockedExits() {
        var inspection = new CourseInspection(world, new Vector());
        changes.put(new Vector(9, 1, 109), Material.OAK_BUTTON);
        for (int x = 7; x <= 11; x++) changes.put(new Vector(x, 1, 140), Material.STONE);
        var errors = inspection.check(config.getCourse());
        assertTrue(errors.stream().anyMatch(e -> e.contains("9, 1, 109")), errors::toString);
        assertTrue(errors.stream().anyMatch(e -> e.contains("7, 1, 140")), errors::toString);
    }

    @Test
    void interruptedGrowthBlocksPublicationAndRetryClearsOnlyClaimedCopies() throws Exception {
        var editor = session(config);
        editor.replication().changeCount(5);
        editor.replication().changeCount(3);
        assertEquals(1, load().lanesToClear());
        edits.failCopy = 2;
        String failed = MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED;
        String success = MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET;
        try {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = "failed %detail%";
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET = "saved %count%";
            assertThrows(IOException.class, () -> editor.replication().sync(player));
            var restarted = load();
            assertEquals(3, restarted.lanesToClear());
            assertFalse(restarted.isPrepareReady());
            assertFalse(restarted.markPreparePublished());
            var next = session(restarted);
            edits.writes.clear();
            next.replication().changeCount(1);
            next.replication().sync(player);
            assertEquals(List.of(config.grid().origin(1), config.grid().origin(2)), edits.writes);
            assertTrue(next.getFlow().validate(next).isEmpty());
            assertTrue(restarted.markPreparePublished());
            assertTrue(load().isPrepareReady());
        } finally {
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = failed;
            MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET = success;
        }
    }

    static class Edits extends WorldEditManager {
        VerificationCourse course;
        List<Vector> writes;
        int snapshots, failCopy;

        Edits() {
            super(null);
        }

        @Override
        public Vector getSchematicDimensions(File file) {
            return course.bounds().size();
        }

        @Override
        public void pasteSchematic(World world, File file, int x, int y, int z) throws IOException {
            var point = new Vector(x, y, z);
            writes.add(point);
            if (point.equals(course.grid().origin(failCopy)))
                throw new IOException("interrupted copy");
        }

        @Override
        public void clearCuboid(World world, Vector origin, Vector size) {
            writes.add(origin);
        }

        @Override
        public void saveCuboidAsSchematic(World world, Vector origin, Vector size, File output) {
            snapshots++;
            assertEquals(course.grid().origin(0), origin);
            assertEquals(course.bounds().size(), size);
        }
    }
}
