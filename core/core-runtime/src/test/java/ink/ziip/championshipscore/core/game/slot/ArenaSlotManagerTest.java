package ink.ziip.championshipscore.core.game.slot;

import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.configDraft;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.schedule.RoundSchedule;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestMapConfig;
import ink.ziip.championshipscore.support.TestPairedArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

class ArenaSlotManagerTest {
    @TempDir Path directory;

    @Test
    void idleCopiesRemainProtectedThroughoutTheirOwnFormalSchedule() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var game = GameTypeEnum.ParkourTag;
        var schedules = allocate(ScheduleManager.class);
        set(plugin, "scheduleManager", schedules);
        var round = new RoundSchedule(plugin, schedules, game);
        set(round, "enabled", true);
        set(
                round,
                "selection",
                new EventStartSelection(
                        game,
                        List.of(RoundMap.single("first"), RoundMap.single("next")),
                        new EventRoster(List.of())));
        set(schedules, "schedules", java.util.Map.of(game, round));
        for (String name : List.of("first", "next", "other")) {
            var area = area(new TestMapConfig(plugin, GameTypeEnum.ParkourTag, name));
            set(area, "gameTypeEnum", game);
            manager.register(name, List.of(area));
        }
        assertFalse(manager.getSetupTarget(game, "next").canSaveMap());
        assertFalse(manager.deleteArea("first"));
        assertFalse(manager.canRenameArea("next"));
        assertTrue(manager.canEditMap("other"));
        set(round, "enabled", false);
        assertTrue(manager.canEditMap("first"));
        assertTrue(manager.canEditMap("next"));
    }

    @Test
    void oldEditorCannotPublishAnUnrelatedMapReusingItsName() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var game = GameTypeEnum.ParkourTag;
        assertTrue(manager.addArea("same", "world"));
        var stale = manager.getSetupTarget(game, "same");
        assertTrue(stale.canSaveMap());
        var store = plugin.getWorldManager().templates();
        var id = new MapTemplateId(game, "same");
        configDraft(store, id, Files.writeString(directory.resolve("map.yml"), "name: same"));
        assertTrue(manager.deleteArea("same"));
        assertFalse(store.exists(id));
        assertTrue(manager.addArea("same", "other"));
        assertFalse(stale.canSaveMap());
        assertFalse(stale.saveMap(org.bukkit.World.Environment.NORMAL).join());
        assertTrue(manager.getSetupTarget(game, "same").canSaveMap());
    }

    @Test
    void registrationKeepsOwnedCopiesAndPublishesReadOnlySnapshots() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "map");
        var first = area(config);
        var second = area(config);
        var supplied = new ArrayList<>(List.of(first, second));
        manager.register("map", supplied);
        supplied.clear();
        assertEquals(List.of(first, second), manager.getMapInstances("map"));
        assertEquals(2, manager.getRuntimeInstances().size());
        assertSame(first, manager.getArea("map"));
        assertThrows(
                UnsupportedOperationException.class, () -> manager.getMapInstances("map").clear());
    }

    @Test
    void detachingOneMapReleasesEveryCopyAndKeepsOtherMaps() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "first");
        var first = area(config);
        var second = area(config);
        // Ownership follows the registration even if two definitions share a config object.
        var unrelated = area(config);
        manager.register("first", List.of(first, second));
        manager.register("other", List.of(unrelated));
        assertNotNull(manager.beginRename("first", "next"));
        assertEquals(1, first.disposals);
        assertEquals(1, second.disposals);
        assertEquals(0, unrelated.disposals);
        assertEquals(List.of(), manager.getMapInstances("first"));
        assertEquals(List.of(unrelated), List.copyOf(manager.getRuntimeInstances()));
    }

    @Test
    void renameReservesBothNamesUntilCommitAndKeepsUnrelatedMapsAvailable() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        assertTrue(manager.addArea("old", "world"));
        assertTrue(manager.addArea("other", "world"));
        assertNull(manager.beginRename("old", "OTHER"));
        try (var rename = manager.beginRename("old", "new")) {
            assertNotNull(rename);
            assertFalse(manager.addArea("OLD", "world"));
            assertFalse(manager.addArea("New", "world"));
            assertTrue(manager.addArea("another", "world"));
            assertTrue(manager.canEditMap("other"));
            assertTrue(rename.loadTarget("world"));
            assertNull(manager.getArea("new"));
            assertNull(manager.getMapConfig("new"));
            assertFalse(manager.getAreaNameList().contains("new"));
            assertFalse(manager.canEditMap("new"));
            assertFalse(manager.deleteArea("new"));
            assertTrue(manager.getMapInstances("new").isEmpty());
            assertEquals(2, manager.getRuntimeInstances().size());
            assertFalse(rename.loadTarget("world"));
        }
        assertNotNull(manager.getArea("new"));
        assertTrue(manager.canEditMap("new"));
        assertTrue(manager.addArea("old", "world"));
        assertEquals(4, manager.getRuntimeInstances().size());
    }

    @Test
    void rollbackAfterPartialLoadDisposesItsReplacementAndRestoresTheSource() throws Exception {
        var manager = new Manager(plugin());
        assertTrue(manager.addArea("old", "world"));
        try (var rename = manager.beginRename("old", "new")) {
            manager.failPreload = true;
            assertThrows(IllegalStateException.class, () -> rename.loadTarget("world"));
            Area failed = manager.areas.get("new");
            rename.discardTarget();
            assertEquals(1, failed.disposals);
            manager.failPreload = false;
            assertTrue(rename.restoreSource("world"));
            assertFalse(manager.canEditMap("old"));
        }
        assertTrue(manager.canEditMap("old"));
        assertTrue(manager.addArea("new", "world"));
    }

    @Test
    void aStaleRollbackCannotDetachAnotherRegistrationOrCloseANewerRename() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        assertTrue(manager.addArea("old", "world"));
        var first = manager.beginRename("old", "new");
        assertTrue(first.loadTarget("world"));
        var other = area(new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "new"));
        manager.register("new", List.of(other));
        first.discardTarget();
        first.close();
        assertSame(other, manager.getArea("new"));
        assertEquals(0, other.disposals);
        var second = manager.beginRename("new", "old");
        assertNotNull(second);
        first.close();
        assertFalse(first.restoreSource("world"));
        assertFalse(first.loadTarget("world"));
        assertFalse(manager.addArea("old", "world"));
        assertTrue(second.loadTarget("world"));
        second.close();
        assertNotNull(manager.getArea("old"));
    }

    @Test
    void clearInvalidatesInFlightRenameAndDisposesItsUnpublishedTarget() throws Exception {
        var manager = new Manager(plugin());
        assertTrue(manager.addArea("old", "world"));
        var rename = manager.beginRename("old", "new");
        assertTrue(rename.loadTarget("world"));
        var target = manager.areas.get("new");
        manager.clearAreas();
        assertEquals(1, target.disposals);
        assertTrue(manager.addArea("new", "world"));
        rename.discardTarget();
        assertFalse(rename.restoreSource("world"));
        assertNotNull(manager.getArea("new"));
    }

    @Test
    void anActiveCopyPreventsMapRemoval() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "map");
        var first = area(config);
        var active = area(config);
        active.stage = GameStageEnum.PROGRESS;
        manager.register("map", List.of(first, active));
        assertNull(manager.beginRename("map", "next"));
        assertFalse(manager.deleteArea("map"));
        assertEquals(0, first.disposals);
        assertEquals(0, active.disposals);
    }

    @Test
    void deletionRemovesOnlyItsDefinitionAndOwnedCopies() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "first");
        var first = area(config);
        var second = area(config);
        var otherConfig = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "other");
        var other = area(otherConfig);
        var store = plugin.getWorldManager().templates();
        var source = Files.writeString(directory.resolve("map.yml"), "name: test");
        var firstId = new MapTemplateId(GameTypeEnum.ParkourTag, "first");
        var otherId = new MapTemplateId(GameTypeEnum.ParkourTag, "other");
        configDraft(store, firstId, source);
        configDraft(store, otherId, source);
        var firstFile = store.activeConfigFile(firstId);
        var otherFile = store.activeConfigFile(otherId);
        manager.register("first", List.of(first, second));
        manager.register("other", List.of(other));
        assertTrue(manager.deleteArea("first"));
        assertFalse(Files.exists(firstFile));
        assertTrue(Files.exists(otherFile));
        assertEquals(1, first.disposals);
        assertEquals(1, second.disposals);
        assertEquals(0, other.disposals);
        assertEquals(List.of(), manager.getMapInstances("first"));
    }

    @Test
    void clearingReleasesTheSecondaryIndexBeforeTheNextLoad() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "map");
        var first = area(config);
        var second = area(config);
        manager.register("map", List.of(first, second));
        manager.clearAreas();
        assertTrue(manager.getRuntimeInstances().isEmpty());
        assertTrue(manager.getMapInstances("map").isEmpty());
        assertTrue(manager.getAreaNameList().isEmpty());
        assertEquals(1, first.disposals);
        assertEquals(1, second.disposals);
        var replacement = area(config);
        manager.register("map", List.of(replacement));
        assertEquals(List.of(replacement), manager.getMapInstances("map"));
    }

    @Test
    void failedPoolGrowthDisposesOnlyCopiesCreatedByThatAttempt() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "map");
        var partial = area(config);
        var failure = new IllegalStateException("copy construction failed");
        IntFunction<Area> factory =
                index -> {
                    if (index == 2) throw failure;
                    return partial;
                };
        var first = area(config);
        assertSame(
                failure,
                assertThrows(
                        IllegalStateException.class,
                        () ->
                                manager.createMapInstances(
                                        "map",
                                        3,
                                        index -> index == 0 ? first : factory.apply(index))));
        assertEquals(1, first.disposals);
        assertEquals(1, partial.disposals);
        assertNull(manager.getArea("map"));

        var original = area(config);
        manager.register("map", List.of(original));
        assertSame(
                failure,
                assertThrows(
                        IllegalStateException.class,
                        () -> manager.resizeMapInstances("map", 3, factory)));
        assertEquals(2, partial.disposals);
        assertEquals(0, original.disposals);
        assertEquals(List.of(original), manager.getMapInstances("map"));
    }

    @Test
    void aRetiringActiveCopyStillPreventsEditingUntilItCanBeDisposed() throws Exception {
        var plugin = plugin();
        var manager = new Manager(plugin);
        var config = new TestMapConfig(plugin, GameTypeEnum.ParkourTag, "map");
        var first = area(config);
        var active = area(config);
        manager.register("map", List.of(first, active));
        active.stage = GameStageEnum.PROGRESS;
        assertEquals(List.of(first), manager.resizeMapInstances("map", 1, index -> fail()));
        assertFalse(manager.canEditMap("map"));
        assertFalse(manager.canRenameArea("map"));
        assertEquals(0, active.disposals);
        active.stage = GameStageEnum.WAITING;
        assertEquals(List.of(first), manager.resizeMapInstances("map", 1, index -> fail()));
        assertTrue(manager.canEditMap("map"));
        assertEquals(1, active.disposals);
    }

    private TestPlugin plugin() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var field = JavaPlugin.class.getDeclaredField("dataFolder");
        field.setAccessible(true);
        field.set(plugin, directory.toFile());
        set(plugin, "worldManager", new WorldManager(plugin));
        set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
        return plugin;
    }

    private static Area area(TestMapConfig config) throws Exception {
        var area = allocate(Area.class);
        area.config = config;
        set(area, "gameTypeEnum", GameTypeEnum.ParkourTag);
        return area;
    }

    private static final class Manager extends ArenaSlotManager<BaseGameConfig, Area> {
        private Manager(TestPlugin plugin) {
            super(plugin);
        }

        void register(String name, List<Area> instances) {
            registerMapInstances(name, instances);
        }

        @Override
        public void load() {}

        private boolean failPreload;

        @Override
        protected boolean loadAreaAfterRename(String name, String worldName) {
            createAreaDraft(name);
            if (failPreload) throw new IllegalStateException("preload failed");
            return true;
        }

        @Override
        protected boolean createAreaDraft(String name) {
            try {
                register(
                        name,
                        List.of(area(new TestMapConfig(plugin, GameTypeEnum.ParkourTag, name))));
                return true;
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }
    }

    private static final class Area extends TestPairedArena {
        private TestMapConfig config;
        private GameStageEnum stage;
        private int disposals;

        private Area() {
            super(null, null);
        }

        @Override
        public void dispose() {
            disposals++;
        }

        @Override
        public GameStageEnum getGameStageEnum() {
            return stage == null ? GameStageEnum.WAITING : stage;
        }

        @Override
        public TestMapConfig getGameConfig() {
            return config;
        }
    }
}
