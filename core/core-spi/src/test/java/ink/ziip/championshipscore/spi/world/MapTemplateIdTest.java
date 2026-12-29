package ink.ziip.championshipscore.spi.world;

import static ink.ziip.championshipscore.spi.game.GameTypeEnum.*;
import static ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class MapTemplateIdTest {
    @Test
    void allDirectoriesAndPolicies() {
        var shared =
                List.of(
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
                List.of(
                        SkyWars,
                        SkyBlockle,
                        DragonEggCarnival,
                        Dodgebolt,
                        FrostbiteConquest,
                        FrostbiteShowdown,
                        RiptideRush,
                        TNTRun,
                        BuildMart,
                        TGTTOS);
        var games = new ArrayList<>(shared);
        games.addAll(fresh);
        assertEquals(EnumSet.complementOf(EnumSet.of(Bingo, MineHunt)), Set.copyOf(games));
        assertEquals("minehunt", MapTemplateId.gameDirectory(MineHunt));
        assertFalse(isTemplateManaged(MineHunt));
        assertThrows(IllegalArgumentException.class, () -> defaultFor(MineHunt));
        assertThrows(IllegalArgumentException.class, () -> new MapTemplateId(MineHunt, "arena"));
        assertEquals(
                List.of(
                        "acerace",
                        "frosthunter",
                        "parkourwarrior",
                        "parkourtag",
                        "laserbox",
                        "lasershowdown",
                        "hotycodydusky",
                        "sulfursoccer",
                        "craftingfeast",
                        "iamnotarobot",
                        "battlebox",
                        "skywars",
                        "skyblockle",
                        "decarnival",
                        "dodgebolt",
                        "frostbite-conquest",
                        "frostbite-showdown",
                        "riptiderush",
                        "tntrun",
                        "buildmart",
                        "tgttos"),
                games.stream().map(MapTemplateId::gameDirectory).toList());
        for (var game : games) {
            assertTrue(isTemplateManaged(game));
            assertEquals(shared.contains(game) ? NON_CONSUMABLE : CONSUMABLE, defaultFor(game));
        }
        assertFalse(isTemplateManaged(Bingo));
        assertThrows(IllegalArgumentException.class, () -> defaultFor(Bingo));
        assertThrows(IllegalArgumentException.class, () -> new MapTemplateId(Bingo, "arena"));
    }

    @Test
    void pathSegmentsAndWorldNames() {
        for (String name :
                List.of("", " ", ".", "..", "a/b", "..\\a", "C:world", "x\ny", ".stage", "a\0b"))
            assertThrows(IllegalArgumentException.class, () -> new MapTemplateId(AceRace, name));
        assertThrows(NullPointerException.class, () -> new MapTemplateId(AceRace, null));
        var id = new MapTemplateId(AceRace, "My track.1");
        assertEquals("inst_acerace_my_track_1_r3", id.instanceWorldName(3));
        assertEquals("run_acerace_ab", id.runWorldName("AB"));
        assertEquals("edit_acerace_my_track_1", id.editWorldName());
        assertThrows(IllegalArgumentException.class, () -> id.runWorldName("/bad"));
        assertEquals("_introduction", MapTemplateId.system(RiptideRush, "_introduction").mapSlug());
    }
}
