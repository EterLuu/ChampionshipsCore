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
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.geometry.LaserBoxGeometry;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxSession;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.prepare.battlebox.BattleBoxPrepareFlow;
import ink.ziip.championshipscore.games.prepare.buildmart.BuildMartPrepareFlow;
import ink.ziip.championshipscore.games.prepare.parkourtag.ParkourTagPrepareFlow;
import ink.ziip.championshipscore.games.prepare.tntrun.TNTRunPrepareFlow;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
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
                                    case "getChunkAt" ->
                                            proxy(
                                                    org.bukkit.Chunk.class,
                                                    (chunk, method, args) -> {
                                                        if (method.getName().equals("getEntities"))
                                                            return new org.bukkit.entity.Entity[0];
                                                        throw new AssertionError(method.getName());
                                                    });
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
                                    case "sendMessage" -> null;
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
        config.getConfiguration().set("dont-edit-this.version", 2);
        Files.createDirectories(directory.resolve("laserbox"));
        set(config, "configurationPath", directory.resolve("laserbox/map-a.yml"));
        config.bindActiveRuntimeWorld("shared-world");
        config.bindRuntimeAssets(config.mapAssetsDir().toPath());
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

        assertTrue(session.getFlow().validate(session).contains(config.settingsError()));
        config.setRightSpawnPoint(new Location(world, 72.5, 22, -38.5));
        config.setLeftSpawnPoint(new Location(world, 98.5, 22, -12.5));
        config.setSpectatorSpawnPoint(new Location(world, 80.5, 28, -30.5));
        config.setSupplyPoints(List.of(new ConfiguredLocation(null, 75, 22, -35, 0f, 0f)));
        assertTrue(config.markPrepareDirty());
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
        var venue = LaserBoxSession.venue(config, 2);
        assertTrue(venue.inside(new Location(world, 422, 20, -40)));
        assertTrue(venue.inside(new Location(world, 454.5, 30.5, -7.5)));
        assertFalse(venue.inside(new Location(world, 455, 30, -8)));
        assertTrue(session.getFlow().validate(session).isEmpty());
        assertTrue(session.getFlow().publish(session).join());
        assertEquals(0, worldSaves);
    }

    @Test
    void publishAfterCountChangeClearsTheOriginalExtentAcrossDraftReopen() throws Exception {
        config.setRightSpawnPoint(new Location(world, 72.5, 22, -38.5));
        config.setLeftSpawnPoint(new Location(world, 98.5, 22, -12.5));
        config.setSpectatorSpawnPoint(new Location(world, 80.5, 28, -30.5));
        config.setSupplyPoints(List.of(new ConfiguredLocation(null, 75, 22, -35, 0f, 0f)));
        session.replication().selectSource(worldEdit.selection[0], worldEdit.selection[1]);
        session.replication().changeCount(4);
        session.replication().sync(player);
        assertFalse(session.replicasOutdated());
        session.replication().changeCount(3);
        session.replication().changeCount(2);
        var reopened =
                new PrepareSession(
                        session.getPlugin(),
                        GameTypeEnum.LaserBox,
                        "map-a",
                        session.getTarget(),
                        session.getFlow());
        assertTrue(reopened.replicasOutdated());
        assertEquals(4, reopened.replication().previousCount());
        assertTrue(PrepareFixture.create().preparePublication(reopened, player));
        assertEquals(3, worldEdit.cleared.size());
        assertEquals(4, worldEdit.pasted.size());
        assertFalse(reopened.replicasOutdated());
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = GameTypeEnum.class,
            names = {
                "BattleBox",
                "ParkourTag",
                "TNTRun",
                "HotyCodyDusky",
                "BuildMart",
                "CraftingFeast"
            })
    void syncAndResizePreservesCopyZeroForOtherRowLayouts(GameTypeEnum game) throws Exception {
        var plugin = session.getPlugin();
        BaseGameConfig row =
                switch (game) {
                    case BattleBox -> new BattleBoxConfig(plugin, "row");
                    case ParkourTag -> new ParkourTagConfig(plugin, "row");
                    case TNTRun -> new TNTRunConfig(plugin, "row");
                    case HotyCodyDusky -> new HotyCodyDuskyConfig(plugin, "row");
                    case BuildMart -> new BuildMartConfig(plugin, "row");
                    case CraftingFeast -> new CraftingFeastConfig(plugin, "row");

                    default -> throw new AssertionError();
                };
        PrepareFlowDefinition flow =
                switch (game) {
                    case BattleBox -> new BattleBoxPrepareFlow();
                    case ParkourTag -> new ParkourTagPrepareFlow();
                    case TNTRun -> new TNTRunPrepareFlow();
                    case HotyCodyDusky -> new HotyCodyDuskyPrepareFlow();
                    case BuildMart -> new BuildMartPrepareFlow();
                    case CraftingFeast -> new CraftingFeastPrepareFlow();

                    default -> throw new AssertionError();
                };
        set(row, "configuration", new YamlConfiguration());
        row.getConfiguration().set("dont-edit-this.version", 2);
        set(row, "configurationPath", directory.resolve("row.yml"));
        row.bindActiveRuntimeWorld("shared-world");
        if (row instanceof BuildMartConfig base) {
            MapEditorMessages.MAP_EDITOR_STEP_SET = "set %name%";
            MapEditorMessages.MAP_EDITOR_BUILD_BASE_GENERATED = "built %count%";
            MapEditorMessages.MAP_EDITOR_BUILD_GENERATE_FAILED = "failure %error%";
            base.setHubPos1(new Vector(-10, 20, -40));
            base.setHubPos2(new Vector(10, 30, -8));
        }
        var target =
                proxy(
                        SetupTarget.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "plugin" -> plugin;
                                    case "config" -> row;
                                    case "worldName" -> "shared-world";
                                    case "name" -> "row";
                                    case "canSaveMap" -> true;
                                    default -> throw new AssertionError(m.getName());
                                });
        var editor = new PrepareSession(plugin, game, "row", target, flow);
        var replication = editor.replication();
        replication.selectSource(worldEdit.selection[0], worldEdit.selection[1]);
        replication.changeCount(3);
        assertTrue(editor.replicasOutdated());
        editor.replication().sync(player);
        assertFalse(editor.replicasOutdated());
        int extra = game == GameTypeEnum.BuildMart ? 3 : 2;
        assertEquals(extra, worldEdit.pasted.size());
        replication.changeCount(2);
        editor.replication().sync(player);
        assertFalse(editor.replicasOutdated());
        assertEquals(extra, worldEdit.cleared.size());
        assertEquals(2 * extra - 1, worldEdit.pasted.size());
        assertFalse(worldEdit.pasted.contains(worldEdit.selection[0]));
        assertTrue(
                worldEdit.cleared.stream()
                        .noneMatch(c -> c.origin().equals(worldEdit.selection[0])));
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

        @Override
        public void saveCuboidAsSchematic(World world, Vector min, Vector dimensions, File file)
                throws IOException {
            size = dimensions.clone();
            Files.write(file.toPath(), new byte[] {1});
        }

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
