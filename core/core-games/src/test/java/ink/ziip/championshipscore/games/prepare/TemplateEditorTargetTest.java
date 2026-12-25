package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class TemplateEditorTargetTest {
    private Player builder;
    private final Map<String, BaseGameConfig> definitions = new HashMap<>();
    @TempDir Path data;
    private MapTemplateId id;
    private final Map<String, World> mounted = new HashMap<>();
    private TestPlugin plugin;
    private Runnable deferred;
    private Object previousServer;
    private int saves;
    private final Map<org.bukkit.util.Vector, Material> blocks = new HashMap<>();
    private org.bukkit.util.Vector spawn;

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
                            if (m.getName().equals("unloadWorld")) {
                                assertEquals(true, a[1]);
                                return mounted.remove(((World) a[0]).getName()) != null;
                            }
                            if (m.getName().equals("getPlayer")) return builder;
                            if (m.getName().equals("getWorlds"))
                                return List.copyOf(mounted.values());
                            if (m.getName().equals("isPrimaryThread")) return true;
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
        var games = mock(GameManager.class);
        when(games.presence()).thenReturn(new ActorPresenceRegistry());
        when(games.isGameManagerLoaded(game)).thenReturn(true);
        set(plugin, "gameManager", games);
        field(Bukkit.class, "server").set(null, plugin.getServer());
        C live = factory.apply(plugin, id.map());

        definitions.put(id.map(), live);
        var manager =
                new ArenaSlotManager<C, ArenaSlot<C>>(plugin) {
                    public void load() {}

                    protected C registeredConfig(String name) {
                        return (C) definitions.get(name);
                    }

                    protected boolean createAreaDraft(String name, String world) {
                        C copy = factory.apply(TemplateEditorTargetTest.this.plugin, name);
                        if (!createTemplateDraft(game, copy, world)) return false;
                        definitions.put(name, copy);
                        return true;
                    }

                    protected boolean loadAreaAfterRename(String name, String world) {
                        throw new AssertionError();
                    }
                };
        doReturn(manager).when(games).getAreaManager(game);
        Path dimensions = Files.createDirectory(data.resolve("dimensions"));
        var worlds =
                new WorldManager(plugin) {
                    @Override
                    public File getDimensionsContainer() {
                        return dimensions.toFile();
                    }

                    @Override
                    public ink.ziip.championshipscore.core.world.template.TemplateWorldFormat.Server
                            serverFormat() {
                        return new ink.ziip.championshipscore.core.world.template
                                .TemplateWorldFormat.Server(4000, 0);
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
                        assertTrue(
                                id.editWorldName().equals(name)
                                        || name.startsWith("draft_upgrade_"));
                        mounted.put(
                                name,
                                proxy(
                                        World.class,
                                        (p, m, a) ->
                                                switch (m.getName()) {
                                                    case "getPlayers" -> List.of();
                                                    case "getName" -> name;
                                                    case "getWorldFolder" -> getWorldFolder(name);
                                                    case "getEnvironment" -> environment;
                                                    case "setAutoSave" -> {
                                                        assertTrue(a[0] instanceof Boolean);
                                                        yield null;
                                                    }
                                                    case "setSpawnLocation" -> {
                                                        spawn =
                                                                new org.bukkit.util.Vector(
                                                                        (int) a[0],
                                                                        (int) a[1],
                                                                        (int) a[2]);
                                                        yield true;
                                                    }
                                                    case "getBlockAt" ->
                                                            proxy(
                                                                    org.bukkit.block.Block.class,
                                                                    (b, method, arguments) -> {
                                                                        assertEquals(
                                                                                "setType",
                                                                                method.getName());
                                                                        blocks.put(
                                                                                new org.bukkit.util
                                                                                        .Vector(
                                                                                        (int) a[0],
                                                                                        (int) a[1],
                                                                                        (int) a[2]),
                                                                                (Material)
                                                                                        arguments[
                                                                                                0]);
                                                                        return null;
                                                                    });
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
            assertEquals(25, blocks.size());
            assertEquals(Material.SEA_LANTERN, blocks.get(new org.bukkit.util.Vector(0, 64, 0)));
            assertEquals(Material.SMOOTH_STONE, blocks.get(new org.bukkit.util.Vector(-2, 64, 2)));
            assertEquals(new org.bukkit.util.Vector(0, 65, 0), spawn);
            assertEquals(1, saves);
            var working = (LaserBoxConfig) target.config();
            working.setCopyCount(3);
            working.setSupplyPoints(List.of(new ConfiguredLocation(null, 1, 2, 3, 0, 0)));
            Files.createDirectories(region.getParent());
            writeRegion(region, "terrain");
            Path asset = working.mapAssetsDir().toPath().resolve(schematic);
            Files.createDirectories(asset.getParent());
            Files.writeString(asset, "one");
            target.persist(false);
            assertTrue(target.canSaveMap());
            assertTrue(mounted.containsKey(id.editWorldName()));
        }
        assertFalse(Files.exists(dimension));
        assertTrue(store.hasDraft(id));
        assertFalse(store.hasPublishedRevision(id));
        assertNotEquals(initial, Files.readString(file));
        assertDraftRevision(0);
        assertLocal(file);
        assertFalse(Files.exists(data.resolve(schematic)));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals("terrain", readRegion(region));
            var working = (LaserBoxConfig) target.config();
            assertEquals(3, working.getCopyCount());
            assertEquals(
                    List.of(new ConfiguredLocation(null, 1, 2, 3, 0f, 0f)),
                    working.getSupplyPoints());
            assertSame(mounted.get(id.editWorldName()), working.supplies().getFirst().getWorld());
            assertEquals(1, target.persist(true));
            assertTrue(target.config().isPrepareReady());
            assertEquals(1, target.config().getPrepareRevision());
            assertTrue(target.canSaveMap());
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
            assertEquals(
                    new ConfiguredLocation(null, 1, 2, 3, 0f, 0f),
                    working.getSupplyPoints().getFirst());
            working.setCopyCount(2);
            Files.writeString(working.mapAssetsDir().toPath().resolve(schematic), "two");
            writeRegion(region, "changed");
            assertEquals(2, target.persist(true));
        }
        assertEquals(2, live.getCopyCount());
        assertEquals(2, store.readManifest(id).orElseThrow().currentRevision());
        assertEquals(
                2,
                TemplateEditorTarget.read(store.revisionConfigFile(id, 2)).get("prepare.revision"));
        assertEquals(
                "terrain", readRegion(store.revisionWorldDir(id, 1).resolve("region/r.-2.1.mca")));
        assertEquals("two", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        TemplateEditorTarget.apply(plugin, id, live, store.rollbackRevision(id).orElseThrow());
        assertEquals(1, live.getPrepareRevision());
        assertEquals(3, live.getCopyCount());
        assertEquals("one", Files.readString(live.mapAssetsDir().toPath().resolve(schematic)));
        assertEquals(5, saves);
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
    void buildMartDraftAndPublicationKeepCoordinatesAndAssetsLocal() throws Exception {
        var live = setup(GameTypeEnum.BuildMart, BuildMartConfig::new);
        var store = plugin.getWorldManager().templates();
        var draft = store.draftConfigFile(id);
        var document = TemplateEditorTarget.read(draft);
        document.set("prepare.revision", 12);

        document.set(
                "base.portal", java.util.Map.of("x", 10, "y", 64, "z", -5, "yaw", 90, "pitch", 10));
        document.set(
                "hub-portal-point",
                java.util.Map.of("x", 10, "y", 64, "z", -5, "yaw", 90, "pitch", 10));
        document.save(draft.toFile());
        var index =
                Files.createDirectories(store.draftAssetsDir(id)).resolve("material-manifest.yml");
        Files.writeString(index, "dont-edit-this: {version: 2}\nmap: Old\ntotals: {volume: 7}\n");
        assertTrue(live.initializeTemplateConfiguration(draft, store.draftAssetsDir(id)));
        assertFalse(live.getConfiguration().contains("world-name"));
        assertNull(live.getHubPortalPoint().getWorld());
        assertLocal(draft);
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
            working.setSpectatorSpawnPoint(point);
            working.setIntroductionSpawnPoint(point);
            var region = edit.getWorldFolder().toPath().resolve("region/r.0.0.mca");
            Files.createDirectories(region.getParent());
            writeRegion(region, "terrain");
            assertEquals(0, target.persist(false));
            assertEquals(id.editWorldName(), working.runtimeWorldName());
        }
        assertLocal(draft);
        assertLocal(index);
        assertEquals(
                new ConfiguredLocation(null, 12.25, 74.0, -5.5, 90.0f, -10.0f),
                ConfiguredLocation.read(
                        TemplateEditorTarget.read(draft).getConfigurationSection("base.portal")));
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

    @Test
    void blankEndPlatformAndExistingTerrainAreMutuallyExclusive() throws Exception {
        var live = setup(GameTypeEnum.DragonEggCarnival, DragonEggCarnivalConfig::new);
        var store = plugin.getWorldManager().templates();
        var dir = Files.createDirectories(store.draftDir(id).resolve("world/DIM1/region"));
        var region = Files.createFile(dir.resolve("r.0.0.mca"));
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertEquals(25, blocks.size());
            assertEquals(
                    24,
                    blocks.values().stream().filter(m -> m == Material.END_STONE_BRICKS).count());
            var viewpoint = target.config().getSpectatorSpawnPoint();
            assertEquals(new org.bukkit.util.Vector(0.5, 65, 0.5), viewpoint.toVector());
        }
        blocks.clear();
        writeRegion(region, "imported terrain");
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            assertTrue(blocks.isEmpty());
            assertEquals(1, saves);
            assertNull(target.config().getSpectatorSpawnPoint());
        }
    }

    @Test
    void clonePrefersDraftAndKeepsPublishedWorldAndAssetsImmutable() throws Exception {
        var live = setup(GameTypeEnum.BuildMart, BuildMartConfig::new);
        var store = plugin.getWorldManager().templates();
        var manager = plugin.getGameManager().getAreaManager(id.game());
        try (var target = TemplateEditorTarget.open(plugin, id, live)) {
            var region =
                    Files.createDirectories(
                                    mounted.get(id.editWorldName())
                                            .getWorldFolder()
                                            .toPath()
                                            .resolve("region"))
                            .resolve("r.0.0.mca");
            writeRegion(region, "published");
            Files.writeString(
                    Files.createDirectories(target.config().mapAssetsDir().toPath())
                            .resolve("material-manifest.yml"),
                    "dont-edit-this: {version: 2}\nmap: Arena\n");
            assertEquals(1, target.persist(true));
            for (String name : List.of("published", "draft")) {
                if (name.equals("draft")) {
                    writeRegion(region, name);
                    assertEquals(1, target.persist(false));
                    assertDraftRevision(1);
                }
                var copy = new MapTemplateId(id.game(), name);
                TemplateEditorTarget.cloneDraft(plugin, manager, id, copy);
                var file = TemplateEditorTarget.read(store.draftConfigFile(copy));
                assertEquals(name, file.getString("name"));
                assertTrue(file.getBoolean("prepare.dirty"));
                assertFalse(file.getBoolean("prepare.published"));
                assertFalse(file.isSet("prepare.published-at"));
                assertEquals(0, file.getInt("prepare.revision", -1));
                assertEquals(
                        name,
                        TemplateEditorTarget.read(
                                        store.draftAssetsDir(copy).resolve("material-manifest.yml"))
                                .getString("map"));
                assertEquals(
                        name, readRegion(store.draftDir(copy).resolve("world/region/r.0.0.mca")));
                assertThrows(
                        java.io.IOException.class,
                        () -> TemplateEditorTarget.cloneDraft(plugin, manager, id, copy));
            }
        }
        assertEquals(
                "published", readRegion(store.revisionWorldDir(id, 1).resolve("region/r.0.0.mca")));
        assertEquals(
                "Arena",
                TemplateEditorTarget.read(
                                store.revisionAssetsDir(id, 1).resolve("material-manifest.yml"))
                        .getString("map"));
    }

    @Test
    void importUsesOfflineDimensionWithoutMutatingIt() throws Exception {
        setup(GameTypeEnum.LaserBox, LaserBoxConfig::new);
        var worlds = plugin.getWorldManager();
        var editor = new PrepareSessionManager(plugin);
        var sender = mock(org.bukkit.command.CommandSender.class);
        var offline =
                Files.createDirectories(
                                worlds.getDimensionsContainer().toPath().resolve("offline/region"))
                        .resolve("r.0.0.mca");
        Files.writeString(offline, "source");
        editor.createMap(sender, id.game(), "Imported", null, "offline");
        var copy = new MapTemplateId(id.game(), "Imported");
        var region = worlds.templates().draftDir(copy).resolve("world/region/r.0.0.mca");
        assertEquals("source", Files.readString(region));
        Files.writeString(region, "edited");
        assertEquals("source", Files.readString(offline));
        assertFalse(PrepareSessionManager.validName("_reserved"));
        assertFalse(PrepareSessionManager.validName("../escape"));
        assertFalse(PrepareSessionManager.validName("a".repeat(33)));
        assertTrue(PrepareSessionManager.validName("a".repeat(32)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"veto", "invalid", "publish"})
    void editorEntryAndPublicationAreTransactional(String scenario) throws Exception {
        var live = setup(GameTypeEnum.LaserBox, LaserBoxConfig::new);
        var editor = new PrepareSessionManager(plugin);
        var menu = mock(ink.ziip.championshipscore.core.gui.AnvilInputMenu.class);
        set(plugin, "anvilInputMenu", menu);
        var flow = mock(LaserBoxPrepareFlow.class, CALLS_REAL_METHODS);
        doReturn(List.of()).when(flow).validate(any());
        set(editor, "flows", Map.of(id.game(), flow));
        builder = mock(Player.class);
        var uuid = UUID.randomUUID();
        var inventory = mock(PlayerInventory.class);
        when(inventory.getStorageContents()).thenReturn(new ItemStack[36]);
        when(inventory.getArmorContents()).thenReturn(new ItemStack[4]);
        when(inventory.getHeldItemSlot()).thenReturn(4);
        when(builder.getInventory()).thenReturn(inventory);
        when(builder.getUniqueId()).thenReturn(uuid);
        when(builder.hasPermission("cc.admin")).thenReturn(true);
        when(builder.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(builder.isOnline()).thenReturn(true);
        var origin = mock(World.class);
        when(origin.getName()).thenReturn("home");
        mounted.put("home", origin);
        var start = new Location(origin, 2.25, 70, -1, 35, 15);
        when(builder.getLocation()).thenReturn(start);
        when(builder.getWorld()).thenAnswer(i -> mounted.get(id.editWorldName()));
        List<Location> visits = new ArrayList<>();
        when(builder.teleport(any(Location.class)))
                .thenAnswer(
                        i -> {
                            assertTrue(mounted.containsKey(id.editWorldName()));
                            visits.add(i.getArgument(0));
                            return !scenario.equals("veto");
                        });
        MapEditorMessages.MAP_EDITOR_SESSION_TELEPORTED = "teleport";
        MapEditorMessages.MAP_EDITOR_SESSION_ENTERED = "entered";
        try (var tools = mockStatic(StudioWorkbench.class)) {
            editor.enterSession(builder, id.game(), id.map());
            var session = editor.getSession(builder);
            if (scenario.equals("veto")) {
                assertNull(session);
                assertFalse(editor.hasActiveSessions());
                assertTrue(
                        Files.isRegularFile(
                                plugin.paths().prepareSessionsDir().resolve(uuid + ".yml")));
                assertEquals(2, visits.size());
                verify(builder, never()).setGameMode(GameMode.CREATIVE);
                return;
            }
            assertNotNull(session);
            tools.verify(() -> StudioWorkbench.apply(builder));
            var snapshot = plugin.paths().prepareSessionsDir().resolve(uuid + ".yml");
            assertEquals("home", TemplateEditorTarget.read(snapshot).getString("origin.world"));
            var region =
                    Files.createDirectories(
                                    mounted.get(id.editWorldName())
                                            .getWorldFolder()
                                            .toPath()
                                            .resolve("region"))
                            .resolve("r.0.0.mca");
            writeRegion(region, "build");
            var cfg = (LaserBoxConfig) session.getTarget().config();
            cfg.setAreaPos1(new org.bukkit.util.Vector(0, 64, 0));
            cfg.setAreaPos2(new org.bukkit.util.Vector(8, 72, 8));
            cfg.prepareCopyGrid(new org.bukkit.util.Vector(9, 9, 9));
            assertTrue(cfg.markPrepareWorldBuilt());
            session.setStamped(true);
            writeChunk(region.getParent().resolve("r.1.0.mca"));
            editor.saveEditor(builder, false, false);
            assertSame(session, editor.getSession(builder));
            assertDraftRevision(0);
            if (scenario.equals("invalid")) {
                doAnswer(
                                call -> {
                                    PrepareSession checked = call.getArgument(0);
                                    return checked.getTarget()
                                                    .worldName()
                                                    .startsWith("draft_upgrade_")
                                            ? List.of("invalid")
                                            : List.of();
                                })
                        .when(flow)
                        .validate(any());
                editor.saveEditor(builder, true, true);
                assertFalse(plugin.getWorldManager().templates().hasPublishedRevision(id));
                assertDraftRevision(0);
                assertSame(session, editor.getSession(builder));
                assertTrue(session.getTarget().canSaveMap());
                assertEquals(3, visits.size());
                editor.exitSession(builder);
                return;
            }
            editor.saveEditor(builder, true, true);
            assertTrue(live.isPrepareReady());
            assertTrue(session.getTarget().config().isPrepareReady());
            assertSame(session, editor.getSession(builder));
            editor.saveEditor(builder, false);
            assertDraftRevision(1);
            assertEquals(3, visits.size());
            editor.saveEditor(builder, true);
            assertEquals(2, live.getPrepareRevision());
            assertNull(editor.getSession(builder));
            assertFalse(Files.exists(snapshot));
            assertFalse(mounted.containsKey(id.editWorldName()));
            assertEquals(4, visits.size());
            assertEquals(start, visits.getLast());
            verify(builder).setGameMode(GameMode.SURVIVAL);
            verify(inventory).setHeldItemSlot(4);

            var store = plugin.getWorldManager().templates();
            editor.enterSession(builder, id.game(), id.map());
            writeRegion(region, "unpublished");
            editor.exitSession(builder);
            assertDraftRevision(2);
            assertNull(editor.getSession(builder));
            assertEquals(start, visits.getLast());
            editor.enterSession(builder, id.game(), id.map());
            assertEquals("unpublished", readRegion(region));
            editor.discardEditor(builder);
            assertNull(editor.getSession(builder));
            assertFalse(store.hasDraft(id));
            assertTrue(live.isPrepareReady());
            assertEquals(
                    "build", readRegion(store.revisionWorldDir(id, 2).resolve("region/r.0.0.mca")));
        }
    }

    private static void writeRegion(Path path, String marker) throws java.io.IOException {
        Files.writeString(path, "\0".repeat(8192) + marker);
    }

    private static String readRegion(Path path) throws java.io.IOException {
        return Files.readString(path).substring(8192);
    }

    private static void writeChunk(Path file) throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var tag = new java.io.DataOutputStream(bytes)) {
            tag.writeByte(10);
            tag.writeUTF("");
            tag.writeByte(3);
            tag.writeUTF("DataVersion");
            tag.writeInt(4000);
            tag.writeByte(0);
        }
        var region = java.nio.ByteBuffer.allocate(12288);
        region.putInt(513);
        region.position(8192);
        region.putInt(bytes.size() + 1).put((byte) 3).put(bytes.toByteArray());
        Files.write(file, region.array());
    }

    @Test
    void importedWorldLosesGeneratedLayoutReadiness() {
        var doc = new org.bukkit.configuration.file.YamlConfiguration();
        doc.set("prepare.world-built", true);
        doc.set("prepare.replica-extent", 8);
        doc.set("replication.count", 4);
        StudioReplication.invalidateImport(GameTypeEnum.LaserBox, doc);
        assertFalse(doc.getBoolean("prepare.world-built"));
        assertFalse(doc.contains("prepare.replica-extent"));
        assertEquals(4, doc.getInt("replication.count"));
    }
}
