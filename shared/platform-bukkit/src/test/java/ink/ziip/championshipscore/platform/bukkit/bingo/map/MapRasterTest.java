package ink.ziip.championshipscore.platform.bukkit.bingo.map;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

class MapRasterTest {
    @Test
    void concurrentCacheHitsAndEvictionsMatchUncachedDeltaE94() {
        IntStream.range(0, 4096)
                .parallel()
                .forEach(
                        i -> {
                            int rgb = i * 0x9e3779b9,
                                    r = (rgb >>> 16) & 255,
                                    g = (rgb >>> 8) & 255,
                                    b = rgb & 255;
                            byte expected = MapColorMatcher.uncached(r, g, b);
                            assertEquals(expected, MapColorMatcher.matchColor(r, g, b));
                            assertEquals(expected, MapColorMatcher.matchColor(r, g, b));
                        });
    }

    @Test
    void digitsMatchCanvasTextIncludingShadowAndRightEdgeClipping() {
        for (int amount : new int[] {1, 4, 10, 23, 567, 890})
            for (boolean shift : new boolean[] {false, true})
                for (int grid : new int[] {0, 2, 4}) {
                    byte[] expected = new byte[16384], actual = new byte[16384];
                    int start = grid * 24 + (amount < 10 ? 22 : 16) - (shift ? 1 : 0);
                    int top = grid * 24 + 20 - (shift ? 1 : 0);
                    var font = org.bukkit.map.MinecraftFont.Font;
                    for (int shadow = 1; shadow >= 0; shadow--) {
                        int x = start + shadow;
                        for (char c : Integer.toString(amount).toCharArray()) {
                            var sprite = font.getChar(c);
                            for (int row = 0; row < font.getHeight(); row++)
                                for (int col = 0; col < sprite.getWidth(); col++) {
                                    int y = top + shadow + row;
                                    if (sprite.get(row, col) && x + col < 128 && y < 128)
                                        expected[y * 128 + x + col] =
                                                (byte) (shadow == 1 ? 47 : 58);
                                }
                            x += sprite.getWidth() + 1;
                        }
                    }
                    TaskCellLayout.drawAmount(actual, grid, grid, amount, shift);
                    assertArrayEquals(expected, actual);
                }
    }
}
