package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
abstract class TemplateEditorFixture {
    Player builder;
    final Map<String, BaseGameConfig> definitions = new HashMap<>();
    @TempDir Path data;
    MapTemplateId id;
    final Map<String, World> mounted = new HashMap<>();
    TestPlugin plugin;
    final Logger consoleLog = mock(Logger.class);
    Runnable deferred;
    Object previousServer;
    int saves;
    private World flushed;
    boolean rejectActivation;
    boolean idle = true;
    final List<Player> online = new ArrayList<>();
    final Map<org.bukkit.util.Vector, Material> blocks = new HashMap<>();
    org.bukkit.util.Vector spawn;

    private void save(World world, Object[] args) {
        saves++;
        flushed = args != null && Boolean.TRUE.equals(args[0]) ? world : null;
    }

    @BeforeEach
    void rememberServer() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    void setupServer(MapTemplateId map) throws Exception {
        id = map;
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
                            if (m.getName().equals("getLogger")) return consoleLog;
                            if (m.getName().equals("unloadWorld")) {
                                assertEquals(true, a[1]);
                                assertSame(a[0], flushed, "Flush the editor before closing it");
                                flushed = null;
                                return mounted.remove(((World) a[0]).getName()) != null;
                            }
                            if (m.getName().equals("getPlayer")) {
                                for (var player : online)
                                    if (a[0].equals(player.getUniqueId())) return player;
                                return builder;
                            }
                            if (m.getName().equals("getOnlinePlayers")) return online;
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
        when(games.isGameManagerLoaded(id.game())).thenReturn(true);
        set(plugin, "gameManager", games);
        field(Bukkit.class, "server").set(null, plugin.getServer());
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
                                                    case "getMinHeight" -> -64;
                                                    case "getMaxHeight" -> 320;
                                                    case "getName" -> name;
                                                    case "getWorldFolder" -> getWorldFolder(name);
                                                    case "getEnvironment" -> environment;
                                                    case "setAutoSave" -> {
                                                        flushed = null;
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
                                                        save((World) p, a);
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
    }

    <C extends BaseGameConfig> C setup(
            GameTypeEnum game, java.util.function.BiFunction<TestPlugin, String, C> factory)
            throws Exception {
        setupServer(new MapTemplateId(game, "Arena"));
        var games = plugin.getGameManager();
        C live = factory.apply(plugin, id.map());

        definitions.put(id.map(), live);
        var manager =
                new ArenaSlotManager<C, ArenaSlot<C>>(plugin) {
                    public void load() {}

                    @Override
                    public boolean canEditMap(String name) {
                        return idle && definitions.containsKey(name);
                    }

                    @Override
                    public void refreshMapInstances(String name) {
                        if (rejectActivation) {
                            rejectActivation = false;
                            throw new IllegalStateException("Activation rejected");
                        }
                    }

                    protected C registeredConfig(String name) {
                        return (C) definitions.get(name);
                    }

                    protected boolean createAreaDraft(String name) {
                        C copy = factory.apply(TemplateEditorFixture.this.plugin, name);
                        if (!createTemplateDraft(copy)) return false;
                        definitions.put(name, copy);
                        ArenaSlot<C> slot = mock(ArenaSlot.class);
                        when(slot.getGameTypeEnum()).thenReturn(game);
                        registerMapInstances(name, List.of(slot));
                        return true;
                    }

                    @Override
                    protected void onAreaDetached(String name) {
                        super.onAreaDetached(name);
                        definitions.remove(name);
                    }

                    protected boolean loadAreaAfterRename(String name, String world) {
                        throw new AssertionError();
                    }
                };
        doReturn(manager).when(games).getAreaManager(game);
        var store = plugin.getWorldManager().templates();
        assertTrue(live.createTemplateDraft(store.draftConfigFile(id), store.draftAssetsDir(id)));
        return live;
    }

    TemplateEditorTarget open(BaseGameConfig live) throws java.io.IOException {
        return TemplateEditorTarget.open(
                plugin, id, live, TemplateSource.editor(plugin.getWorldManager().templates(), id));
    }

    void assertDraftRevision(int expected) throws Exception {
        var draft = plugin.getWorldManager().templates().draftDir(id);
        assertEquals(
                expected,
                MapTemplateStore.readYaml(draft.resolve("draft-meta.yml"))
                        .get("based-on-revision"));
        assertEquals(
                expected,
                MapTemplateStore.readYaml(draft.resolve("map.yml")).get("prepare.revision"));
    }

    static void writeRegion(Path path, String marker) throws java.io.IOException {
        Files.writeString(path, "\0".repeat(8192) + marker);
    }

    static String readRegion(Path path) throws java.io.IOException {
        return Files.readString(path).substring(8192);
    }
}
