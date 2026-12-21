package ink.ziip.championshipscore.protocol.model;

import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;

import java.util.Map;

/** Immutable, Core-owned presentation snapshot for one match. */
public record WorldMatchPresentation(Map<String, String> messages) {
    public WorldMatchPresentation {
        messages = ProtocolSupport.immutableAttributes(messages);
    }

    public String message(String key) {
        String value = messages.get(key);
        if (value == null)
            throw new IllegalArgumentException("Missing world game presentation key " + key);
        return value;
    }

    public ThemePalette theme() {
        return ThemePalette.from(messages);
    }
}
