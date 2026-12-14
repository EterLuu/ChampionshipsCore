package ink.ziip.championshipscore.core.game.config;

import org.jetbrains.annotations.*;

import java.util.*;

public final class MapWorldReferences {
    private MapWorldReferences() {}

    public static void rewriteWorldReferences(
            @NotNull org.bukkit.configuration.ConfigurationSection section,
            @NotNull String oldWorldName,
            @NotNull String newWorldName) {
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            if (value instanceof org.bukkit.configuration.ConfigurationSection child) {
                rewriteWorldReferences(child, oldWorldName, newWorldName);
                continue;
            }
            Object rewritten = rewriteValue(key, value, oldWorldName, newWorldName);
            if (rewritten != value) section.set(key, rewritten);
        }
    }

    private static Object rewriteValue(
            @NotNull String key,
            @Nullable Object value,
            @NotNull String oldWorldName,
            @NotNull String newWorldName) {
        if (value instanceof String text) {
            if (("world".equals(key) || "world-name".equals(key)) && oldWorldName.equals(text))
                return newWorldName;
            if (("world_key".equals(key) || "world".equals(key))
                    && ("minecraft:" + oldWorldName).equalsIgnoreCase(text))
                return "minecraft:" + newWorldName;
            if (text.startsWith("minecraft:" + oldWorldName + ":"))
                return "minecraft:" + newWorldName + text.substring(10 + oldWorldName.length());
            return text.startsWith(oldWorldName + ":")
                    ? newWorldName + text.substring(oldWorldName.length())
                    : value;
        }
        if (value instanceof List<?> values) {
            List<Object> rewritten = new java.util.ArrayList<>(values.size());
            boolean changed = false;
            for (Object entry : values) {
                Object replacement = rewriteValue("", entry, oldWorldName, newWorldName);
                rewritten.add(replacement);
                changed |= replacement != entry;
            }
            return changed ? rewritten : value;
        }
        if (value instanceof Map<?, ?> values) {
            Map<Object, Object> rewritten = new java.util.LinkedHashMap<>();
            boolean changed = false;
            for (Map.Entry<?, ?> entry : values.entrySet()) {
                String childKey = String.valueOf(entry.getKey());
                Object replacement =
                        rewriteValue(childKey, entry.getValue(), oldWorldName, newWorldName);
                rewritten.put(entry.getKey(), replacement);
                changed |= replacement != entry.getValue();
            }
            return changed ? rewritten : value;
        }
        return value;
    }
}
