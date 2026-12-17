package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.model.SliderArt;

import org.junit.jupiter.api.Test;

class SliderMapsTest {
    @Test
    void tilePreservesRowMajorViewerOrder() {
        byte[] image = new byte[SliderArt.WIDTH * SliderArt.HEIGHT];
        int tile = 102;
        int base = tile / 16 * 128 * SliderArt.WIDTH + tile % 16 * 128;
        image[base + 63 * SliderArt.WIDTH + 37] = 98;
        var pixels = SliderMaps.tile(image, tile);
        assertEquals(16384, pixels.length);
        assertEquals(98, pixels[63 * 128 + 37]);
        assertEquals(0, SliderMaps.tile(image, tile - 1)[63 * 128 + 37]);
    }
}
