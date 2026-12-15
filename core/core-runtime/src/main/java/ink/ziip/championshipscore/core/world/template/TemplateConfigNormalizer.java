package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Converts legacy map documents to local coordinates without resolving a Bukkit world. */
public final class TemplateConfigNormalizer {
    private static final Set<String> WORLD_KEYS = Set.of("world", "world_key", "world-name");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_./-]+");
    private static final Pattern NUMBER = Pattern.compile("[-+]?\\d+(\\.\\d+)?([eE][-+]?\\d+)?");

    private static final Object REMOVE = new Object();
    private boolean changed;

    private TemplateConfigNormalizer() {}

    public static boolean normalizeMapYaml(YamlConfiguration yaml) {
        var normalizer = new TemplateConfigNormalizer();
        if (yaml.isSet("world-name")) {
            yaml.set("world-name", null);
            normalizer.changed = true;
        }
        normalizer.normalizeSection(yaml);
        return normalizer.changed;
    }

    public static boolean normalizeMapYaml(
            YamlConfiguration yaml, @Nullable Integer expectedRevision) {
        boolean changed = normalizeMapYaml(yaml);
        if (expectedRevision != null
                && (yaml.isConfigurationSection("prepare") || yaml.contains("prepare.revision"))
                && !Objects.equals(yaml.get("prepare.revision"), expectedRevision)) {
            yaml.set("prepare.revision", expectedRevision);
            changed = true;
        }
        return changed;
    }

    public static boolean normalizeBuildMartMaterialManifest(YamlConfiguration yaml) {
        if (!yaml.isSet("world")) return false;
        yaml.set("world", null);
        return true;
    }

    private static boolean isLocation(Map<?, ?> values) {
        return !values.containsKey("==")
                && values.get("x") instanceof Number
                && values.get("y") instanceof Number
                && values.get("z") instanceof Number;
    }

    private void normalizeSection(ConfigurationSection section) {
        var values = section.getValues(false);
        if ("Vector".equals(values.get("=="))) return;
        boolean location = isLocation(values);
        for (var entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            Object replacement = normalizeEntry(location, key, value);
            if (replacement != value) {
                section.set(key, replacement == REMOVE ? null : replacement);
                changed = true;
            }
        }
    }

    private Object normalizeEntry(boolean location, Object key, Object value) {
        if (location && ("world".equals(key) || "world_key".equals(key))) return REMOVE;
        if (key instanceof String name && WORLD_KEYS.contains(name)) return value;
        return normalizeValue(value);
    }

    // Collections inside YAML lists can be immutable. Only replace containers with changed entries.
    private Object normalizeValue(Object value) {
        if (value instanceof String text) return localString(text);
        if (value instanceof ConfigurationSection section) {
            normalizeSection(section);
        } else if (value instanceof List<?> list) {
            ArrayList<Object> copy = null;
            int index = 0;
            for (Object item : list) {
                Object replacement = normalizeValue(item);
                if (replacement != item) {
                    if (copy == null) copy = new ArrayList<>(list);
                    copy.set(index, replacement);
                }
                index++;
            }
            if (copy != null) return copy;
        } else if (value instanceof Map<?, ?> map) {
            if ("Vector".equals(map.get("=="))) return map;
            boolean location = isLocation(map);
            LinkedHashMap<Object, Object> copy = null;
            for (var entry : map.entrySet()) {
                Object key = entry.getKey();
                Object item = entry.getValue();
                Object replacement = normalizeEntry(location, key, item);
                if (replacement != item) {
                    if (copy == null) copy = new LinkedHashMap<>(map);
                    if (replacement == REMOVE) copy.remove(key);
                    else copy.put(key, replacement);
                }
            }
            if (copy != null) return copy;
        }
        return value;
    }

    private static String localString(String text) {
        String[] parts = text.split(":", -1);
        if (parts.length != 6 && parts.length != 7) return text;
        int start = parts.length - 5;
        for (int i = 0; i < start; i++) {
            if (!IDENTIFIER.matcher(parts[i]).matches() || NUMBER.matcher(parts[i]).matches())
                return text;
        }
        try {
            // Reuse the finite double/float checks, but retain the author's numeric spelling.
            ConfiguredLocation.read(text);
            return String.join(":", java.util.Arrays.copyOfRange(parts, start, parts.length));
        } catch (IllegalArgumentException ignored) {
            return text;
        }
    }
}
