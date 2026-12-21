package ink.ziip.championshipscore.shared.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import org.junit.jupiter.api.Test;

import java.util.Map;

class ThemePaletteTest {
    @Test
    void attributesAreImmutableValidatedAndPartOfTheBundleDigest() {
        var theme =
                new ThemePalette(Map.of("accent", "#aBcDeF"), "Games", Map.of("local", "<brand>!"));
        assertThrows(UnsupportedOperationException.class, () -> theme.palette().clear());
        assertEquals("#ededed", theme.palette().get("primary"));
        var bundle = PresentationBundle.of(theme.attributes());
        assertEquals(theme, bundle.theme());
        assertEquals(theme, new WorldMatchPresentation(bundle.messages()).theme());
        assertNotEquals(
                bundle.bundleId(),
                PresentationBundle.of(ThemePalette.DEFAULT.attributes()).bundleId());
        for (var invalid :
                java.util.List.of("abcdef", "#123", "#zzzzzz", " #123456", "#1234567", "<red>"))
            assertThrows(
                    IllegalArgumentException.class,
                    () -> ThemePalette.from(Map.of("presentation.theme.palette.primary", invalid)));
    }

    @Test
    void readingAnOldBundleDoesNotChangeItsContentsOrDigest() {
        var old = Map.of("timer", "&cTime");
        var bundle = PresentationBundle.of(old);
        assertSame(ThemePalette.DEFAULT, bundle.theme());
        assertSame(ThemePalette.DEFAULT, new WorldMatchPresentation(old).theme());
        assertEquals(old, bundle.messages());
        assertEquals(bundle, new PresentationBundle(bundle.bundleId(), old));
    }
}
