package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;

import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Per-presentation rendering on Folia. Never install a match's theme as the server default. */
public final class WorkerTheme {
    private static final Map<WorldMatchPresentation, WorkerTheme> CACHE = new WeakHashMap<>();
    private final RichMessageFormat format;
    private final WorldMatchPresentation templates;

    private WorkerTheme(WorldMatchPresentation source) {
        var palette = source.theme();
        format =
                palette.equals(ThemePalette.DEFAULT)
                        ? RichMessageFormat.DEFAULT
                        : new RichMessageFormat(palette);
        if (format == RichMessageFormat.DEFAULT) {
            templates = null;
            return;
        }
        // Shared menu and player-format readers accept strings. Resolve semantic styles to
        // standard MiniMessage once, retaining events and placeholder tokens for those readers.
        var values = new HashMap<String, String>();
        source.messages()
                .forEach(
                        (key, value) -> {
                            if (!key.startsWith(ThemePalette.PREFIX))
                                values.put(key, standard(value));
                        });
        templates = new WorldMatchPresentation(values);
    }

    private String standard(String text) {
        if (!RichMessageFormat.rich(text)) return text;
        if (text.indexOf('>') == text.length() - 1 && text.startsWith("<")) {
            return LegacyText.translateColorCodes(text, format);
        }
        return MiniMessage.miniMessage().serialize(format.parse(text));
    }

    private static synchronized WorkerTheme of(WorldMatchPresentation presentation) {
        return CACHE.computeIfAbsent(presentation, WorkerTheme::new);
    }

    public static RichMessageFormat format(WorldMatchPresentation presentation) {
        return of(presentation).format;
    }

    public static WorldMatchPresentation templates(WorldMatchPresentation presentation) {
        var resolved = of(presentation).templates;
        return resolved == null ? presentation : resolved;
    }
}
