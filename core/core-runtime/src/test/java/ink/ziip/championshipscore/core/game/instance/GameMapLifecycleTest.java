package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Level;

class GameMapLifecycleTest {
    @TempDir Path directory;

    @Test
    void concurrentLoadsShareCompletionAndPublishOnlyAfterReturningToMain() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("old");
            var first = f.area.loadMap(World.Environment.NORMAL);
            var startup = f.area.mapOperationSnapshot();
            assertNotSame(first, startup);
            assertSame(first, f.area.loadMap(World.Environment.NORMAL));
            assertEquals(1, f.async.size());
            assertFalse(first.isDone());
            f.runAsync();
            assertEquals("published", f.worldContents());
            assertFalse(first.isDone());
            assertNull(f.area.activeSession());
            assertFalse(startup.isDone());
            f.runMain();
            assertTrue(startup.getNow(false));
            assertTrue(first.join());
            assertNull(f.area.activeSession());
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
            assertEquals(1, f.worlds.loads);
        }
    }

    @Test
    void unpublishedDraftIsLoadedWithoutDeletingItsFiles() throws Exception {
        try (var f = new Fixture(directory)) {
            f.config.ready = false;
            f.writeWorld("draft");
            assertTrue(f.area.loadPublishedMapOrDraft(World.Environment.NORMAL).join());
            assertEquals("draft", f.worldContents());
            assertFalse(Files.exists(f.template));
            assertTrue(f.async.isEmpty());
        }
    }

    @Test
    void missingPublishedTemplateFallsBackToDraftAndClearsReadiness() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeWorld("draft");
            assertTrue(f.area.loadPublishedMapOrDraft(World.Environment.NORMAL).join());
            assertFalse(f.config.ready);
            assertEquals("draft", f.worldContents());
        }
    }

    @Test
    void templateDraftDoesNotLoadAStandaloneWorld() throws Exception {
        try (var f = new Fixture(directory)) {
            set(f.config, "mapAssetsDir", directory.resolve("assets"));
            assertTrue(f.area.loadPublishedMapOrDraft(World.Environment.NORMAL).join());
            assertEquals(0, f.worlds.loads);
            assertNull(f.area.activeSession());
            assertTrue(f.async.isEmpty());
        }
    }

    @Test
    void publicationStagesReloadsAndRemovesPreviousTemplateAfterSuccess() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("old-published");
            f.writeWorld("new-draft");
            var save = f.area.saveMap(World.Environment.NORMAL);
            f.drain();
            assertTrue(save.join());
            assertEquals("new-draft", f.templateContents());
            assertEquals("new-draft", f.worldContents());
            assertEquals(List.of("arena"), f.templateEntries());
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
            assertEquals(List.of(true), f.worlds.unloadSaves);
        }
    }

    @Test
    void failedStagingPreservesPublishedTemplateAndEditableDraft() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("old-published");
            f.writeWorld("new-draft");
            f.worlds.failStaging = true;
            var save = f.area.saveMap(World.Environment.NORMAL);
            f.drain();
            assertFalse(save.join());
            assertEquals("old-published", f.templateContents());
            assertEquals("new-draft", f.worldContents());
            assertEquals(List.of("arena"), f.templateEntries());
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
        }
    }

    @Test
    void failedPublishedReloadRestoresPreviousTemplateAndReturnsFailure() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("old-published");
            f.writeWorld("new-draft");
            f.worlds.failedLoads = 1;
            var save = f.area.saveMap(World.Environment.NORMAL);
            f.drain();
            assertFalse(save.join());
            assertEquals("old-published", f.templateContents());
            assertEquals("old-published", f.worldContents());
            assertEquals(List.of("arena"), f.templateEntries());
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
        }
    }

    @Test
    void mountDoesNotReloadConfiguration() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.config.reloadsSucceed = false;
            var load = f.area.loadMap(World.Environment.NORMAL);
            f.drain();
            assertTrue(load.join());
            assertEquals(0, f.config.reloads);
            assertNull(f.area.activeSession());
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
        }
    }

    @Test
    void unloadFailureLeavesWorldAndTemplateUntouched() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("draft");
            f.worlds.unloadsSucceed = false;
            assertFalse(f.area.saveMap(World.Environment.NORMAL).join());
            assertEquals("published", f.templateContents());
            assertEquals("draft", f.worldContents());
            assertTrue(f.async.isEmpty());
        }
    }

    @Test
    void disposalCompletesQueuedLoadAndPreventsOldFileDeletion() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("draft");
            var load = f.area.loadMap(World.Environment.NORMAL);
            f.area.dispose();
            assertFalse(load.join());
            f.drain();
            assertEquals("draft", f.worldContents());
            assertEquals(0, f.worlds.loads);
            assertNull(f.area.activeSession());
        }
    }

    @Test
    void disposalAfterCopyPreventsOldMainCallbackFromLoadingWorld() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            var load = f.area.loadMap(World.Environment.NORMAL);
            f.runAsync();
            assertFalse(f.main.isEmpty());
            f.area.dispose();
            assertFalse(load.join());
            f.drain();
            assertEquals(0, f.worlds.loads);
            assertNull(f.area.activeSession());
            assertEquals(GameStageEnum.END, f.area.getGameStageEnum());
        }
    }

    @Test
    void disposalDuringPublicationCannotReloadDraftOrLeaveFuturePending() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("draft");
            var save = f.area.saveMap(World.Environment.NORMAL);
            f.area.dispose();
            assertTrue(save.isDone());
            assertFalse(save.join());
            f.drain();
            assertEquals("draft", f.worldContents());
            assertEquals("published", f.templateContents());
            assertEquals(0, f.worlds.loads);
            assertNull(f.area.activeSession());
        }
    }

    @Test
    void queuedMainRequestIsRejectedAfterDisposal() throws Exception {
        try (var f = new Fixture(directory)) {
            f.primary = false;
            var load = f.area.loadPublishedMapOrDraft(World.Environment.NORMAL);
            f.primary = true;
            f.area.dispose();
            assertTrue(load.isDone());
            assertFalse(load.join());
            f.drain();
            assertEquals(0, f.config.reloads);
            assertNull(f.area.activeSession());
        }
    }

    @Test
    void schedulerRejectionAndPluginShutdownResolveFailure() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.rejectScheduling = true;
            assertFalse(f.area.loadMap(World.Environment.NORMAL).join());
            f.rejectScheduling = false;
            var load = f.area.loadMap(World.Environment.NORMAL);
            set(f.plugin, "loaded", false);
            f.drain();
            assertFalse(load.join());
            assertEquals(0, f.worlds.loads);
        }
    }

    @Test
    void abortWaitsForTheOwnedLoadBeforeReportingReadiness() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            var load = f.area.loadMap(World.Environment.NORMAL);
            var abort = f.area.abortAndReset();
            assertFalse(abort.isDone());
            f.drain();
            assertTrue(load.join());
            assertTrue(abort.join());
        }
    }

    @Test
    void publicationOwnsTheWholeRequestIncludingStagingAndFinalCleanup() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("draft");
            var save = f.area.saveMap(World.Environment.NORMAL);
            var abort = f.area.abortAndReset();
            assertSame(save, f.area.loadMap(World.Environment.NORMAL));
            assertFalse(f.area.saveMap(World.Environment.NORMAL).join());
            assertEquals(1, f.async.size());
            assertFalse(abort.isDone());
            f.runAsync();
            f.runMain();
            f.runAsync();
            f.runMain();
            assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
            var cleanupWait = f.area.abortAndReset();
            assertFalse(cleanupWait.isDone());
            f.drain();
            assertTrue(cleanupWait.join());
            assertTrue(save.join());
            assertTrue(abort.join());
            assertEquals("draft", f.templateContents());
            assertEquals("draft", f.worldContents());
        }
    }

    @Test
    void disposalAfterStagingCannotUnloadOrDeleteAReplacementWorld() throws Exception {
        try (var f = new Fixture(directory)) {
            f.writeTemplate("published");
            f.writeWorld("draft");
            var save = f.area.saveMap(World.Environment.NORMAL);
            f.runAsync();
            f.runMain();
            f.writeWorld("replacement-owner");
            f.area.dispose();
            assertFalse(save.join());
            f.drain();
            assertTrue(f.worlds.loaded);
            assertEquals(List.of(true), f.worlds.unloadSaves);
            assertEquals("replacement-owner", f.worldContents());
            assertNull(f.area.activeSession());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        // Only the JavaPlugin loader shell is bypassed; all objects under test are constructed.
        final TestPlugin plugin = allocate(TestPlugin.class);
        final ArrayDeque<Runnable> async = new ArrayDeque<>();
        final ArrayDeque<Runnable> main = new ArrayDeque<>();
        final Path template;
        final Path world;
        final Worlds worlds;
        final Config config;
        final Area area;
        boolean primary = true;
        boolean rejectScheduling;

        Fixture(Path root) throws Exception {
            template = root.resolve("data/maps/arena");
            world = root.resolve("worlds/arena");
            var scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (rejectScheduling)
                                    throw new IllegalStateException("scheduler stopped");
                                switch (m.getName()) {
                                    case "runTaskAsynchronously" -> async.add((Runnable) a[1]);
                                    case "runTask" -> main.add((Runnable) a[1]);
                                    default -> throw new AssertionError(m.getName());
                                }
                                return null;
                            });
            var manager =
                    proxy(
                            PluginManager.class,
                            (p, m, a) -> {
                                throw new AssertionError(
                                        "Map operations must not register listeners: " + m);
                            });
            worlds = new Worlds(plugin, world);
            set(worlds, "dimensions", world.getParent().toFile());
            set(
                    worlds,
                    "mainFolder",
                    Files.createDirectories(root.resolve("worlds/main")).toFile());
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isPrimaryThread" -> primary;
                                        case "getScheduler" -> scheduler;
                                        case "getPluginManager" -> manager;
                                        case "getWorld" -> worlds.loaded ? worlds.world : null;
                                        default -> throw new AssertionError(m.getName());
                                    });
            set(plugin, "server", server);
            set(plugin, "dataFolder", root.resolve("data").toFile());
            set(plugin, "isEnabled", true);
            set(plugin, "loaded", true);
            set(plugin, "worldManager", worlds);
            field(Bukkit.class, "server").set(null, server);
            config = new Config(plugin);
            area = new Area(plugin, config);
            assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
        }

        void writeTemplate(String text) throws Exception {
            write(template, text);
        }

        void writeWorld(String text) throws Exception {
            write(world, text);
            worlds.loaded = true;
        }

        String templateContents() throws Exception {
            return Files.readString(template.resolve("marker"));
        }

        String worldContents() throws Exception {
            return Files.readString(world.resolve("marker"));
        }

        static void write(Path folder, String text) throws Exception {
            Files.createDirectories(folder);
            Files.writeString(folder.resolve("marker"), text);
        }

        List<String> templateEntries() throws Exception {
            try (var files = Files.list(template.getParent())) {
                return files.map(path -> path.getFileName().toString()).sorted().toList();
            }
        }

        void runAsync() {
            primary = false;
            try {
                async.removeFirst().run();
            } finally {
                primary = true;
            }
        }

        void runMain() {
            main.removeFirst().run();
        }

        void drain() {
            for (int i = 0; !async.isEmpty() || !main.isEmpty(); i++) {
                assertTrue(i < 30, "map workflow must terminate");
                if (!async.isEmpty()) runAsync();
                if (!main.isEmpty()) runMain();
            }
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }

    private static final class Worlds extends WorldManager {
        final Path folder;
        final World world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getPlayers" -> List.of();
                                    default -> throw new AssertionError(m.getName());
                                });
        final List<Boolean> unloadSaves = new ArrayList<>();
        boolean loaded;
        boolean unloadsSucceed = true;
        boolean failStaging;
        int failedLoads;
        int loads;

        Worlds(TestPlugin plugin, Path folder) {
            super(plugin);
            this.folder = folder;
        }

        @Override
        public File getWorldFolder(String name) {
            return folder.toFile();
        }

        @Override
        public boolean prepareWorldForFirstLoad(String name) {
            return true;
        }

        @Override
        public boolean unloadForRestore(String name, boolean save) {
            unloadSaves.add(save);
            if (!unloadsSucceed) return false;
            loaded = false;
            return true;
        }

        @Override
        public boolean loadWorld(String name, World.Environment environment, boolean readOnly) {
            loads++;
            if (failedLoads-- > 0) return false;
            loaded = true;
            return true;
        }

        @Override
        public boolean copyWorldFiles(File source, File target) {
            if (failStaging && target.getName().endsWith("-staging")) {
                assertTrue(target.mkdirs());
                return false;
            }
            return super.copyWorldFiles(source, target);
        }
    }

    private static final class Config extends BaseGameConfig {
        @Override
        public GameTypeEnum gameType() {
            return GameTypeEnum.ParkourTag;
        }

        boolean ready = true;

        boolean reloadsSucceed = true;
        int reloads;

        Config(TestPlugin plugin) {
            super(plugin, "arena");
        }

        @Override
        public boolean reloadConfigurationChecked(Path folder) {
            reloads++;
            return reloadsSucceed;
        }

        @Override
        public boolean isPrepareReady() {
            return ready;
        }

        @Override
        public boolean markPrepareDirty() {
            ready = false;
            return true;
        }

        @Override
        public String getAreaName() {
            return "arena";
        }

        @Override
        public String getFolderName() {
            return "test/";
        }

        @Override
        public String getResourceName() {
            return "test.yml";
        }

        @Override
        public int getLatestVersion() {
            return 2;
        }

        @Override
        public Vector getAreaPos1() {
            return null;
        }

        @Override
        public Vector getAreaPos2() {
            return null;
        }

        @Override
        public void setSpectatorSpawnPoint(Location location) {}

        @Override
        public Location getSpectatorSpawnPoint() {
            return null;
        }
    }

    private static final class Area extends TestArena {
        Area(TestPlugin plugin, Config config) {
            super(plugin, GameTypeEnum.ParkourTag, config);
        }

        @Override
        public String getWorldName() {
            return "arena";
        }

        @Override
        public boolean canSaveMap() {
            return getGameStageEnum() == GameStageEnum.WAITING;
        }

        @Override
        protected void logGame(Level level, String event, String message) {}

        @Override
        public Set<UUID> getSpectatorUniqueIds() {
            return Set.of();
        }
    }
}
