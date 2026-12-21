package ink.ziip.championshipscore.core.daily;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.Set;

class DailyGameRegistryTest {
    @Test
    void adaptersBelongToOnePluginAndReportTheirRegisteredGame() throws Exception {
        var first = DailyGameRegistry.create(allocate(TestPlugin.class));
        var second = DailyGameRegistry.create(allocate(TestPlugin.class));
        assertEquals(DailyGameRegistry.supportedGames(), first.keySet());
        first.forEach(
                (game, adapter) -> {
                    assertSame(game, adapter.game());
                    assertNotSame(adapter, second.get(game));
                });
        assertThrows(UnsupportedOperationException.class, first::clear);
        assertThrows(
                UnsupportedOperationException.class, DailyGameRegistry.supportedGames()::clear);
    }

    @Test
    void groupsAndPlayerMinimumsAreSeparateConditions() {
        var singleGroup =
                Set.of(
                        GameTypeEnum.MineHunt,
                        GameTypeEnum.AceRace,
                        GameTypeEnum.ParkourWarrior,
                        GameTypeEnum.LaserShowdown);
        for (var game : GameTypeEnum.values()) {
            assertFalse(DailyGameRegistry.hasEnoughQueueGroups(game, 0), game.name());
            assertEquals(
                    singleGroup.contains(game),
                    DailyGameRegistry.hasEnoughQueueGroups(game, 1),
                    game.name());
            assertEquals(
                    DailyGameRegistry.supportedGames().contains(game),
                    DailyGameRegistry.hasEnoughQueueGroups(game, 2),
                    game.name());
        }
    }
}
