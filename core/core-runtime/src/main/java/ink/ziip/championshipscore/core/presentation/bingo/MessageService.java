package ink.ziip.championshipscore.core.presentation.bingo;

import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Localised text for the bingo subsystem. Exposes the {@code global()} / {@code tr()} / {@code
 * component()} surface the task and GUI code calls, backed by Bukkit {@link YamlConfiguration}
 * (whose dot-path lookups already resolve nested keys like {@code task.collect}). Lang files live
 * at {@code <dataFolder>/games/bingo/lang/<locale>.yml}, seeded from the bundled jar resources on
 * first run.
 */
public final class MessageService {
    /** The live instance, exposed so deeply-nested render code can localize text statically. */
    private static volatile MessageService instance;

    private final Plugin plugin;
    private final Logger log;
    private volatile String prefix = "";
    private volatile String locale = "zh_CN";
    private volatile YamlConfiguration current = new YamlConfiguration();
    private volatile YamlConfiguration fallback = new YamlConfiguration();

    public MessageService(Plugin plugin, String prefix, String locale) {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        ensureBundledLangFiles();
        reload(prefix, locale);
        instance = this;
    }

    /**
     * The live message service, for static render code that has no service reference of its own.
     */
    public static MessageService global() {
        return instance;
    }

    public void reload(String newPrefix, String newLocale) {
        String loadedPrefix = color(newPrefix == null ? "" : newPrefix);
        String loadedLocale = (newLocale == null || newLocale.isBlank()) ? "zh_CN" : newLocale;
        YamlConfiguration loadedCurrent = load(loadedLocale);
        YamlConfiguration loadedFallback =
                load(loadedLocale.equalsIgnoreCase("zh_CN") ? "en_US" : "zh_CN");
        this.prefix = loadedPrefix;
        this.locale = loadedLocale;
        this.current = loadedCurrent;
        this.fallback = loadedFallback;
    }

    /**
     * Releases the static rendering bridge only when it still points at this manager-owned
     * instance.
     */
    public void close() {
        if (instance == this) instance = null;
    }

    /**
     * Whether a lang key resolves (current locale or fallback), without logging a miss like {@link
     * #tr}.
     */
    public boolean has(String key) {
        return getRaw(key) != null;
    }

    // Protocol 12 and the shared card renderer use zero-based brace tokens.
    // Adapt the template only, before any team, player or time values are inserted.
    private static final java.util.regex.Pattern ARGUMENT =
            java.util.regex.Pattern.compile("%arg([1-9][0-9]{0,8})%");

    public String frozenTemplate(String key) {
        return ARGUMENT.matcher(tr(key))
                .replaceAll(match -> "{" + (Integer.parseInt(match.group(1)) - 1) + "}");
    }

    public String tr(String key, Object... args) {
        String raw = getRaw(key);
        if (raw == null) {
            log.warning("[BingoLang] Missing key: " + key + " in " + locale);
            return key;
        }
        return format(raw, args);
    }

    /**
     * A lang string as an Adventure {@link Component} for item names and lore. Italics are cleared
     * so the text keeps the lang string's own styling rather than the vanilla default for custom
     * items.
     */
    public Component component(String key, Object... args) {
        String template = getRaw(key);
        if (template == null) return Component.text(key);
        var replacements = new HashMap<String, Component>();
        for (int i = 0; args != null && i < args.length; i++) {
            Object value = args[i];
            Component argument =
                    value instanceof Component c
                            ? c
                            : LegacyText.legacyComponent(String.valueOf(value));
            putArgument(replacements, i, argument);
        }
        return ComponentTemplates.render(template, replacements)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Named rich arguments retain their translations, styles and literal placeholder text. */
    public Component rich(String key, Map<String, Component> arguments) {
        String raw = getRaw(key);
        return ComponentTemplates.render(raw == null ? key : raw, arguments);
    }

    public void broadcast(String key, Object... args) {
        Component text = component(key, args);
        if (!text.equals(Component.empty()))
            Bukkit.broadcast(LegacyText.legacyComponent(prefix).append(text));
    }

    /**
     * Returns a config list as colored lines, or the single value as a one-element list. Never
     * null.
     */
    public List<String> lines(String key, Object... args) {
        if (current.isList(key) || fallback.isList(key)) {
            List<String> raw =
                    current.isList(key) ? current.getStringList(key) : fallback.getStringList(key);
            List<String> out = new ArrayList<>(raw.size());
            for (String s : raw) out.add(format(s, args));
            return out;
        }
        return List.of(tr(key, args));
    }

    public static String color(String value) {
        return value == null ? "" : LegacyText.translateColorCodes(value);
    }

    static String format(String raw, Object... args) {
        var replacements = new HashMap<String, String>();
        for (int i = 0; args != null && i < args.length; i++) {
            putArgument(replacements, i, LegacyText.translateLegacy(String.valueOf(args[i])));
        }
        return MessageTemplate.render(color(raw), replacements);
    }

    private static <T> void putArgument(Map<String, T> arguments, int index, T value) {
        arguments.put("%arg" + (index + 1) + "%", value);
        // Runtime locale overrides may still use the original syntax.
        arguments.put("{" + index + "}", value);
    }

    private String getRaw(String key) {
        Object value = current.get(key);
        if (value == null) value = fallback.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private YamlConfiguration load(String locale) {
        YamlConfiguration base = loadResource("bingo/lang/" + locale + ".yml");
        BaseConfigurationFile.validateVersion(base.getInt("dont-edit-this.version", -1), 2, locale);
        File file =
                new File(
                        PluginPaths.of(plugin.getDataFolder().toPath()).bingoDir().toFile(),
                        "lang/" + locale + ".yml");
        if (file.exists()) {
            YamlConfiguration disk = YamlConfiguration.loadConfiguration(file);
            BaseConfigurationFile.validateVersion(
                    disk.getInt("dont-edit-this.version", -1),
                    base.getInt("dont-edit-this.version", -1),
                    file.getName());
            disk.setDefaults(base);
            return disk;
        }
        return base;
    }

    private void ensureBundledLangFiles() {
        File dir =
                new File(
                        PluginPaths.of(plugin.getDataFolder().toPath()).bingoDir().toFile(),
                        "lang");
        if (!dir.exists()) dir.mkdirs();
        ensureBundled("bingo/lang/zh_CN.yml", new File(dir, "zh_CN.yml"));
        ensureBundled("bingo/lang/en_US.yml", new File(dir, "en_US.yml"));
    }

    private void ensureBundled(String resourcePath, File dest) {
        if (dest.exists()) return;
        try {
            dest.getParentFile().mkdirs();
            loadResource(resourcePath).save(dest);
        } catch (IOException e) {
            log.warning("[BingoLang] Failed to write " + dest.getName() + ": " + e.getMessage());
        }
    }

    /**
     * Loads a bundled jar resource as a {@link YamlConfiguration}; empty (with a warning) on
     * failure.
     */
    private YamlConfiguration loadResource(String resourcePath) {
        YamlConfiguration yaml = new YamlConfiguration();
        try (InputStream in = plugin.getResource(resourcePath)) {
            if (in == null) return yaml;
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warning(
                    "[BingoLang] Failed to load bundled " + resourcePath + ": " + e.getMessage());
        }
        return yaml;
    }
}
