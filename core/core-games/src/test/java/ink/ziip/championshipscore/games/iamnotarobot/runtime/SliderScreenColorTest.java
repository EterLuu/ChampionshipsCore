package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

class SliderScreenColorTest {
    @Test
    void handlesRepeatTheRailColorsAndProgressNeverLooksCompleted() {
        assertEquals(
                List.of(
                        Material.BLUE_CONCRETE,
                        Material.ORANGE_CONCRETE,
                        Material.LIME_CONCRETE,
                        Material.PURPLE_CONCRETE),
                List.of(SliderHall.values()).stream().map(SliderScreen::handleMaterial).toList());
        var fills = new HashSet<Material>();
        for (var hall : SliderHall.values()) {
            var fill = SliderScreen.fillMaterial(hall);
            assertNotEquals(Material.LIME_CONCRETE, fill);
            assertNotEquals(SliderScreen.handleMaterial(hall), fill);
            assertTrue(fills.add(fill));
        }
    }
}
