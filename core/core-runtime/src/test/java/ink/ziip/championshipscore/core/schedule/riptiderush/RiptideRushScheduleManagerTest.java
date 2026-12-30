package ink.ziip.championshipscore.core.schedule.riptiderush;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.core.world.template.TemplateWorldFixture;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.junit.jupiter.api.Test;

import java.util.List;

class RiptideRushScheduleManagerTest extends TemplateWorldFixture {
    @Test
    void allRoundsDisplayResultsForTenSeconds() throws Exception {

        var schedule = allocate(RiptideRushScheduleManager.class);
        assertEquals(200L, schedule.resultDisplayTicks(true));
        assertEquals(200L, schedule.resultDisplayTicks(false));
    }

    @Test
    void oneRaceAndSharedLessonUseOneDisposableMountAcrossThreeRounds() throws Exception {
        var race = new MapTemplateId(GameTypeEnum.RiptideRush, "race");
        var lesson = MapTemplateId.system(GameTypeEnum.RiptideRush, "_introduction");
        publish(race);
        worlds.templates()
                .publishRevision(
                        lesson,
                        source,
                        null,
                        null,
                        ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.NON_CONSUMABLE,
                        org.bukkit.World.Environment.NORMAL,
                        1,
                        -1,
                        null,
                        ACCEPT);
        var slot = new Slot(plugin, race);
        try (var match = MatchWorld.acquire(plugin, List.of(race), List.of(lesson))) {
            ready(match.ready().thenApply(v -> "ready"));
            assertEquals(1, loaded.size());
            var name = loaded.keySet().iterator().next();
            assertTrue(name.startsWith("run_riptiderush_"));
            var offset = match.auxiliaryOrigin(lesson);
            for (int i = 1; i <= 3; i++) {
                var view = match.project(slot.mapDefinition(), race, i);
                assertEquals(name, view.runtimeWorldName());
                assertEquals(4096, offset.deltaBlockX() - view.getGridDeltaX());
            }
            assertThrows(IllegalArgumentException.class, () -> match.auxiliaryOrigin(race));
        }
        assertTrue(loaded.isEmpty());
    }
}
