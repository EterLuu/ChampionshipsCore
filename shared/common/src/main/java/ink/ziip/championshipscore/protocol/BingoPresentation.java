package ink.ziip.championshipscore.protocol;

import ink.ziip.championshipscore.shared.presentation.ThemePalette;

import java.util.Map;

/** Immutable, Core-owned presentation snapshot for one match. */
public record BingoPresentation(Map<String, String> messages) {
    public BingoPresentation {
        messages = ProtocolSupport.immutableAttributes(messages);
    }

    public String message(String key) {
        String value = messages.get(key);
        if (value == null)
            throw new IllegalArgumentException("Missing Bingo presentation key " + key);
        return value;
    }

    public ThemePalette theme() {
        return ThemePalette.from(messages);
    }
}
