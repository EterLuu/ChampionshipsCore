package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

class TemplateEditorTargetTest {
    @TempDir Path data;
    private MapTemplateId id;
    private final Map<String, World> mounted = new HashMap<>();
    private TestPlugin plugin;
    private Runnable deferred;
    private Object previousServer;
    private int saves;

    @BeforeEach
    void rememberServer() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    private <C extends BaseGameConfig> C setup(
            GameTypeEnum game, java.util.function.BiFunction<TestPlugin, String, C> factory)
            throws Exception {
        id = new MapTemplateId(game, "Arena");
        plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", data.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(
                plugin,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getScheduler"))
                                return proxy(
                                        org.bukkit.scheduler.BukkitScheduler.class,
                                        (scheduler, method, args) -> {
                                            if (!method.getName().equals("runTask"))
                                                throw new AssertionError(method);
                                            deferred = (Runnable) args[1];
                                            return null;
                                        });
                            if (m.getName().equals("getWorld")) return mounted.get(a[0]);
                            throw new AssertionError(m);
                        }));
        var games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        field(Bukkit.class, "server").set(null, plugin.getServer());
        C live = factory.apply(plugin, id.map());

        var manager =
                new ArenaSlotManager<C, ArenaSlot<C>>(plugin) {
                    public void load() {}

                    protected C registeredConfig(String name) {
                        return live;
                    }

                    protected boolean createAreaDraft(String name, String world) {
                        throw new AssertionError();
                    }

                    protected boolean loadAreaAfterRename(String name, String world) {
                        throw new AssertionError();
                    }
                };
        set(games, "areaManagers", Map.of(id.game(), manager));
        Path dimensions = Files.createDirectory(data.resolve("dimensions"));
        var worlds =
                new WorldManager(plugin) {
                    @Override
                    public File getDimensionsContainer() {
                        return dimensions.toFile();
                    }

                    @Override
                    public boolean cloneWithLinks() {
                        return true;
                    }

                    @Override
                    public World getMainWorld() {
                        return null;
                    }

                    @Override
                    public boolean loadWorld(
                            String name, World.Environment environment, boolean readOnly) {
                        assertEquals(id.editWorldName(), name);
                        mounted.put(
                                name,
                                proxy(
                                        World.class,
                                        (p, m, a) ->
                                                switch (m.getName()) {
                                                    case "getName" -> name;
                                                    case "getWorldFolder" -> getWorldFolder(name);
                                                    case "getEnvironment" -> environment;
                                                    case "setAutoSave" -> {
                                                        assertEquals(false, a[0]);
                                                        yield null;
                                                    }
                                                    case "save" -> {
                                                        saves++;
                                                        yield null;
                                                    }
                                                    default -> throw new AssertionError(m);
                                                }));
                        return true;
                    }

                    @Override
                    public boolean unloadWorld(String name, boolean save) {
                        assertFalse(save);
                        return mounted.remove(name) != null;
                    }
                };
        set(plugin, "worldManager", worlds);
        var store = worlds.templates();
        assertTrue(
                live.createTemplateDraft(
                        store.draftConfigFile(id), store.draftAssetsDir(id), "old_world"));
        return live;
    }

    @Test
    void isolatedDraftPublishAndRollback() throws Exception {
        var live = setup(GameTypeEnum.LaserBox, LaserBoxConfig::new);
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        Path dimension = worlds.getWorldFolder(id.editWorldName()).toPath();
        Path file = store.draftConfigFile(id);
        String initial = Files.readString(file);
        Path region = dimension.resolve("region/r.-2.1.mca");
        Path schematic = Path.of("schematics/arena.schem");
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertNotSame(live, target.config());
            assertEquals(id.editWorldName(), target.config().runtimeWorldName());
            assertEquals("", target.config().getConfiguredWorld());
            var working = (LaserBoxConfig) target.config();
            working.setCopyCount(3);
            working.setSupplyPoints(List.of(id.editWorldName() + ":1:2:3:0:0"));
            Files.createDirectories(region.getParent());
            Files.writeString(region, "terrain");
            Path asset = working.mapAssetsDir().toPath().resolve(schematic);
            Files.createDirectories(asset.getParent());
            Files.writeString(asset, "one");
            target.persist(false);
        }
        assertFalse(Files.exists(dimension));
        assertTrue(store.hasDraft(id));
        assertFalse(store.hasPublishedRevision(id));
        assertNotEquals(initial, Files.readString(file));
        assertDraftRevision(0);
        assertLocal(file);
        assertFalse(Files.exists(data.resolve(schematic)));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals("terrain", Files.readString(region));
            var working = (LaserBoxConfig) target.config();
            assertEquals(3, working.getCopyCount());
            assertEquals(List.of("1:2:3:0:0"), working.getSupplyPoints());
            assertSame(mounted.get(id.editWorldName()), working.supplies().getFirst().getWorld());
            assertEquals(1, target.persist(true));
        }
        assertFalse(store.hasDraft(id));
        assertEquals(3, live.getCopyCount());
        assertTrue(live.isPreparePublished());
        assertEquals(
                1,
                TemplateEditorTarget.read(store.revisionConfigFile(id, 1)).get("prepare.revision"));
        assertFalse(Files.exists(file));
        assertLocal(live.configFile());
        var instance = id.instanceWorldName(1);
        mounted.put(instance, proxy(World.class, (p, m, a) -> instance));
        var view = (LaserBoxConfig) live.runtimeView(instance, 4096, -4096);
        var supply = view.supplies().getFirst();
        assertSame(mounted.get(instance), supply.getWorld());
        assertEquals(new org.bukkit.util.Vector(4097, 2, -4093), supply.toVector());
        assertEquals("one", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        assertEquals(-2, store.readManifest(id).orElseThrow().baseRegionX());
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals(1, target.config().getPrepareRevision());
            set(target.config(), "prepareRevision", 15);
            assertEquals(1, target.persist(false));
        }
        assertDraftRevision(1);
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            var working = (LaserBoxConfig) target.config();
            assertEquals(1, working.getPrepareRevision());
            assertEquals("1:2:3:0:0", working.getSupplyPoints().getFirst());
            working.setCopyCount(2);
            Files.writeString(working.mapAssetsDir().toPath().resolve(schematic), "two");
            Files.writeString(region, "changed");
            assertEquals(2, target.persist(true));
        }
        assertEquals(2, live.getCopyCount());
        assertEquals(2, store.readManifest(id).orElseThrow().currentRevision());
        assertEquals(
                2,
                TemplateEditorTarget.read(store.revisionConfigFile(id, 2)).get("prepare.revision"));
        assertEquals(
                "terrain",
                Files.readString(store.revisionWorldDir(id, 1).resolve("region/r.-2.1.mca")));
        assertEquals("two", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        TemplateEditorTarget.apply(plugin, id, live, store.rollbackRevision(id).orElseThrow());
        assertEquals(1, live.getPrepareRevision());
        assertEquals(3, live.getCopyCount());
        assertEquals("one", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        assertEquals(4, saves);
        assertFalse(Files.exists(dimension));
    }

    private void assertDraftRevision(int expected) throws Exception {
        var draft = plugin.getWorldManager().templates().draftDir(id);
        assertEquals(
                expected,
                TemplateEditorTarget.read(draft.resolve("draft-meta.yml"))
                        .get("based-on-revision"));
        assertEquals(
                expected,
                TemplateEditorTarget.read(draft.resolve("map.yml")).get("prepare.revision"));
    }

    private static void assertLocal(Path file) throws Exception {
        var text = Files.readString(file);
        for (String token :
                List.of(
                        "world-name:",
                        "world:",
                        "world_key:",
                        "old_world:",
                        "edit_",
                        "inst_",
                        "minecraft:old_world")) {
            assertFalse(text.contains(token), () -> file + " contains " + token);
        }
    }

    @Test
    void legacyBuildMartDraftAndPublicationKeepCoordinatesAndAssetsLocal() throws Exception {
        var live = setup(GameTypeEnum.BuildMart, BuildMartConfig::new);
        var store = plugin.getWorldManager().templates();
        var draft = store.draftConfigFile(id);
        var legacy = TemplateEditorTarget.read(draft);
        legacy.set("prepare.revision", 12);
        legacy.set("world-name", "old_world");
        legacy.set("base.portal", "minecraft:old_world:10:64:-5:90:10");
        legacy.set("hub-portal-point", "old_world:10:64:-5:90:10");
        legacy.save(draft.toFile());
        var index =
                Files.createDirectories(store.draftAssetsDir(id)).resolve("material-manifest.yml");
        Files.writeString(index, "map: Old\nworld: old_world\ntotals: {volume: 7}\n");
        assertTrue(live.initializeTemplateConfiguration(draft, store.draftAssetsDir(id)));
        assertFalse(live.getConfiguration().contains("world-name"));
        assertNull(live.getHubPortalPoint().getWorld());
        assertTrue(Files.readString(draft).contains("old_world"));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            var working = (BuildMartConfig) target.config();
            assertEquals(0, working.getPrepareRevision());
            var edit = mounted.get(id.editWorldName());
            assertEquals(id.editWorldName(), working.runtimeWorldName());
            assertLocal(working.configFile());
            assertSame(edit, working.getBaseTemplate().getPortalPoint().getWorld());
            var point = new Location(edit, 12.25, 74, -5.5, 90, -10);
            working.setBaseLocation("portal", point);
            working.setHubPortalPoint(point);
            working.setIntroductionSpawnPoint(point);
            var region = edit.getWorldFolder().toPath().resolve("region/r.0.0.mca");
            Files.createDirectories(region.getParent());
            Files.writeString(region, "terrain");
            assertEquals(0, target.persist(false));
            assertEquals(id.editWorldName(), working.runtimeWorldName());
        }
        assertLocal(draft);
        assertLocal(index);
        assertEquals(
                "12.25:74.0:-5.5:90.0:-10.0",
                TemplateEditorTarget.read(draft).getString("base.portal"));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals(id.editWorldName(), target.config().runtimeWorldName());
            assertEquals(1, target.persist(true));
        }
        assertLocal(live.configFile());
        var manifest = store.revisionAssetsDir(id, 1).resolve("material-manifest.yml");
        assertLocal(manifest);
        assertEquals(live.getAreaName(), TemplateEditorTarget.read(manifest).getString("map"));
        assertEquals(7, TemplateEditorTarget.read(manifest).getInt("totals.volume"));
        String instance = id.instanceWorldName(1);
        var world = proxy(World.class, (p, m, a) -> instance);
        mounted.put(instance, world);
        var view = (BuildMartConfig) live.runtimeView(instance, 4096, -4096);
        for (var point :
                List.of(
                        view.getBaseTemplate().getPortalPoint(),
                        view.getHubPortalPoint(),
                        view.getIntroductionSpawnPoint(),
                        view.getGameSpawnPoint())) {
            assertSame(world, point.getWorld());
            assertEquals(new org.bukkit.util.Vector(4108.25, 74, -4101.5), point.toVector());
            assertEquals(90, point.getYaw());
            assertEquals(-10, point.getPitch());
        }
        assertTrue(live.runtimeWorldName().isBlank());
        assertNull(live.getBaseTemplate().getPortalPoint().getWorld());
    }

    @Test
    void unloadDrainsDeferredQuitBeforeAnotherEditorOpens() throws Exception {
        var live = setup(GameTypeEnum.LaserBox, LaserBoxConfig::new);
        var menu = allocate(ink.ziip.championshipscore.core.gui.AnvilInputMenu.class);
        set(menu, "sessions", new HashMap<>());
        set(menu, "pending", new HashMap<>());
        set(plugin, "anvilInputMenu", menu);
        var manager = new PrepareSessionManager(plugin);
        var target = TemplateEditorTarget.open(plugin, id, live);
        Path workspace = target.config().configFile().getParent();
        manager.retireSandbox(target, true);
        assertTrue(Files.exists(workspace));
        assertNotNull(deferred);
        manager.unload();
        assertFalse(Files.exists(workspace));
        assertTrue(mounted.isEmpty());
        try (var replacement = TemplateEditorTarget.open(plugin, id, live)) {
            deferred.run();
            assertTrue(mounted.containsKey(id.editWorldName()));
            assertTrue(Files.exists(replacement.config().configFile()));
        }
    }
}
