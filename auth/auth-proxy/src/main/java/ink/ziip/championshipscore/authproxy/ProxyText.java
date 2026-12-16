package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.shared.presentation.ThemeRenderer;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

final class ProxyText {
    private static final LegacyComponentSerializer SECTION =
            LegacyComponentSerializer.builder()
                    .hexColors()
                    .useUnusualXRepeatedCharacterHexFormat()
                    .build();

    private ProxyText() {}

    static String format(String text) {
        return SECTION.serialize(ThemeRenderer.DEFAULT.deserialize(text == null ? "" : text));
    }
}
