package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.geometry.LaserBoxGeometry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class LaserBoxPrepareFlowTest {
    @TempDir Path directory;
    private Object previousServer;
    private LaserBoxConfig config;
    private PrepareSession session;
    private RecordingWorldEdit worldEdit;
    private Player player;
    private World world;
    private boolean canSave;
    private int worldSaves;

    @BeforeEach
    void setup() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        TestPlugin plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", directory.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> "shared-world";
                                    case "getNearbyEntities" -> List.of();
                                    case "save" -> {
                                        worldSaves++;
                                        yield null;
                                    }
                                    case "equals" -> p == a[0];
                                    case "hashCode" -> System.identityHashCode(p);
                                    default -> throw new AssertionError(m.getName());
                                });
        BukkitScheduler scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runTask")) {
                                ((Runnable) a[1]).run();
                                return null;
                            }
                            throw new AssertionError(m.getName());
                        });
        Server server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getWorld" -> world;
                                    case "getScheduler" -> scheduler;
                                    case "getPlayer" -> player;
                                    default -> throw new AssertionError(m.getName());
                                });
        field(Bukkit.class, "server").set(null, server);
        set(plugin, "server", server);
        var id = java.util.UUID.randomUUID();
        player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getWorld" -> world;
                                    case "getUniqueId" -> id;
                                    case "isOnline", "teleport" -> true;
                                    default -> throw new AssertionError(m.getName());
                                });
        worldEdit = allocate(RecordingWorldEdit.class);
        worldEdit.selection = new Vector[] {new Vector(70, 20, -40), new Vector(102, 30, -8)};
        worldEdit.size = new Vector(33, 11, 33);
        worldEdit.pasted = new ArrayList<>();
        worldEdit.cleared = new ArrayList<>();
        set(plugin, "worldEditManager", worldEdit);
        config = new LaserBoxConfig(plugin, "map-a");
        set(config, "configuration", new YamlConfiguration());
        Files.createDirectories(directory.resolve("laserbox"));
        set(config, "configurationPath", directory.resolve("laserbox/map-a.yml"));
        config.bindActiveRuntimeWorld("shared-world");
        assertTrue(config.markPrepareDirty());
        canSave = true;
        SetupTarget target =
                proxy(
                        SetupTarget.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "plugin" -> plugin;
                                    case "config" -> config;
                                    case "name" -> "map-a";
                                    case "worldName" -> "shared-world";
                                    case "saveMap" ->
                                            java.util.concurrent.CompletableFuture.completedFuture(
                                                    canSave);
                                    case "canSaveMap" -> canSave;
                                    default -> throw new AssertionError(m.getName());
                                });
        MapEditorMessages.MAP_EDITOR_STEP_SCHEMATIC_SAVED = "saved %file%";
        MapEditorMessages.MAP_EDITOR_STEP_SCHEMATIC_SAVE_FAILED = "failed %detail%";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET = "total %count%, copies %copies%";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_TEMPLATE_MISSING = "missing template";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_INSTANCE_RUNNING = "instance running";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_COUNT_POSITIVE = "positive count required";
        MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED = "failed %detail%";
        session =
                new PrepareSession(
                        plugin, GameTypeEnum.LaserBox, "map-a", target, new LaserBoxPrepareFlow());
        var games = allocate(GameManager.class);
        new ParticipantFixture(games);
        set(plugin, "gameManager", games);
        set(games, "plugin", plugin);
        var editor = new PrepareSessionManager(plugin);
        games.presence().enterEditor(id, session);
        set(plugin, "prepareSessionManager", editor);
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    @Test
    void capturesMapOwnedTemplateAndGeneratesOnlyAdditionalCopiesWithMatchingGeometry()
            throws Exception {
        session.step("schematic").capture(session, player);
        assertTrue(Files.isRegularFile(config.mapSchematicsDir().toPath().resolve("arena.schem")));
        assertEquals(new Vector(70, 20, -40), config.getAreaPos1());
        assertEquals(new Vector(102, 30, -8), config.getAreaPos2());
        assertFalse(session.step("stamp").isSet(session));

        session.step("stamp").stamp(session, player, 3);

        assertEquals(List.of(new Vector(246, 20, -40), new Vector(422, 20, -40)), worldEdit.pasted);
        assertTrue(worldEdit.cleared.isEmpty());
        assertEquals(3, config.getCopyCount());
        assertTrue(session.isStamped());
        assertTrue(config.isPrepareWorldBuilt());
        assertTrue(config.isPrepareDirty());
        YamlConfiguration saved =
                YamlConfiguration.loadConfiguration(
                        directory.resolve("laserbox/map-a.yml").toFile());
        assertEquals(3, saved.getInt("replication.count"));
        assertEquals(new Vector(70, 20, -40), VectorConfig.read(saved.get("replication.origin")));
        assertEquals(new Vector(176, 0, 0), VectorConfig.read(saved.get("replication.step")));
        assertEquals(new Vector(33, 11, 33), VectorConfig.read(saved.get("replication.size")));

        config.setRightSpawnPoint(new Location(world, 72.5, 22, -38.5));
        config.setLeftSpawnPoint(new Location(world, 98.5, 22, -12.5));
        config.setSpectatorSpawnPoint(new Location(world, 80.5, 28, -30.5));
        config.setSupplyPoints(List.of("shared-world:75:22:-35:0:0"));
        LaserBoxGeometry geometry =
                new ReplicatedSpatialLayout<>(
                                LaserBoxGeometry.from(config),
                                config.getCopyGrid(),
                                config.getCopyCount())
                        .geometry(2);
        assertEquals(new Vector(424.5, 22, -38.5), geometry.rightSpawn().toVector());
        assertEquals(new Vector(450.5, 22, -12.5), geometry.leftSpawn().toVector());
        assertEquals(new Vector(432.5, 28, -30.5), geometry.spectatorSpawn().toVector());
        assertEquals(List.of(new Vector(427, 22, -35)), geometry.supplyPoints());
        assertEquals(new Vector(422, 20, -40), geometry.boundaryMin());
        assertEquals(new Vector(454, 30, -8), geometry.boundaryMax());
        assertTrue(session.getFlow().validate(session).isEmpty());
        assertTrue(session.getFlow().publish(session).join());
        assertEquals(0, worldSaves);
    }

    @Test
    void regeneratingWiderTemplateWithFewerCopiesClearsThePreviousLayoutAndPreservesSource() {
        session.step("schematic").capture(session, player);
        session.step("stamp").stamp(session, player, 4);
        worldEdit.pasted.clear();
        worldEdit.selection[1] = new Vector(134, 30, -8);
        worldEdit.size = new Vector(65, 11, 33);
        session.step("schematic").capture(session, player);

        session.step("stamp").stamp(session, player, 2);

        assertEquals(
                List.of(
                        new Cleared(new Vector(246, 20, -40), new Vector(33, 11, 33)),
                        new Cleared(new Vector(422, 20, -40), new Vector(33, 11, 33)),
                        new Cleared(new Vector(598, 20, -40), new Vector(33, 11, 33))),
                worldEdit.cleared);
        assertEquals(List.of(new Vector(278, 20, -40)), worldEdit.pasted);
        assertEquals(2, config.getCopyCount());
        assertEquals(new Vector(208, 0, 0), config.getCopyLayoutStep());
        assertEquals(new Vector(65, 11, 33), config.getCopySize());
    }

    @Test
    void missingTemplateInvalidCountAndBusyMapDoNotChangeTheWorldOrCopyCount() {
        assertTrue(session.step("stamp").stamp(session, player, 3).contains("missing template"));
        session.step("schematic").capture(session, player);
        assertTrue(session.step("stamp").stamp(session, player, 0).contains("positive count"));
        canSave = false;
        assertTrue(session.step("stamp").stamp(session, player, 3).contains("instance running"));
        assertEquals(1, config.getCopyCount());
        assertFalse(session.isStamped());
        assertTrue(worldEdit.pasted.isEmpty());
        assertTrue(worldEdit.cleared.isEmpty());
    }

    @Test
    void failedTemplateCaptureDoesNotReplaceExistingBoundary() {
        config.setAreaPos1(new Vector(1, 2, 3));
        config.setAreaPos2(new Vector(4, 5, 6));
        worldEdit.failSave = true;
        assertTrue(session.step("schematic").capture(session, player).contains("failed"));
        assertEquals(new Vector(1, 2, 3), config.getAreaPos1());
        assertEquals(new Vector(4, 5, 6), config.getAreaPos2());
        assertFalse(Files.exists(config.mapSchematicsDir().toPath().resolve("arena.schem")));
    }

    private record Cleared(Vector origin, Vector size) {}

    /**
     * Records the WorldEdit boundary while running the actual schematic/stamp steps and grid
     * transforms.
     */
    private static class RecordingWorldEdit extends WorldEditManager {
        Vector[] selection;
        Vector size;
        List<Vector> pasted;
        List<Cleared> cleared;
        boolean failSave;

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
        public void pasteSchematic(World world, File file, int x, int y, int z) {
            pasted.add(new Vector(x, y, z));
        }

        @Override
        public void clearCuboid(World world, Vector origin, Vector dimensions) {
            cleared.add(new Cleared(origin.clone(), dimensions.clone()));
        }
    }
}
