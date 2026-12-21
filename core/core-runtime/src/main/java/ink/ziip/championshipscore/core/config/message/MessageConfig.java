package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.ConfigSections;
import ink.ziip.championshipscore.core.config.ConfigurationFields;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.presentation.display.TextDisplayStyle;
import ink.ziip.championshipscore.core.presentation.display.WorldTextStyles;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.shared.presentation.PlayerTextFormat;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

@Getter
@ConfigSections({
    AceRaceMessages.class,
    AdminMessages.class,
    BattleBoxMessages.class,
    BingoMessages.class,
    BuildMartMessages.class,
    DailyMessages.class,
    DodgeboltMessages.class,
    DragonEggCarnivalMessages.class,
    EventMessages.class,
    FrostbiteMessages.class,
    GameMessages.class,
    HotyCodyDuskyMessages.class,
    LaserBoxMessages.class,
    LaserShowdownMessages.class,
    MapEditorMessages.class,
    ParkourTagMessages.class,
    ParkourWarriorMessages.class,
    RiptideRushMessages.class,
    ScoreMessages.class,
    ServerMessages.class,
    SkyIslandMessages.class,
    SulfurSoccerMessages.class,
    TGTTOSMessages.class,
    TNTRunMessages.class,
    TeamMessages.class
})
public class MessageConfig extends BaseConfigurationFile {
    private static final org.bukkit.configuration.file.YamlConfiguration DEFAULT_DOCUMENT =
            loadDefaults();
    private static final PlayerTextFormat PLAYER_TEXT_DEFAULTS =
            loadPlayerText(DEFAULT_DOCUMENT, null);
    private static final MaterialDisplayFormat MATERIAL_DISPLAY_DEFAULTS =
            MaterialDisplayFormat.read(DEFAULT_DOCUMENT, null);
    private static final java.util.Map<String, String> CODE_DEFAULTS = loadCodeDefaults();

    private record Presentation(
            java.util.Map<String, String> messages,
            java.util.Map<String, java.util.List<String>> lore,
            GameDisplayCatalog catalog,
            PlayerTextFormat playerText,
            MaterialDisplayFormat materials,
            java.util.Map<WorldTextStyles.Profile, TextDisplayStyle> worldText) {}

    private static volatile Presentation presentation =
            new Presentation(
                    CODE_DEFAULTS,
                    loadLore(DEFAULT_DOCUMENT),
                    GameDisplayCatalog.read(DEFAULT_DOCUMENT, DEFAULT_DOCUMENT),
                    PLAYER_TEXT_DEFAULTS,
                    MATERIAL_DISPLAY_DEFAULTS,
                    WorldTextStyles.read(DEFAULT_DOCUMENT, DEFAULT_DOCUMENT));
    private static final java.util.regex.Pattern ARGUMENT =
            java.util.regex.Pattern.compile("%arg([1-9][0-9]*)%");

