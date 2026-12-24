package ink.ziip.championshipscore.spi.team;

import java.util.Locale;

/** Distinguishes human teams from pure competition-bot teams in formal rosters. */
public enum TeamEntrantKind {
    HUMAN,
    BOT;

    public static TeamEntrantKind fromWire(String raw) {
        if (raw == null || raw.isBlank()) return HUMAN;
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "HUMAN" -> HUMAN;
            case "BOT", "PURE_BOT" -> BOT;
            default -> throw new IllegalArgumentException("Unsupported team entrant kind: " + raw);
        };
    }
}
