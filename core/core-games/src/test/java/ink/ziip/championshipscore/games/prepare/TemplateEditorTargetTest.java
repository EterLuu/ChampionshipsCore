package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.world.WorldManager;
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
    private final MapTemplateId id = new MapTemplateId(GameTypeEnum.LaserBox, "Arena");
    private final Map<String, World> mounted = new HashMap<>();
    private TestPlugin plugin;
    private Runnable deferred;
    private LaserBoxConfig live;
    private int saves;

    @BeforeEach
    void setup() throws Exception {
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
        live = new LaserBoxConfig(plugin, id.map());

        var manager =
                new BaseGameInstanceManager<BaseGameInstance>(plugin) {
                    public void load() {}

                    protected BaseGameConfig registeredConfig(String name) {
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
                live.createTemplateDraft(store.draftConfigFile(id), store.draftAssetsDir(id), ""));
    }

    @Test
    void isolatedDraftPublishAndRollback() throws Exception {
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        Path dimension = worlds.getWorldFolder(id.editWorldName()).toPath();
        Path file = store.draftConfigFile(id);
        String initial = Files.readString(file);
        Path region = dimension.resolve("region/r.-2.1.mca");
        Path schematic = Path.of("schematics/arena.schem");
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertNotSame(live, target.config());
            assertEquals(id.editWorldName(), target.config().getConfiguredWorld());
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
        assertFalse(Files.exists(data.resolve(schematic)));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals("terrain", Files.readString(region));
            assertEquals(3, ((LaserBoxConfig) target.config()).getCopyCount());
            assertEquals(1, target.persist(true));
        }
        assertFalse(store.hasDraft(id));
        assertEquals(3, live.getCopyCount());
        assertTrue(live.isPreparePublished());
        assertFalse(Files.exists(file));
        assertFalse(Files.readString(live.configFile()).contains("edit_"));
        assertEquals("one", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        assertEquals(-2, store.readManifest(id).orElseThrow().baseRegionX());
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            var working = (LaserBoxConfig) target.config();
            assertTrue(working.getSupplyPoints().getFirst().startsWith(id.editWorldName() + ":"));
            working.setCopyCount(2);
            Files.writeString(working.mapAssetsDir().toPath().resolve(schematic), "two");
            Files.writeString(region, "changed");
            assertEquals(2, target.persist(true));
        }
        assertEquals(2, live.getCopyCount());
        assertEquals(
                "terrain",
                Files.readString(store.revisionWorldDir(id, 1).resolve("region/r.-2.1.mca")));
        assertEquals("two", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        TemplateEditorTarget.apply(plugin, id, live, store.rollbackRevision(id).orElseThrow());
        assertEquals(3, live.getCopyCount());
        assertEquals("one", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        assertEquals(3, saves);
        assertFalse(Files.exists(dimension));
    }

    @Test
    void unloadDrainsDeferredQuitBeforeAnotherEditorOpens() throws Exception {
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
