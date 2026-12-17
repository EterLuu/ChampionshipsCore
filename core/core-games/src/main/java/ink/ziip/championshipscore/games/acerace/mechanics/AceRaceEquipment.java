package ink.ziip.championshipscore.games.acerace.mechanics;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/** Equipment available for the course segment after a progress point. */
public enum AceRaceEquipment {
    NONE("none", "games.AceRace.equipment.none"),
    ELYTRA("elytra", "games.AceRace.equipment.elytra"),
    TRIDENT("trident", "games.AceRace.equipment.trident"),
    DOLPHINS_GRACE("dolphins_grace", "games.AceRace.equipment.dolphins-grace");

    private final String configValue;
    private final String displayNameKey;

    AceRaceEquipment(@NotNull String configValue, @NotNull String displayNameKey) {
        this.configValue = configValue;
        this.displayNameKey = displayNameKey;
    }

    public @NotNull String configValue() {
        return configValue;
    }

    public @NotNull String displayName() {
        return MessageConfig.codeText(displayNameKey);
    }

    public static @NotNull AceRaceEquipment fromConfig(String value) {
        if (value == null) return NONE;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (AceRaceEquipment equipment : values()) {
            if (equipment.configValue.equals(normalized)) return equipment;
        }
        return NONE;
    }
}
