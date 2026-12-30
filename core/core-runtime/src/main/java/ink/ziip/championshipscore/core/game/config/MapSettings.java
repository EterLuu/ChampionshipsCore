package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Required map values. Row readers share the document's ordered set of rejected paths. */
public final class MapSettings {
    private final @Nullable Map<?, ?> values;
    private final String prefix;
    private final Set<String> rejected;

    public MapSettings(ConfigurationSection document) {
        values = document.getValues(false);
        prefix = "";
        rejected = new LinkedHashSet<>();
    }

    private MapSettings(MapSettings parent, String key, @Nullable Map<?, ?> row) {
        values = row;
        prefix = parent.path(key);
        rejected = parent.rejected;
    }

    public List<String> rejectedKeys() {
        return List.copyOf(rejected);
    }

    private String path(String key) {
        if (prefix.isEmpty()) return key;
        return key.isEmpty() ? prefix : prefix + "." + key;
    }

    public void reject() {
        reject("");
    }

    public void reject(String key) {
        if (values == null) return;
        // Dotted reads and explicit section readers report the same first missing section.
        int dot = key.indexOf('.');
        if (dot > 0 && !key.substring(0, dot).contains("[")) {
            section(key.substring(0, dot)).reject(key.substring(dot + 1));
            return;
        }
        rejected.add(path(key));
    }

    /** Includes rejected children, but not errors in sibling sections. */
    public boolean valid() {
        if (values == null) return false;
        if (prefix.isEmpty()) return rejected.isEmpty();
        return rejected.stream()
                .noneMatch(
                        key ->
                                key.equals(prefix)
                                        || key.startsWith(prefix + ".")
                                        || key.startsWith(prefix + "["));
    }

    private Object value(String key) {
        if (key.isEmpty()) return values;
        Object current = values;
        for (String part : key.split("\\."))
            if (current instanceof Map<?, ?> map) current = map.get(part);
            else if (current instanceof ConfigurationSection section) current = section.get(part);
            else return null;
        return current;
    }

    public boolean has(String key) {
        return value(key) != null;
    }

    public <T> @Nullable T read(String key, Function<Object, T> parse) {
        if (values == null) return null;
        try {
            T result = parse.apply(value(key));
            if (result != null) return result;
        } catch (IllegalArgumentException ignored) {
            // Other fields can still be checked after a malformed value.
        }
        reject(key);
        return null;
    }

    public List<String> keys() {
        if (values == null) return List.of();
        return values.keySet().stream().map(Object::toString).toList();
    }

    public MapSettings section(String key) {
        if (values == null) return this;
        Object raw = value(key);
        if (raw instanceof ConfigurationSection child) raw = child.getValues(false);
        if (raw instanceof Map<?, ?> map) return new MapSettings(this, key, map);
        reject(key);
        return new MapSettings(this, key, null);
    }

    public @Nullable String text(String key) {
        return read(key, raw -> raw instanceof String text ? text : null);
    }

    public @Nullable Boolean flag(String key) {
        return read(key, raw -> raw instanceof Boolean flag ? flag : null);
    }

    public @Nullable Double number(String key) {
        return read(
                key,
                raw ->
                        raw instanceof Number n && Double.isFinite(n.doubleValue())
                                ? n.doubleValue()
                                : null);
    }

    public @Nullable Integer integer(String key) {
        return read(key, MapSettings::asInteger);
    }

    public @Nullable Integer integer(String key, int min, int max) {
        Integer value = integer(key);
        if (value == null || value >= min && value <= max) return value;
        reject(key);
        return null;
    }

    private static Integer asInteger(Object raw) {
        return raw instanceof Number n && n.doubleValue() == n.intValue() ? n.intValue() : null;
    }

    public List<Integer> integers(String key, int count) {
        if (!(value(key) instanceof List<?> items) || items.size() != count) {
            reject(key);
            return List.of();
        }
        var result = new ArrayList<Integer>(count);
        for (int i = 0; i < count; i++) {
            Integer n = asInteger(items.get(i));
            if (n == null) reject(key + "[" + i + "]");
            else result.add(n);
        }
        return List.copyOf(result);
    }

    public <T> List<T> distinctRows(String key, int count, Function<MapSettings, T> parse) {
        var rows = rows(key);
        if (rows.size() != count) reject(key);
        var result = new LinkedHashSet<T>();
        for (var row : rows) {
            T item = parse.apply(row);
            if (item != null && !result.add(item)) row.reject();
        }
        return List.copyOf(result);
    }

    public @Nullable ConfiguredLocation point() {
        return point("");
    }

    public @Nullable ConfiguredLocation point(String key) {
        return read(key, ConfiguredLocation::read);
    }

    public @Nullable Vector vector(String key) {
        return read(key, VectorConfig::read);
    }

    public @Nullable BlockBox box() {
        return box("");
    }

    public @Nullable BlockBox box(String key) {
        String base = key.isEmpty() ? "" : key + ".";
        var min = vector(base + "min");
        var max = vector(base + "max");
        if (min == null || max == null) return null;
        try {
            return new BlockBox(min, max);
        } catch (IllegalArgumentException inverted) {
            reject(key);
            return null;
        }
    }

    public List<MapSettings> rows(String key) {
        if (!(value(key) instanceof List<?> rows)) {
            reject(key);
            return List.of();
        }
        var result = new ArrayList<MapSettings>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            String item = key + "[" + i + "]";
            if (rows.get(i) instanceof Map<?, ?> row) result.add(new MapSettings(this, item, row));
            else reject(item);
        }
        return result;
    }
}
