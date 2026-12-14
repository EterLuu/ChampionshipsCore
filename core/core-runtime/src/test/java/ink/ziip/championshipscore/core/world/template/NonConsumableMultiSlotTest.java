package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.junit.jupiter.api.Test;

import java.util.List;

class NonConsumableMultiSlotTest extends TemplateWorldFixture {
    @Test
    void oneMountPerMapThroughOverlappingAndConsecutiveSlots() throws Exception {
        for (var game :
                List.of(GameTypeEnum.LaserBox, GameTypeEnum.BattleBox, GameTypeEnum.ParkourTag)) {
            var id = new MapTemplateId(game, "arena");
            publish(id);
            var first = new Slot(plugin, id);
            var second =
                    new Slot(
                            plugin,
                            id,
                            (ink.ziip.championshipscore.support.TestMapConfig)
                                    first.mapDefinition());
            assertTrue(first.admit());
            assertTrue(second.admit());
            assertFalse(first.usesConsumableWorld());
            assertNotSame(first.mapDefinition(), first.getGameConfig());
            var name = first.getWorldName();
            assertEquals(id.instanceWorldName(1), name);
            assertEquals(name, second.getWorldName());
            try (var observer = worlds.virtualization().acquire(List.of(name))) {
                ready(observer.ready().thenApply(ignored -> name));
            }
            var world = loaded.get(name);
            assertNotNull(world);
            first.release();
            first.release();
            worlds.virtualization().unloadIdle(0);
            assertSame(world, loaded.get(name));
            second.release();
            assertSame(world, loaded.get(name));
            try (var next = MatchWorld.acquire(plugin, List.of(id))) {
                next.ready().join();
                assertSame(world, loaded.get(name));
                assertEquals(1, loaded.size());
            }
            worlds.virtualization().unloadIdle(0);
            verify(server).unloadWorld(world, false);
            assertTrue(loaded.isEmpty());
        }
    }
}
