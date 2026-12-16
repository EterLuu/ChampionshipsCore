package ink.ziip.championshipscore.authbridge;

import ink.ziip.championshipscore.shared.presentation.ThemeRenderer;

import net.kyori.adventure.text.Component;

public final class BridgeText {
    private BridgeText() {}

    public static Component component(String text) {
        return ThemeRenderer.DEFAULT.deserialize(text == null ? "" : text);
    }
}
