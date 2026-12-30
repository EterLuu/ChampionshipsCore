package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.spi.world.*;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestMapConfig;

import org.bukkit.*;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

public abstract class TemplateWorldFixture {
    public static class TestActivation implements MapTemplateStore.Activation {
        @Override
        public boolean canRollbackTo(int revision) {
            return true;
        }

        @Override
        public void apply(MapTemplateManifest manifest) throws java.io.IOException {}
    }

    public static final MapTemplateStore.Activation ACCEPT = new TestActivation();

    public static void configDraft(MapTemplateStore store, MapTemplateId id, Path file)
            throws java.io.IOException {
        var target = store.draftConfigFile(id);
        Files.createDirectories(target.getParent());
        Files.copy(file, target);
    }

    protected static class Slot extends TestArena {
        public Slot(RuntimePlugin plugin, MapTemplateId id) {
            this(plugin, id, new TestMapConfig(plugin, id.game(), id.map()));
        }

        public Slot(RuntimePlugin plugin, MapTemplateId id, TestMapConfig definition) {
            super(plugin, id.game(), definition);
        }

        @Override
        public Location getSpectatorSpawnLocation() {
            return getGameConfig().getSpectatorSpawnPoint();
        }

        public boolean admit() {
            return beginLoading(() -> {});
        }

        public void release() {
            transitionTo(GameStageEnum.WAITING);
        }
    }

    protected RuntimePlugin plugin;
    @TempDir Path root;
    final MapTemplateId race = new MapTemplateId(GameTypeEnum.AceRace, "track");
    final MapTemplateId run = new MapTemplateId(GameTypeEnum.TGTTOS, "round");
    protected final Map<String, World> loaded = new HashMap<>();
    final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
    protected WorldManager worlds;
    protected TemplateRuntimeService runtime;
    protected Path source;
    protected Server server;

    @BeforeEach
    protected void setup() throws Exception {
        // World staging reads the plugin concurrently. Create its services before staging.
        plugin = mock(RuntimePlugin.class);
        when(plugin.getGameManager()).thenReturn(mock(GameManager.class, RETURNS_DEEP_STUBS));
        when(plugin.getRankManager()).thenReturn(mock(RankManager.class));
        when(plugin.getPrepareSessionManager()).thenReturn(mock(MapPreparation.class));
        server = mock(Server.class);
        var scheduler = mock(BukkitScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(
                        call -> {
                            queue.add(call.getArgument(1));
                            return null;
                        });
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.paths()).thenReturn(PluginPaths.of(root));
        when(server.getWorld(anyString()))
                .thenAnswer(call -> loaded.get((String) call.getArgument(0)));
        when(server.unloadWorld(any(World.class), anyBoolean()))
                .thenAnswer(
                        call -> {
                            assertEquals(Boolean.FALSE, call.getArgument(1));
                            World world = call.getArgument(0);
                            return loaded.remove(world.getName(), world);
                        });
        Thread main = Thread.currentThread();
        worlds =
                new WorldManager(plugin) {
                    @Override
                    public java.io.File getDimensionsContainer() {
                        return root.toFile();
                    }

                    @Override
                    public boolean isMainWorld(World world) {
                        return false;
                    }

                    @Override
                    public boolean cloneWithLinks() {
                        return true;
                    }

                    @Override
                    public boolean prepareWorldForFirstLoad(String name) {
                        assertNotSame(main, Thread.currentThread());
                        return true;
                    }

                    @Override
                    public boolean loadWorld(
                            String name, World.Environment environment, boolean readOnly) {
                        assertSame(main, Thread.currentThread());
                        assertTrue(readOnly);
                        World world = mock(World.class);
                        when(world.getName()).thenReturn(name);
                        when(world.getEnvironment()).thenReturn(environment);
                        when(world.getWorldFolder()).thenReturn(root.resolve(name).toFile());
                        return loaded.put(name, world) == null;
                    }
                };
        when(plugin.getWorldManager()).thenReturn(worlds);
        runtime = worlds.templateRuntime();
        source = Files.createDirectory(root.resolve("source"));
        Files.writeString(source.resolve("level.dat"), "test");
    }

    protected void publish(MapTemplateId id) throws Exception {
        worlds.templates()
                .publishRevision(
                        id,
                        source,
                        null,
                        null,
                        TemplateConsumptionMode.defaultFor(id.game()),
                        World.Environment.NORMAL,
                        1,
                        -1,
                        null,
                        ACCEPT);
    }

    protected String ready(CompletableFuture<String> future) throws Exception {
        while (!future.isDone()) Objects.requireNonNull(queue.poll(5, TimeUnit.SECONDS)).run();
        return future.join();
    }

    protected void flushTasks() {
        while (!queue.isEmpty()) queue.remove().run();
    }

    @AfterEach
    protected void drain() throws Exception {
        worlds.unload();
        flushTasks();
        assertTrue(loaded.isEmpty());
        try (var paths = Files.list(root)) {
            assertFalse(
                    paths.anyMatch(
                            p -> p.getFileName().toString().matches("(inst_|run_|[.]retired-).*")));
        }
    }
}
