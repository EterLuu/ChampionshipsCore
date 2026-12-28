package ink.ziip.championshipscore.protocol.model;

import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;

import java.util.Map;

/** Immutable, Core-owned presentation snapshot for one match. */
public record WorldMatchPresentation(Map<String, String> messages) {
    public static final String VIEWER_BADGE = "spectator.viewer-badge";

    /** Keys in the extensible v13 presentation map, never serialized as enum ordinals. */
    public enum Sideline {
        WAITING("tab.waiting-status", "sidebar.waiting-status", "spectator.waiting-badge"),
        ELIMINATED(
                "tab.eliminated-status", "sidebar.eliminated-status", "spectator.eliminated-badge");

        private final String tabKey;
        private final String sidebarKey;
        private final String badgeKey;

        Sideline(String tabKey, String sidebarKey, String badgeKey) {
            this.badgeKey = badgeKey;
            this.tabKey = tabKey;
            this.sidebarKey = sidebarKey;
        }

        public String badgeKey() {
            return badgeKey;
        }

        public String tabKey() {
            return tabKey;
        }

        public String sidebarKey() {
            return sidebarKey;
        }
    }

    public WorldMatchPresentation {
        messages = ProtocolSupport.immutableAttributes(messages);
    }

    public String message(String key) {
        String value = messages.get(key);
        if (value == null)
            throw new IllegalArgumentException("Missing world game presentation key " + key);
        return value;
    }

    /** Validate live admissions without changing how historical manifests are decoded. */
    public void requireSidelineLabels() {
        message(VIEWER_BADGE);
        for (var status : Sideline.values()) {
            message(status.badgeKey());
            message(status.tabKey());
            message(status.sidebarKey());
        }
    }

    public ThemePalette theme() {
        return ThemePalette.from(messages);
    }
}
