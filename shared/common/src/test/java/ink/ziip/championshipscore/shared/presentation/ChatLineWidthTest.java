package ink.ziip.championshipscore.shared.presentation;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.Map;

class ChatLineWidthTest {
    @Test
    void countsVisibleBrandPrefixesAndNestedStyles() {
        assertEquals(
                "CC [管理] hello",
                ChatLineWidth.stripColors("<brand> <prefix:admin><primary>hello</primary>"));
        assertEquals("[CC] ", ChatLineWidth.stripColors("<prefix:cc>"));
        assertEquals(14, ChatLineWidth.estimatePixels("<brand>"));
        assertEquals(19, ChatLineWidth.estimatePixels("<b>W</b><gradient:red:blue>XX</gradient>"));
        assertEquals("XX", ChatLineWidth.stripColors("&#ff0000X§aX"));
    }

    @Test
    void usesCustomVisibleText() {
        var theme =
                new ThemePalette(
                        Map.of("accent", "#abcdef"), "XYZ", Map.of("short", "<accent><brand> "));
        assertEquals("XYZ ", ChatLineWidth.stripColors("<prefix:short>", theme));
        assertEquals(22, ChatLineWidth.estimatePixels("<prefix:short>", theme));
    }
}
