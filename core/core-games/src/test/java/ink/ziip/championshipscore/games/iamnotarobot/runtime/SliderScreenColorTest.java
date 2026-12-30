package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.model.SliderStationId;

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
                List.of(SliderStationId.values()).stream()
                        .map(SliderScreen::handleMaterial)
                        .toList());
        var fills = new HashSet<Material>();
        for (var hall : SliderStationId.values()) {
            var fill = SliderScreen.fillMaterial(hall);
            assertNotEquals(Material.LIME_CONCRETE, fill);
            assertNotEquals(SliderScreen.handleMaterial(hall), fill);
            assertTrue(fills.add(fill));
        }
    }
}
