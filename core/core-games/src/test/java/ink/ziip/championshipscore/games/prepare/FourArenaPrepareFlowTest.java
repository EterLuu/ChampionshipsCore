package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class FourArenaPrepareFlowTest {
    @TempDir Path directory;
    private Object previousServer;
    private TestPlugin plugin;
    private World world;
    private Player player;
    private RecordingWorldEdit worldEdit;
    private FourArenaConfig config;
    private PrepareSession session;
    private boolean canSave;
    private Location teleported;
    private int particles;
    private int snapshots;
    private int worldSaves;

    @BeforeEach
    void setup() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", directory.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> "arena-world";
                                    case "getKey" -> NamespacedKey.minecraft("arena-world");
                                    case "getNearbyEntities" -> List.of();
                                    case "save" -> {
                                        worldSaves++;
                                        yield null;
                                    }
                                    case "equals" -> p == a[0];
                                    case "hashCode" -> System.identityHashCode(p);
                                    default -> throw new AssertionError(m.getName());
                                });
        Server server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getWorld" -> world;
                                    default -> throw new AssertionError(m.getName());
                                });
        field(Bukkit.class, "server").set(null, server);
        set(plugin, "server", server);
        player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getWorld" -> world;
                                    case "teleport" -> {
                                        teleported = (Location) a[0];
                                        yield true;
                                    }
                                    case "sendMessage" -> null;
                                    case "spawnParticle" -> {
                                        particles++;
                                        assertTrue(
                                                new Vector(
                                                                        (double) a[1],
                                                                        (double) a[2],
                                                                        (double) a[3])
                                                                .distanceSquared(
                                                                        new Vector(72.5, 22, -38.5))
                                                        <= 96 * 96);
                                        yield null;
                                    }
                                    case "getLocation" ->
                                            new Location(world, 72.5, 22, -38.5, 45F, 10F);
                                    default -> throw new AssertionError(m.getName());
                                });
        worldEdit = allocate(RecordingWorldEdit.class);
        worldEdit.selection = new Vector[] {new Vector(70, 20, -40), new Vector(102, 30, -8)};
        worldEdit.size = new Vector(33, 11, 33);
        worldEdit.pasted = new ArrayList<>();
        worldEdit.cleared = new ArrayList<>();
        set(plugin, "worldEditManager", worldEdit);
        canSave = true;
        MapEditorMessages.MAP_EDITOR_STEP_SCHEMATIC_SAVED = "saved %file%";
        MapEditorMessages.MAP_EDITOR_STEP_SCHEMATIC_SAVE_FAILED = "failed %detail%";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET = "total %count%, copies %copies%";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_TEMPLATE_MISSING = "missing template";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_INSTANCE_RUNNING = "instance running";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = "failed %detail%";
        MapEditorMessages.MAP_EDITOR_STEP_POINT_ADDED_CURRENT = "added %count%";
    }

    private void create(GameTypeEnum game) throws Exception {
        config =
                game == GameTypeEnum.FrostbiteShowdown
                        ? new FrostbiteConfig(plugin, "map-a")
                        : new LaserShowdownConfig(plugin, "map-a");
        set(config, "configuration", new YamlConfiguration());
        config.getConfiguration().set("dont-edit-this.version", 2);
        Path folder = directory.resolve(config.getFolderName());
        Files.createDirectories(folder);
        set(config, "configurationPath", folder.resolve("map-a.yml"));
        config.bindActiveRuntimeWorld("arena-world");
        if (config instanceof LaserShowdownConfig laser) laser.setTimer(90);
        config.bindRuntimeAssets(config.mapAssetsDir().toPath());
        assertTrue(config.markPrepareDirty());
        SetupTarget target =
                proxy(
                        SetupTarget.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "plugin" -> plugin;
                                    case "config" -> config;
                                    case "name" -> "map-a";
                                    case "worldName" -> "arena-world";
                                    case "canSaveMap" -> canSave;
                                    case "saveMap" -> {
                                        snapshots++;
                                        yield CompletableFuture.completedFuture(true);
                                    }
                                    default -> throw new AssertionError(m.getName());
                                });
        PrepareFlowDefinition flow =
                game == GameTypeEnum.FrostbiteShowdown
                        ? new FrostbitePrepareFlow()
                        : new LaserShowdownPrepareFlow();
        session = new PrepareSession(plugin, game, "map-a", target, flow);
    }

    @Test
    void laserLaneEditsPersistOrderedLocalMaps() throws Exception {
        create(GameTypeEnum.LaserShowdown);
        var laser = (LaserShowdownConfig) config;
        laser.ensurePlayerSpawnPoints()
                .set(
                        "area1",
                        List.of(
                                java.util.Map.of("x", 1, "y", 2, "z", 3, "yaw", 4, "pitch", 5),
                                java.util.Map.of("x", 6, "y", 7, "z", 8, "yaw", 9, "pitch", 10)));
        MapEditorMessages.MAP_EDITOR_STEP_UPDATED = "updated %order%";
        MapEditorMessages.MAP_EDITOR_STEP_POINT_ADJUSTED_TO = "moved %order%";
        MapEditorMessages.MAP_EDITOR_STEP_DELETED = "deleted %order%";
        var step = session.step("spawns");
        step.listAdd(session, player);
        step.listSetOrder(session, player, 2, 1);
        step.listEdit(session, player, 2);
        step.listRemove(session, player, 0);
        var saved = new YamlConfiguration();
        saved.load(config.configFile().toFile());
        var rows = saved.getMapList("player-spawn-points.area1");
        assertEquals(2, rows.size());
        for (var row : rows)
            assertEquals(List.of("x", "y", "z", "yaw", "pitch"), new ArrayList<>(row.keySet()));
        assertEquals(
                new ConfiguredLocation(null, 1, 2, 3, 4f, 5f),
                ConfiguredLocation.read(rows.getFirst()));
        assertEquals(
                new ConfiguredLocation(null, 72.5, 22, -38.5, 45f, 10f),
                ConfiguredLocation.read(rows.getLast()));
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void generatesThreePhysicalCopiesAndTranslatesGameplayPointsAndBoundaries(GameTypeEnum game)
            throws Exception {
        create(game);
        session.step("schematic").capture(session, player);
        assertTrue(Files.isRegularFile(config.mapSchematicsDir().toPath().resolve("arena.schem")));
        assertEquals(new Vector(70, 20, -40), config.getArenaMin());
        assertEquals(new Vector(102, 30, -8), config.getArenaMax());
        assertFalse(session.step("stamp").isSet(session));
        session.step("stamp").stamp(session, player, 4);
        assertEquals(
                List.of(
                        new Vector(246, 20, -40),
                        new Vector(70, 20, 136),
                        new Vector(246, 20, 136)),
                worldEdit.pasted);
        assertTrue(worldEdit.cleared.isEmpty());
        assertTrue(config.isCopyLayoutCurrent());
        assertTrue(session.step("stamp").isSet(session));
        if (config instanceof FrostbiteConfig frostbite) {
            frostbite.setSpectatorSpawnPoint(new Location(world, 80, 28, -30));
            frostbite.setSpawnPoints(
                    Collections.nCopies(
                            16, new ConfiguredLocation(null, 72.5, 22, -38.5, 45f, 10f)));
            frostbite.setItemPoints(
                    List.of(new ConfiguredLocation(null, 75.5, 22, -35.5, -90f, 5f)));
            frostbite.validate();
            assertEquals(new Vector(248.5, 22, 137.5), frostbite.spawns(3).getFirst().toVector());
            assertEquals(
                    new Vector(251.5, 22, 140.5),
                    frostbite.point(frostbite.getItemPoints().getFirst(), 3).toVector());
            assertTrue(frostbite.contains(frostbite.spawns(3).getFirst(), 3));
            assertFalse(frostbite.contains(frostbite.spawns(3).getFirst(), 0));
        } else {
            LaserShowdownConfig laser = (LaserShowdownConfig) config;
            laser.setSpectatorSpawnPoint(new Location(world, 80, 28, -30));
            laser.ensurePlayerSpawnPoints()
                    .set(
                            "area1",
                            List.of(
                                    java.util.Map.of(
                                            "x", 72.5, "y", 22, "z", -38.5, "yaw", 45, "pitch",
                                            10)));
            laser.ensurePlayerSpawnPoints()
                    .set(
                            "area2",
                            List.of(
                                    java.util.Map.of(
                                            "x", 999, "y", 22, "z", 999, "yaw", 0, "pitch", 0)));
            laser.validate();
            Location fourth = laser.arenaSpawns().get(3).getFirst();
            assertEquals(new Location(world, 248.5, 22, 137.5, 45F, 10F), fourth);
            assertTrue(laser.contains(fourth, 3));
            assertFalse(laser.contains(fourth, 0));
            var area =
                    ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager.layout(
                            laser);
            assertEquals(4, area.subArenaCount());
            laser.ensurePlayerSpawnPoints().set("area1", List.of());
            assertTrue(
                    ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager.layout(
                                    laser)
                            .playableSubArenaIndices()
                            .isEmpty(),
                    "live edits must replace the spawn cache");
            laser.ensurePlayerSpawnPoints()
                    .set(
                            "area1",
                            List.of(
                                    java.util.Map.of(
                                            "x", 72.5, "y", 22, "z", -38.5, "yaw", 45, "pitch",
                                            10)));
            assertEquals(
                    List.of(0, 1, 2, 3),
                    ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager.layout(
                                    laser)
                            .playableSubArenaIndices());
        }
        config.saveOptions();
        assertTrue(session.getFlow().validate(session).isEmpty());
        assertTrue(session.getFlow().publish(session).join());
        assertEquals(1, snapshots);
        assertEquals(0, worldSaves);
        config.markPreparePublished();
        assertTrue(config.isPrepareReady());
        YamlConfiguration saved =
                YamlConfiguration.loadConfiguration(
                        directory.resolve(config.getFolderName() + "map-a.yml").toFile());
        assertEquals(new Vector(176, 0, 176), VectorConfig.read(saved.get("replication.step")));
        assertTrue(saved.getBoolean("replication.generated"));
        FourArenaConfig reloaded =
                game == GameTypeEnum.FrostbiteShowdown
                        ? new FrostbiteConfig(plugin, "map-a")
                        : new LaserShowdownConfig(plugin, "map-a");
        reloaded.loadFromConfiguration(saved);
        assertTrue(reloaded.isCopyLayoutCurrent());
        assertEquals(config.getCopyGrid().origin(3), reloaded.getCopyGrid().origin(3));
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void recapturingInvalidatesCopiesAndRegenerationClearsOnlyTheOldReplicas(GameTypeEnum game)
            throws Exception {
        create(game);
        session.step("schematic").capture(session, player);
        session.step("stamp").stamp(session, player, 4);
        config.markPreparePublished();
        worldEdit.pasted.clear();
        worldEdit.selection[1] = new Vector(134, 30, -8);
        worldEdit.size = new Vector(65, 11, 33);
        session.step("schematic").capture(session, player);
        assertFalse(config.isCopyLayoutCurrent());
        assertFalse(config.isPrepareReady());
        assertFalse(session.isStamped());
        session.step("stamp").stamp(session, player, 4);
        assertEquals(
                List.of(
                        new Cleared(new Vector(246, 20, -40), new Vector(33, 11, 33)),
                        new Cleared(new Vector(70, 20, 136), new Vector(33, 11, 33)),
                        new Cleared(new Vector(246, 20, 136), new Vector(33, 11, 33))),
                worldEdit.cleared);
        assertEquals(
                List.of(
                        new Vector(278, 20, -40),
                        new Vector(70, 20, 136),
                        new Vector(278, 20, 136)),
                worldEdit.pasted);
        assertTrue(config.isCopyLayoutCurrent());
        assertTrue(config.isPrepareDirty());
        session.step("schematic").capture(session, player);
        assertFalse(
                config.isCopyLayoutCurrent(),
                "even unchanged dimensions require regeneration after recapture");
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void missingTemplateWrongCountBusyMapAndDimensionMismatchCannotModifyTerrain(GameTypeEnum game)
            throws Exception {
        create(game);
        assertTrue(session.step("stamp").stamp(session, player, 4).contains("missing template"));
        session.step("schematic").capture(session, player);
        for (int count : new int[] {0, 1, 3, 5})
            session.step("stamp").stamp(session, player, count);
        canSave = false;
        assertTrue(session.step("stamp").stamp(session, player, 4).contains("instance running"));
        assertTrue(session.step("schematic").capture(session, player).contains("instance running"));
        canSave = true;
        worldEdit.size = new Vector(65, 11, 33);
        assertTrue(session.step("stamp").stamp(session, player, 4).contains("failed"));
        assertTrue(worldEdit.pasted.isEmpty());
        assertTrue(worldEdit.cleared.isEmpty());
        assertFalse(config.hasCopyLayout());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void overlappingNewSourceIsProtectedFromOldReplicaCleanup(GameTypeEnum game) throws Exception {
        create(game);
        session.step("schematic").capture(session, player);
        session.step("stamp").stamp(session, player, 4);
        worldEdit.pasted.clear();
        worldEdit.selection = new Vector[] {new Vector(246, 20, -40), new Vector(278, 30, -8)};
        session.step("schematic").capture(session, player);
        assertTrue(session.step("stamp").stamp(session, player, 4).contains("failed"));
        assertTrue(worldEdit.pasted.isEmpty());
        assertTrue(worldEdit.cleared.isEmpty());
        assertFalse(config.isCopyLayoutCurrent());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void failedPasteLeavesMapDirtyAndCannotPublishTheOldGeneratedRevision(GameTypeEnum game)
            throws Exception {
        create(game);
        session.step("schematic").capture(session, player);
        session.step("stamp").stamp(session, player, 4);
        config.markPreparePublished();
        worldEdit.failPaste = true;
        assertTrue(session.step("stamp").stamp(session, player, 4).contains("failed"));
        assertFalse(config.isPrepareReady());
        assertFalse(session.step("stamp").isSet(session));
        assertFalse(session.getFlow().validate(session).isEmpty());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "LaserShowdown"})
    void prebuiltMapsRetainTheirPublishedStateAndCoordinatesUntilTemplateCapture(GameTypeEnum game)
            throws Exception {
        create(game);
        config.setArenaMin(new Vector(70, 20, -40));
        config.setArenaMax(new Vector(102, 30, -8));
        config.markPrepareWorldBuilt();
        config.markPreparePublished();
        assertTrue(config.isPrepareReady());
        if (config instanceof FrostbiteConfig frostbite) {
            assertEquals(new Vector(256, 0, 256), frostbite.offset(3));
            assertEquals(new Vector(358, 30, 248), frostbite.getAreaPos2());
        } else {
            LaserShowdownConfig laser = (LaserShowdownConfig) config;
            laser.setArenaMin(new Vector(-400, -40, -300));
            laser.setArenaMax(new Vector(400, 120, 300));
            laser.ensurePlayerSpawnPoints()
                    .set(
                            "area1",
                            List.of(
                                    java.util.Map.of(
                                            "x", 72.5, "y", 22, "z", -38.5, "yaw", 0, "pitch", 0)));
            laser.ensurePlayerSpawnPoints()
                    .set(
                            "area2",
                            List.of(
                                    java.util.Map.of(
                                            "x", -75.5, "y", 22, "z", 138.5, "yaw", 90, "pitch",
                                            0)));
            assertEquals(
                    new Vector(-75.5, 22, 138.5), laser.arenaSpawns().get(1).getFirst().toVector());
            assertEquals(new Vector(-400, -40, -300), laser.getAreaPos1());
        }
        worldEdit.failSave = true;
        assertTrue(session.step("schematic").capture(session, player).contains("failed"));
        assertTrue(config.isPrepareReady());
        assertFalse(config.isTemplateCaptured());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"LaserShowdown", "FrostbiteShowdown"})
    void prebuiltPublishRequiresRealPointsButNeverCapturesOrPastes(GameTypeEnum game)
            throws Exception {
        create(game);
        config.setArenaMin(worldEdit.selection[0]);
        config.setArenaMax(worldEdit.selection[1]);
        config.setSpectatorSpawnPoint(player.getLocation());
        var point = java.util.Map.of("x", 72.5, "y", 22, "z", -38.5, "yaw", 45, "pitch", 10);
        assertEquals(ReplicationMode.PREBUILT, session.replication().mode());
        if (config instanceof LaserShowdownConfig laser) {
            for (int i = 1; i <= 4; i++) {
                assertFalse(session.getFlow().validate(session).isEmpty());
                laser.ensurePlayerSpawnPoints().set("area" + i, List.of(point));
            }
            assertNotNull(session.step("spawns_area4"));
        } else {
            FrostbiteConfig frost = (FrostbiteConfig) config;
            frost.setCopySpacing(320);
            frost.setSpawnPoints(Collections.nCopies(16, ConfiguredLocation.read(point)));
            frost.setItemPoints(List.of(new ConfiguredLocation(null, 170, 24, -22, 0f, 0f)));
            assertFalse(session.getFlow().validate(session).isEmpty());
            frost.setItemPoints(List.of(ConfiguredLocation.read(point)));
        }
        assertFalse(session.replicasOutdated());
        assertTrue(
                PrepareFixture.create().preparePublication(session, player),
                () -> session.getFlow().validate(session).toString());
        assertTrue(session.getFlow().publish(session).join());
        assertEquals(1, snapshots);
        assertEquals(0, worldEdit.captures);
        assertTrue(worldEdit.pasted.isEmpty() && worldEdit.cleared.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"LaserShowdown", "FrostbiteShowdown"})
    void inspectAndPreviewAreReadOnlyAndDistanceBounded(GameTypeEnum game) throws Exception {
        create(game);
        config.setArenaMin(worldEdit.selection[0]);
        config.setArenaMax(new Vector(10000000, 30, -8));
        config.setSpectatorSpawnPoint(player.getLocation());
        config.setIntroductionSpawnPoint(new Location(world, 9999, 22, -38));
        var before = config.getPrepareEditVersion();
        StudioGeometry.inspect(session, player, "spectator_spawn");
        assertEquals(player.getLocation(), teleported);
        StudioGeometry.inspect(session, player, "schematic");
        assertArrayEquals(
                new Vector[] {config.getArenaMin(), config.getArenaMax()}, worldEdit.restored);
        assertFalse(session.visualizerEnabled());
        session.toggleVisualizer();
        StudioVisualizer.render(session, player);
        assertTrue(particles > 18 && particles <= StudioVisualizer.LIMIT);
        int seen = particles;
        session.toggleVisualizer();
        StudioVisualizer.render(session, player);
        assertEquals(seen, particles);
        assertEquals(before, config.getPrepareEditVersion());
        assertEquals(0, worldSaves);
        assertTrue(worldEdit.pasted.isEmpty() && worldEdit.cleared.isEmpty());
    }

    @org.junit.jupiter.api.Test
    void explicitConversionAndSourceEditsSyncBeforeValidation() throws Exception {
        create(GameTypeEnum.LaserShowdown);
        config.setArenaMin(worldEdit.selection[0]);
        config.setArenaMax(worldEdit.selection[1]);
        config.setSpectatorSpawnPoint(player.getLocation());
        ((LaserShowdownConfig) config)
                .ensurePlayerSpawnPoints()
                .set(
                        "area1",
                        List.of(
                                java.util.Map.of(
                                        "x", 72.5, "y", 22, "z", -38.5, "yaw", 45, "pitch", 10)));
        session.replication().toggleMode();
        assertTrue(session.replicasOutdated());
        var manager = PrepareFixture.create();
        assertTrue(manager.preparePublication(session, player));
        assertEquals(3, worldEdit.pasted.size());
        assertFalse(session.replicasOutdated());
        session.sourceChanged(new Vector(0, 0, 0));
        assertTrue(manager.preparePublication(session, player));
        assertEquals(1, worldEdit.captures);
        session.sourceChanged(new Vector(80, 25, -20));
        assertTrue(session.replicasOutdated());
        assertTrue(manager.preparePublication(session, player));
        assertEquals(6, worldEdit.pasted.size());
        session.replication().selectSource(config.getArenaMin(), new Vector(134, 30, -8));
        assertTrue(session.replicasOutdated());
        worldEdit.failPaste = true;
        assertFalse(manager.preparePublication(session, player));
        assertTrue(session.replicasOutdated());
        worldEdit.failPaste = false;
        assertTrue(manager.preparePublication(session, player));
        assertEquals(new Vector(65, 11, 33), config.getCopySize());
    }

    private record Cleared(Vector origin, Vector size) {}

    private static class RecordingWorldEdit extends WorldEditManager {
        Vector[] selection;
        Vector size;
        List<Vector> pasted;
        List<Cleared> cleared;
        Vector[] restored;
        int captures;

        @Override
        public void setPlayerSelection(Player player, Vector min, Vector max) {
            restored = new Vector[] {min, max};
        }

        @Override
        public void saveCuboidAsSchematic(World world, Vector min, Vector dimensions, File file)
                throws IOException {
            captures++;
            size = dimensions.clone();
            Files.write(file.toPath(), new byte[] {1});
        }

        boolean failSave;
        boolean failPaste;

        private RecordingWorldEdit() {
            super(null);
        }

        @Override
        public Vector[] getPlayerSelection(Player player, boolean blockVector) {
            return new Vector[] {selection[0].clone(), selection[1].clone()};
        }

        @Override
        public void saveSelectionAsSchematic(Player player, File file) throws IOException {
            if (failSave) throw new IOException("selection unavailable");
            Files.write(file.toPath(), new byte[] {1});
        }

        @Override
        public Vector getSchematicDimensions(File file) {
            return size.clone();
        }

        @Override
        public void pasteSchematic(World world, File file, int x, int y, int z) throws IOException {
            if (failPaste) throw new IOException("paste failed");
            pasted.add(new Vector(x, y, z));
        }

        @Override
        public void clearCuboid(World world, Vector origin, Vector size) {
            cleared.add(new Cleared(origin.clone(), size.clone()));
        }
    }
}
