package ink.ziip.championshipscore.shared.presentation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** The portable part of a theme. Only newly created presentations write these attributes. */
public record ThemePalette(
        Map<String, String> palette, String brand, Map<String, String> prefixes) {
    public static final String PREFIX = "presentation.theme.";
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9_-]+");
    private static final Map<String, String> COLORS =
            Map.of(
                    "primary",
                    "#ededed",
                    "muted",
                    "#bababa",
                    "subtle",
                    "#696969",
                    "highlight",
                    "#fff566",
                    "accent",
                    "#ff6b26",
                    "success",
                    "#31e061",
                    "info",
                    "#24abff",
                    "danger",
                    "#ff5555",
                    "special",
                    "#c070ff");
    private static final Map<String, String> PREFIXES = loadPrefixes();

    private static Map<String, String> loadPrefixes() {
        try (var stream =
                ThemePalette.class.getResourceAsStream("/presentation/theme-prefixes.properties")) {
            if (stream == null) throw new IllegalStateException("Missing bundled theme prefixes");
            var properties = new java.util.Properties();
            properties.load(
                    new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
            var values = new LinkedHashMap<String, String>();
            for (String key : properties.stringPropertyNames())
                values.put(key, properties.getProperty(key));
            return Map.copyOf(values);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Unable to load theme prefixes", error);
        }
    }

    public static final ThemePalette DEFAULT =
            new ThemePalette(
                    COLORS, "<gradient:#ffb830:#ff6b26><bold>CC</bold></gradient>", PREFIXES);

    public ThemePalette {
        var colors = new LinkedHashMap<>(COLORS);
        palette.forEach(
                (key, value) -> {
                    if (!COLORS.containsKey(key) || !HEX.matcher(value).matches())
                        throw new IllegalArgumentException(
                                "Invalid palette." + key + ", expected #RRGGBB");
                    colors.put(key, value);
                });
        palette = Map.copyOf(colors);
        Objects.requireNonNull(brand);
        var templates = new LinkedHashMap<>(PREFIXES);
        prefixes.forEach(
                (key, value) -> {
                    if (!KEY.matcher(key).matches())
                        throw new IllegalArgumentException("Invalid prefix key " + key);
                    templates.put(key, value);
                });
        prefixes = Map.copyOf(templates);
    }

    public Map<String, String> attributes() {
        var values = new LinkedHashMap<String, String>();
        values.put(PREFIX + "brand", brand);
        palette.forEach((key, value) -> values.put(PREFIX + "palette." + key, value));
        prefixes.forEach((key, value) -> values.put(PREFIX + "prefixes." + key, value));
        return Map.copyOf(values);
    }

    public static ThemePalette from(Map<String, String> attributes) {
        var colors = new LinkedHashMap<String, String>();
        var templates = new LinkedHashMap<String, String>();
        attributes.forEach(
                (key, value) -> {
                    if (key.startsWith(PREFIX + "palette."))
                        colors.put(key.substring((PREFIX + "palette.").length()), value);
                    if (key.startsWith(PREFIX + "prefixes."))
                        templates.put(key.substring((PREFIX + "prefixes.").length()), value);
                });
        String brand = attributes.get(PREFIX + "brand");
        if (brand == null && colors.isEmpty() && templates.isEmpty()) return DEFAULT;
        return new ThemePalette(colors, brand == null ? DEFAULT.brand : brand, templates);
    }
}
