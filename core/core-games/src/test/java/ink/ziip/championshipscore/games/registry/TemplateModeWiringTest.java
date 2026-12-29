package ink.ziip.championshipscore.games.registry;

import static ink.ziip.championshipscore.spi.game.GameTypeEnum.*;
import static ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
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
        assertEquals(11, shared.size());
        assertEquals(10, fresh.size());
        assertFalse(isTemplateManaged(Bingo));
        assertThrows(IllegalArgumentException.class, () -> defaultFor(Bingo));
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
            assertTrue(
                    Arrays.stream(GameModule.definition(game).type().getDeclaredMethods())
                            .noneMatch(m -> m.getName().endsWith("SharedMapWorlds")));
        }
        assertEquals(42, names.size());
        assertTrue(
                Arrays.stream(ArenaSlotManager.class.getDeclaredMethods())
                        .noneMatch(m -> m.getName().endsWith("SharedMapWorlds")));
        assertEquals("buildmart_area", BuildMartManager.worldNameFor("area"));
    }
}