    private static org.bukkit.configuration.file.YamlConfiguration loadDefaults() {
        try (var stream = MessageConfig.class.getResourceAsStream("/message.yml")) {
            if (stream == null) throw new IllegalStateException("Missing message.yml resource");
            var document = new org.bukkit.configuration.file.YamlConfiguration();
            document.load(
                    new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
            return document;
        } catch (java.io.IOException
                | org.bukkit.configuration.InvalidConfigurationException exception) {
            throw new IllegalStateException("Cannot load message.yml text defaults", exception);
        }
    }

    static java.util.List<String> defaultStringList(String path) {
        return DEFAULT_DOCUMENT.getStringList(path);
    }

    private static java.util.Map<String, String> loadCodeDefaults() {
        var defaults = new java.util.LinkedHashMap<String, String>();
        DEFAULT_DOCUMENT
                .getValues(true)
                .forEach(
                        (key, value) -> {
                            if (value instanceof String text
                                    && !key.startsWith("catalog.")
                                    && !key.startsWith("palette.")
                                    && !key.startsWith("prefixes.")
                                    && !key.equals("brand")
                                    && !key.startsWith(PlayerTextFormat.PREFIX)
                                    && !key.startsWith(MaterialDisplayFormat.PATH)
                                    && !key.startsWith(WorldTextStyles.PATH + "."))
                                defaults.put(key, text);
                        });
        for (var field : ConfigurationFields.of(MessageConfig.class))
            defaults.remove(field.getAnnotation(ConfigOption.class).path());
        // These annotated messages also supply spectator and Worker templates before rendering.
        for (var shared :
                java.util.List.of("spectator.flight-speed", "games.Bingo.teleport.no-teammates"))
            defaults.put(shared, DEFAULT_DOCUMENT.getString(shared));
        return java.util.Map.copyOf(defaults);
    }

    private static java.util.Map<String, java.util.List<String>> loadLore(
            org.bukkit.configuration.file.YamlConfiguration document) {
        var result = new java.util.LinkedHashMap<String, java.util.List<String>>();
        for (String path : DEFAULT_DOCUMENT.getKeys(true)) {
            if (!path.startsWith("games.Bingo.") || !DEFAULT_DOCUMENT.isList(path)) continue;
            Object value = document.get(path, DEFAULT_DOCUMENT.getList(path));
            if (value instanceof String single) result.put(path, java.util.List.of(single));
            else if (value instanceof java.util.List<?> lines
                    && lines.stream().allMatch(String.class::isInstance))
                result.put(path, lines.stream().map(String.class::cast).toList());
            else throw new IllegalArgumentException(path + " must be text or a list of text");
        }
        return java.util.Map.copyOf(result);
    }

    /** Raw scalar/list access for dynamically selected card, task and voting messages. */
    public static java.util.List<String> messageLines(String path) {
        var current = presentation;
        var lines = current.lore().get(path);
        if (lines != null) return lines;
        String text = current.messages().get(path);
        return text == null ? null : java.util.List.of(text);
    }

    private static PlayerTextFormat loadPlayerText(
            org.bukkit.configuration.file.YamlConfiguration document, PlayerTextFormat defaults) {
        var values = new java.util.LinkedHashMap<String, String>();
        if (defaults != null) values.putAll(defaults.attributes());
        values.put(PlayerTextFormat.PREFIX + "version", "1");
        for (String key : PlayerTextFormat.KEYS) {
            String path = PlayerTextFormat.PREFIX + key;
            if (defaults != null && !document.isSet(path)) continue;
            Object value = document.get(path);
            if (!(value instanceof String text))
                throw new IllegalArgumentException(path + " must be text");
            values.put(path, text);
        }
        return PlayerTextFormat.from(values);
    }

    public static GameDisplayCatalog gameCatalog() {
        return presentation.catalog();
    }

    public static GameDisplayCatalog.Entry gameDisplay(GameTypeEnum game) {
        return gameCatalog().get(game);
    }

    public static ThemePalette theme() {
        return RichMessageFormat.active().theme();
    }

    private static ThemePalette readTheme(
            org.bukkit.configuration.file.YamlConfiguration document) {
        var values = new java.util.LinkedHashMap<String, String>();
        for (String path : java.util.List.of("palette", "prefixes")) {
            if (!document.isSet(path)) continue;
            var section = document.getConfigurationSection(path);
            if (section == null) throw new IllegalArgumentException(path + " must be a section");
            section.getValues(false)
                    .forEach(
                            (key, value) -> {
                                if (!(value instanceof String text))
                                    throw new IllegalArgumentException(
                                            path + "." + key + " must be text");
                                values.put(ThemePalette.PREFIX + path + "." + key, text);
                            });
        }
        if (document.isSet("brand")) {
            if (!(document.get("brand") instanceof String brand))
                throw new IllegalArgumentException("brand must be text");
            values.put(ThemePalette.PREFIX + "brand", brand);
        }
        return ThemePalette.from(values);
    }

    public static PlayerTextFormat playerTextFormat() {
        return presentation.playerText();
    }

    public static MaterialDisplayFormat materialDisplayFormat() {
        return presentation.materials();
    }

    public static TextDisplayStyle worldTextStyle(WorldTextStyles.Profile profile) {
        return presentation.worldText().get(profile);
    }

    @Override
    protected boolean translatesLegacyColors(String path) {
        return true;
    }

    @Override
    public void loadFromConfiguration(org.bukkit.configuration.file.YamlConfiguration document) {
        var messages = new java.util.LinkedHashMap<>(CODE_DEFAULTS);
        for (String path : CODE_DEFAULTS.keySet()) {
            if (!document.isSet(path)) continue;
            Object value = document.get(path);
            if (!(value instanceof String text))
                throw new IllegalArgumentException(path + " must be text");
            messages.put(path, text);
        }
        var taskKeys = document.getConfigurationSection("games.Bingo.task");
        if (taskKeys != null)
            taskKeys.getValues(true)
                    .forEach(
                            (key, value) -> {
                                if (value instanceof String text)
                                    messages.put("games.Bingo.task." + key, text);
                            });
        var lore = loadLore(document);
        var catalog = GameDisplayCatalog.read(document, DEFAULT_DOCUMENT);
        var playerText = loadPlayerText(document, PLAYER_TEXT_DEFAULTS);
        var materialDisplay = MaterialDisplayFormat.read(document, MATERIAL_DISPLAY_DEFAULTS);
        var displayStyles = WorldTextStyles.read(document, DEFAULT_DOCUMENT);
        var theme = readTheme(document);
        var format =
                theme.equals(ThemePalette.DEFAULT)
                        ? RichMessageFormat.DEFAULT
                        : new RichMessageFormat(theme);
        publishValues(readValues(document, format));
        if (loadingDefaults) return;
        RichMessageFormat.install(format);
        presentation =
                new Presentation(
                        java.util.Map.copyOf(messages),
                        lore,
                        catalog,
                        playerText,
                        materialDisplay,
                        displayStyles);
    }

    public static String logText(String key, Object... arguments) {
        if (!key.startsWith("logs."))
            throw new IllegalArgumentException("Not a log template: " + key);
        return codeText(key, arguments);
    }

    /** Convert message placeholders to the native sidebar tokens before freezing the board. */
    public static String sidebarTemplate(String key) {
        return codeText(key).replaceAll("%(rank[.][a-z-]+|round|total)%", "{$1}");
    }

    /** Serialize trusted template styling before inserting legacy sidebar or PAPI values. */
    public static String legacyText(String key, Object... arguments) {
        return substitute(
                key,
                ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                        codeText(key)),
                arguments);
    }

    /** Raw templates retain each caller's existing colour conversion and work during bootstrap. */
    public static String codeText(String key, Object... arguments) {
        String template = presentation.messages().get(key);
        if (template == null) throw new IllegalArgumentException("Unknown message key: " + key);
        return substitute(key, template, arguments);
    }

    private static String substitute(String key, String template, Object[] arguments) {
        if (arguments.length == 0) return template;
        var matcher = ARGUMENT.matcher(template);
        var rendered = new StringBuilder();
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1)) - 1;
            if (index >= arguments.length)
                throw new IllegalArgumentException("Missing argument for message: " + key);
            String replacement = String.valueOf(arguments[index]);
            // Match Java concatenation even when an object's toString() itself returns null.
            if (replacement == null) replacement = "null";
            matcher.appendReplacement(
                    rendered, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }

    private final String fileName = PluginPaths.RELATIVE.messageFile().toString();
    private final String resourceName = "message.yml";

    public MessageConfig(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }
}
