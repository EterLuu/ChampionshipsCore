package ink.ziip.championshipscore.core.logging;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Stable Core log labels and database timestamps. */
public final class LogText {
    private LogText() {}

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    public static String currentTimestamp() {
        return formatTimestamp(Instant.now());
    }

    public static String formatTimestamp(Instant time) {
        return TIMESTAMP.format(time.atZone(ZoneId.systemDefault()));
    }

    public static String formatGameLog(
            GameTypeEnum gameType, String area, String stage, String event, String message) {
        String game = gameType == null ? "-" : gameType.toString();
        return "["
                + plainLogValue(game)
                + " - "
                + plainLogValue(area)
                + "] "
                + plainLogValue(stage)
                + " · "
                + plainLogValue(event)
                + " | "
                + plainLogValue(message);
    }

    public static String formatModuleLog(String module, String event, String message) {
        return "["
                + plainLogValue(module)
                + "] "
                + plainLogValue(event)
                + " | "
                + plainLogValue(message);
    }

    private static String plainLogValue(String value) {
        if (value == null || value.isBlank()) return "-";
        return LegacyText.plainText(value);
    }
}
