package ink.ziip.championshipscore.games.registry;

import static ink.ziip.championshipscore.spi.game.GameTypeEnum.*;
import static ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.junit.jupiter.api.Test;

import java.util.*;

class TemplateModeWiringTest {
    @Test
    void everyMapHasIndependentIdentityAndItsGamesMode() {
        var shared =
                EnumSet.of(
                        AceRace,
                        FrostHunter,
                        ParkourWarrior,
                        ParkourTag,
                        LaserBox,
                        LaserShowdown,
                        HotyCodyDusky,
                        SulfurSoccer,
                        CraftingFeast,
                        IAmNotARobot,
                        BattleBox);
        var fresh =
                EnumSet.of(
                        TGTTOS,
                        TNTRun,
                        SkyWars,
                        SkyBlockle,
                        BuildMart,
                        DragonEggCarnival,
                        Dodgebolt,
                        FrostbiteConquest,
                        FrostbiteShowdown,
                        RiptideRush);
        var names = new HashSet<String>();
        for (var game : GameTypeEnum.values()) {
            if (game == Bingo || game == MineHunt) {
                assertFalse(isTemplateManaged(game));
                assertThrows(IllegalArgumentException.class, () -> defaultFor(game));
                continue;
            }
            assertTrue(isTemplateManaged(game));
            assertNotEquals(shared.contains(game), fresh.contains(game));
            assertSame(
                    shared.contains(game) ? NON_CONSUMABLE : CONSUMABLE,
                    defaultFor(GameModule.definition(game).game()));
            for (var map : List.of("one", "two"))
                assertTrue(names.add(new MapTemplateId(game, map).instanceWorldName(1)));
        }
    }
}
