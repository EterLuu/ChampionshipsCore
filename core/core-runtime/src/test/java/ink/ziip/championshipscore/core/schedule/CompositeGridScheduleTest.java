package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.spi.game.GameTypeEnum.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.start.*;
import ink.ziip.championshipscore.core.world.template.TemplateWorldFixture;
import ink.ziip.championshipscore.spi.game.*;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestMapConfig;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;

class CompositeGridScheduleTest extends TemplateWorldFixture {
    private Slot area(GameTypeEnum game, String name) throws Exception {
        var id = new MapTemplateId(game, name);
        publish(id);
        var area = new Slot(plugin, id);
        area.getGameConfig()
                .setCountdownBlockDisappearanceBounds(
                        new Vector(520, 65, -490), new Vector(525, 67, -480));
        var manager = plugin.getGameManager().getAreaManager(game);
        doReturn(area).when(manager).getArea(name);
        return area;
    }

    @Test
    void schedulePinsOneWorldThroughRepeatedMapsAndReleasesAfterLastRound() throws Exception {
        for (var game : List.of(TGTTOS, TNTRun, SkyWars, SkyBlockle)) {
            var a = area(game, "one");
            var b = area(game, "two");
            var rounds = List.of(a, b, b, a);
            var schedules =
                    new ScheduleManager(plugin) {
                        int number = 1;

                        @Override
                        public int roundNumber(GameTypeEnum ignored) {
                            return number;
                        }
                    };
            when(plugin.getScheduleManager()).thenReturn(schedules);
            var plan =
                    new EventStartSelection(
                            game,
                            rounds.stream()
                                    .map(v -> RoundMap.single(v.templateId().map()))
                                    .toList(),
                            new EventRoster(List.of()));
            when(plugin.getRankManager().openScoringRun(game))
                    .thenReturn(CompletableFuture.completedFuture(UUID.randomUUID()));
            var ready = schedules.registerSchedule(plan).toCompletableFuture();
            String name = ready(ready.thenApply(ok -> loaded.keySet().iterator().next()));
            assertTrue(ready.join());
            assertTrue(name.startsWith("run_" + game.commandName() + "_"));
            var mounted = loaded.get(name);
            for (int i = 0; i < rounds.size(); i++) {
                schedules.number = i + 1;
                var area = rounds.get(i);
                var owner = schedules.formalRound(game);
                area.prepareRunMode(GameRunMode.EVENT);
                area.applyExecutionContext(owner);
                assertTrue(area.admit());
                assertEquals(name, area.getWorldName());
                assertEquals(Set.of(name), area.eventWorlds());
                assertTrue(area.usesConsumableWorld());
                assertEquals(
                        new Vector(8 + 4096 * (i % 3), 65, 22 + 4096 * (i / 3)),
                        area.getGameConfig().getCountdownBlockDisappearancePos1());
                assertEquals(
                        new Vector(520, 65, -490),
                        area.mapDefinition().getCountdownBlockDisappearancePos1());
                area.release();
                assertNull(area.getActiveRuntimeWorldName());
                assertEquals(0, area.getGridDeltaX());
                worlds.virtualization().unloadIdle(0);
                assertEquals(Map.of(name, mounted), loaded);
            }
            schedules.releaseSchedule(game);
            assertTrue(loaded.isEmpty());
            assertTrue(runtime.activeRevisions(a.templateId()).isEmpty());
            assertTrue(runtime.activeRevisions(b.templateId()).isEmpty());
            verify(server).unloadWorld(mounted, false);
        }
    }

    @Test
    void interruptedScheduleCannotRetireAStillAdmittedRun() throws Exception {
        for (var game : List.of(RiptideRush, FrostbiteConquest, FrostbiteShowdown)) {
            var map = area(game, "arena");
            var worlds = new ScheduleWorlds(plugin);
            var plan =
                    new EventStartSelection(
                            game,
                            Collections.nCopies(3, RoundMap.single("arena")),
                            new EventRoster(List.of()));
            ready(worlds.stage(plan).thenApply(done -> "ready"));
            var match = worlds.world(map, 1);
            assertSame(match, worlds.world(map, 3));
            var view = match.project(map.mapDefinition(), map.templateId(), 3);
            assertEquals(0, view.getGridDeltaX());
            assertEquals(0, view.getGridDeltaZ());
            try (var last = match.retain()) {
                worlds.close();
                assertTrue(loaded.containsKey(view.runtimeWorldName()));
            }
            assertTrue(loaded.isEmpty());
        }
    }

