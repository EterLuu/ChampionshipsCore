package ink.ziip.championshipscore.api.game.skyisland.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

class SkyIslandBoundaryRulesTest {
    private SkyIslandBoundaryRules rules(String game, int seconds, boolean ghast) throws Exception {
        var yaml = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/" + game + "/area.yml")) {
            yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        assertEquals(seconds, yaml.getInt("timer"));
        assertEquals(ghast, yaml.contains("time.spawn-happy-ghast"));
        assertFalse(yaml.contains("variant") || yaml.contains("rules"));
        return new SkyIslandBoundaryRules(
                yaml.getInt("boundary.default-height"),
                yaml.getInt("boundary.middle-height"),
                yaml.getInt("boundary.lowest-height"),
                yaml.getInt("boundary.radius"),
                seconds,
                yaml.getStringList("shrink-time"));
    }

    @Test
    void shortGameClosesContinuouslyAroundCenterPlatform() throws Exception {
        var shortGame = rules("skywars", 240, false);
        assertFalse(shortGame.at(211).enabled());
        assertEquals(10, shortGame.at(220).untilNext());
        assertTrue(shortGame.at(210).begins());
        assertFalse(shortGame.at(210).bounds().outside(82, 121));
        assertEquals(205, shortGame.at(210).remaining());
        assertEquals(90.0 * 100 / 205, shortGame.at(105).bounds().radius(), 1e-8);
        assertEquals(new SkyIslandBoundaryRules.Bounds(0, 142, 142), shortGame.at(5).bounds());
        assertTrue(shortGame.at(5).stops());
    }

    @Test
    void longGameHasPausesAndAdjacentFinalPhasesWithoutDrift() throws Exception {
        var longGame = rules("skyblockle", 960, true);
        assertFalse(longGame.at(661).enabled());
        assertEquals(240, longGame.at(660).bounds().radius());
        assertEquals(195, longGame.at(645).bounds().radius());
        assertEquals(150, longGame.at(630).bounds().radius());
        assertEquals(longGame.at(630).bounds(), longGame.at(540).bounds());
        assertEquals(30, longGame.at(60).bounds().radius());
        assertFalse(longGame.at(60).stops());
        assertTrue(longGame.at(60).begins());
        assertEquals(50, longGame.at(60).remaining());
        assertEquals(new SkyIslandBoundaryRules.Bounds(0, 76, 76), longGame.at(10).bounds());
    }

    @Test
    void rejectsBrokenOrOverlappingPhases() {
        for (String value : List.of("5:5:0:142", "20:2:1:142", "2:1:4:141", "garbage"))
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            new SkyIslandBoundaryRules(
                                    160, 142, 106, 90, 240, List.of("210:5:20:150", value)));
    }
}
