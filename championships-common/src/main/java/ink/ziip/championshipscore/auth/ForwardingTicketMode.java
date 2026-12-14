package ink.ziip.championshipscore.auth;

import java.util.Locale;

public enum ForwardingTicketMode {
    DISABLED,
    OPTIONAL,
    REQUIRED;

    public static ForwardingTicketMode parse(String value, ForwardingTicketMode fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return fallback;
        }
    }
}
