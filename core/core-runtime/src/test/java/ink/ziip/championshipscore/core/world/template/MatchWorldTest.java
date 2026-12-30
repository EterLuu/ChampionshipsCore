package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class MatchWorldTest extends TemplateWorldFixture {
    @Test
    void abortedStandaloneRunWaitsForAllOccupantsBeforeUnloadingAndDeleting() throws Exception {
        publish(run);
        var slot = new Slot(plugin, run);
        assertTrue(slot.admit());
        String name = slot.getWorldName();
        assertTrue(name.startsWith("run_tgttos_"));
        try (var observer = worlds.virtualization().acquire(List.of(name))) {
            ready(observer.ready().thenApply(done -> name));
        }
        var mounted = loaded.get(name);
        var player = mock(Player.class);
        var spectator = mock(Player.class);
        var occupants = new ArrayList<>(List.of(player, spectator));
        when(mounted.getPlayers()).thenReturn(occupants);
        var lobby = new Location(mock(World.class), 0, 70, 0);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(spectator.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(mounted);
        when(spectator.getWorld()).thenReturn(mounted);
        when(player.teleport(lobby)).thenAnswer(call -> occupants.remove(player));
        when(spectator.teleport(lobby))
                .thenReturn(false)
                .thenAnswer(call -> occupants.remove(spectator));
        when(plugin.isEnabled()).thenReturn(true);
        var retry = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        try (var config = mockStatic(CCConfig.class)) {
            config.when(CCConfig::lobbyLocation).thenReturn(lobby);
            slot.release();
            assertEquals(List.of(spectator), occupants);
            verify(server, never()).unloadWorld(mounted, false);
            verify(server.getScheduler()).runTaskLater(eq(plugin), retry.capture(), eq(20L));
            retry.getValue().run();
        }
        assertTrue(occupants.isEmpty());
        verify(server).unloadWorld(mounted, false);
        assertFalse(java.nio.file.Files.exists(root.resolve(name)));
        assertTrue(slot.admit());
        assertNotEquals(name, slot.getWorldName());
        slot.release();
    }

    @Test
    void systemLessonSharesMountAndCarnivalKeepsEndEnvironment() throws Exception {
        var lesson = MapTemplateId.system(GameTypeEnum.RiptideRush, "_introduction");
        var carnival = new MapTemplateId(GameTypeEnum.DragonEggCarnival, "egg");
        worlds.templates()
                .publishRevision(
                        lesson,
                        source,
                        null,
                        null,
                        TemplateConsumptionMode.NON_CONSUMABLE,
                        World.Environment.NORMAL,
                        0,
                        0,
                        null,
                        ACCEPT);
        worlds.templates()
                .publishRevision(
                        carnival,
                        source,
                        null,
                        null,
                        TemplateConsumptionMode.CONSUMABLE,
                        World.Environment.THE_END,
                        0,
                        0,
                        null,
                        ACCEPT);
        try (var a = runtime.acquireNonConsumable(lesson);
                var b = runtime.acquireNonConsumable(lesson)) {
            assertEquals(ready(a.readyWorldName()), ready(b.readyWorldName()));
            assertEquals(lesson.instanceWorldName(1), b.worldName());
            var area = new Slot(plugin, carnival);
            assertTrue(area.admit());
            var name = area.getWorldName();
            try (var observer = worlds.virtualization().acquire(List.of(name))) {
                ready(observer.ready().thenApply(done -> name));
            }
            assertEquals(World.Environment.THE_END, loaded.get(name).getEnvironment());
            area.release();
            assertEquals(Set.of(a.worldName()), loaded.keySet());
        }
    }

    @Test
    void manifestConsumptionModeOverrideIsHonoredAndMissingRevisionNeverFallsThrough()
            throws Exception {
        worlds.templates()
                .publishRevision(
                        run,
                        source,
                        null,
                        null,
                        TemplateConsumptionMode.NON_CONSUMABLE,
                        World.Environment.NORMAL,
                        0,
                        0,
                        null,
                        ACCEPT);
        var slot = new Slot(plugin, run);
        assertTrue(slot.admit());
        assertEquals(run.instanceWorldName(1), slot.getWorldName());
        assertFalse(slot.usesConsumableWorld());
        slot.release();

        // Multi-cell composite grid rejects NON_CONSUMABLE override and never mounts legacy worlds.
        assertThrows(
                IllegalArgumentException.class,
                () -> MatchWorld.acquire(plugin, List.of(run, run)));
        worlds.virtualization().unloadIdle(0);
        // Corrupting a published manifest must fail fast instead of silently falling back.
        java.nio.file.Files.writeString(
                root.resolve("templates")
                        .resolve(run.gameSlug())
                        .resolve(run.map())
                        .resolve("manifest.yml"),
                "current-revision: -1\n");
        assertThrows(RuntimeException.class, slot::admit);
        assertFalse(slot.usesTemplateWorld());
    }

    @Test
    void everyGameAdmitsAPublishedWorldAndUnbindsOnRelease() throws Exception {
        for (var game : GameTypeEnum.values()) {
            if (!ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                    game)) continue;
            var id = new MapTemplateId(game, "sample");
            var area = new Slot(plugin, id);
            assertFalse(area.hasPublishedTemplate());
            publish(id);
            assertTrue(area.hasPublishedTemplate());
            assertTrue(area.admit(), game.name());
            String name = area.getWorldName();
            var consumable =
                    TemplateConsumptionMode.defaultFor(game) == TemplateConsumptionMode.CONSUMABLE;
            if (consumable) assertTrue(name.startsWith("run_" + id.gameSlug() + "_"));
            else assertEquals(id.instanceWorldName(1), name);
            try (var observer = worlds.virtualization().acquire(List.of(name))) {
                ready(observer.ready().thenApply(done -> name));
            }
            assertEquals(Set.of(name), area.eventWorlds());
            assertEquals(consumable, area.usesConsumableWorld());
            area.release();
            assertNull(area.getActiveRuntimeWorldName());
            assertEquals(!consumable, loaded.containsKey(name));
            worlds.virtualization().unloadIdle(0);
        }
    }
}