    @Test
    void prewarmsNextCellAndDropsLateTicketsAfterCancellation() throws Exception {
        var id = new MapTemplateId(TGTTOS, "road");
        publish(id);
        var config =
                new TestMapConfig(plugin, id.game(), id.map()) {
                    @Override
                    public Location getSpectatorSpawnPoint() {
                        return resolveRuntimeLocation(
                                new ConfiguredLocation("draft", 520, 64, -490, 0, 0));
                    }

                    @Override
                    public List<Location> roundPreloadLocations() {
                        return List.of(
                                getSpectatorSpawnPoint(), getSpectatorSpawnPoint().add(160, 0, 0));
                    }
                };
        var area = new Slot(plugin, id, config);
        var manager = plugin.getGameManager().getAreaManager(TGTTOS);
        doReturn(area).when(manager).getArea("road");
        var schedule = new ScheduleWorlds(plugin);
        var plan =
                new EventStartSelection(
                        TGTTOS,
                        Collections.nCopies(2, RoundMap.single("road")),
                        new EventRoster(List.of()));
        ready(schedule.stage(plan).thenApply(done -> "ready"));
        var mounted = loaded.values().iterator().next();
        var pending = new CompletableFuture<Chunk>();
        when(plugin.isLoaded()).thenReturn(true);
        when(mounted.getChunkAtAsync(anyInt(), anyInt(), eq(true))).thenReturn(pending);
        try (var bukkit = mockStatic(Bukkit.class)) {
            String name = mounted.getName();
            bukkit.when(() -> Bukkit.getWorld(name)).thenReturn(mounted);
            schedule.admitted(area, 1);
            verify(mounted).getChunkAtAsync(256, 1, true);
            verify(mounted).getChunkAtAsync(266, 1, true);
            schedule.close();
            var chunk = mock(Chunk.class);
            pending.complete(chunk);
            flushTasks();
            verify(chunk, never()).addPluginChunkTicket(plugin);
        }
        assertTrue(loaded.isEmpty());
    }

    @Test
    void unpublishedMapCannotSplitAFormalRotation() throws Exception {
        area(TNTRun, "one");
        var missing = new Slot(plugin, new MapTemplateId(TNTRun, "legacy"));
        var manager = plugin.getGameManager().getAreaManager(TNTRun);
        doReturn(missing).when(manager).getArea("legacy");
        var plan =
                new EventStartSelection(
                        TNTRun,
                        List.of(RoundMap.single("one"), RoundMap.single("legacy")),
                        new EventRoster(List.of()));
        try (var schedule = new ScheduleWorlds(plugin)) {
            assertTrue(
                    assertThrows(IllegalStateException.class, () -> schedule.stage(plan))
                            .getMessage()
                            .contains("legacy"));
            assertTrue(loaded.isEmpty());
        }
    }

    @Test
    void keepsArenaNumbersAndDistributesIndependentWaitingLocations() {
        var area = mock(ink.ziip.championshipscore.core.game.slot.ArenaSlot.class);
        when(area.spectatorArenaLocations())
                .thenReturn(
                        Map.of(3, new Location(null, 30, 70, 1), 1, new Location(null, 10, 70, 1)));
        try (var schedule = new ScheduleWorlds(plugin)) {
            schedule.admitted(area, 1);
            var first = new UUID(0, 0);
            schedule.waitingSpawn(area, first).add(100, 0, 0);
            assertEquals(10, schedule.waitingSpawn(area, first).getX());
            assertEquals(30, schedule.waitingSpawn(area, new UUID(0, 1)).getX());
        }
        var copies = ArenaSelection.explicit(List.of(0));
        var a = new RoundMap("one", copies, ArenaSelection.explicit(List.of(3, 1)));
        var b = new RoundMap("one", copies, ArenaSelection.explicit(List.of(1)));
        var plan = new EventStartSelection(TNTRun, List.of(a, a, a), new EventRoster(List.of()));
        plan.verifyArenas(3, "one", List.of(3, 1));
        assertThrows(IllegalStateException.class, () -> plan.verifyArenas(2, "one", List.of(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new EventStartSelection(TNTRun, List.of(a, b), new EventRoster(List.of())));
    }
}
