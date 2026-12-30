package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates v2 maps in memory. Only draft owners may persist the normalized document. */
public final class TemplateConfigNormalizer {
    private final boolean local;
    private boolean changed;

    private TemplateConfigNormalizer(GameTypeEnum game) {
        local = game != GameTypeEnum.Bingo;
    }

    public static boolean normalizeMapYaml(YamlConfiguration yaml) {
        return normalizeMapYaml(null, yaml, null);
    }

    public static boolean normalizeMapYaml(
            YamlConfiguration yaml, @Nullable Integer expectedRevision) {
        return normalizeMapYaml(null, yaml, expectedRevision);
    }

    public static boolean normalizeMapYaml(
            @Nullable GameTypeEnum game,
            YamlConfiguration yaml,
            @Nullable Integer expectedRevision) {
        var normalizer = new TemplateConfigNormalizer(game);
        normalizer.changed =
                ConfigUpgrade.upgrade(
                        yaml.get(ConfigUpgrade.VERSION),
                        2,
                        version -> yaml.set(ConfigUpgrade.VERSION, version));
        normalizer.normalizeSection(yaml, "");
        if (expectedRevision != null
                && (yaml.isConfigurationSection("prepare") || yaml.contains("prepare.revision"))
                && !Objects.equals(yaml.get("prepare.revision"), expectedRevision)) {
            yaml.set("prepare.revision", expectedRevision);
            normalizer.changed = true;
        }
        return normalizer.changed;
    }

    public static boolean normalizeBuildMartMaterialManifest(YamlConfiguration yaml) {
        var normalizer = new TemplateConfigNormalizer(GameTypeEnum.BuildMart);
        normalizer.changed =
                ConfigUpgrade.upgrade(
                        yaml.get(ConfigUpgrade.VERSION),
                        2,
                        version -> yaml.set(ConfigUpgrade.VERSION, version));
        normalizer.normalizeSection(yaml, "");
        return normalizer.changed;
    }

    private static final Set<String> LOCATION_PATHS =
            Set.of(
                    "spawns.spectator",
                    "border.center",
                    "spawns.introduction",
                    "replication.spawn",
                    "spawn",
                    "queue",
                    "seats",
                    "private-seats",
                    "delivery-slots",
                    "delivery-route",
                    "objectives",
                    "entrance",
                    "aisle",
                    "order-counter",
                    "order-board",
                    "delivery-board",
                    "start-point",
                    "left-prepare-spot",
                    "right-prepare-spot",
                    "left-chaser-button",
                    "right-chaser-button");

    private static boolean locationPath(String path) {
        return LOCATION_PATHS.contains(path)
                || path.endsWith("spawn-point")
                || path.endsWith("spawn-points")
                || path.equals("item-points")
                || path.equals("supply-points")
                || path.startsWith("player-spawn-points.area")
                || path.startsWith("base.")
                || path.endsWith(".spawn")
                || path.endsWith(".location")
                || path.endsWith("-display-point")
                || path.endsWith("-portal-point")
                || path.equals("boundary-center-point");
    }

    private static boolean blockPath(String path) {
        return path.equals("item-spawns")
                || path.equals("meteor-spawns")
                || path.equals("quicksand")
                || path.equals("elevator-base")
                || path.equals("escape-rope")
                || path.startsWith("resources.")
                || path.startsWith("workstations.")
                || path.endsWith("-team-color-blocks")
                || path.endsWith("pos1")
                || path.endsWith("pos2")
                || path.endsWith(".min")
                || path.endsWith(".max")
                || path.endsWith(".origin")
                || path.endsWith(".origins")
                || path.endsWith(".step")
                || path.endsWith(".size")
                || path.endsWith(".source-origin")
                || path.endsWith(".center") && !LOCATION_PATHS.contains(path);
    }

    private Map<String, ?> coordinates(String path, Map<?, ?> map) {
        if (blockPath(path) || !locationPath(path) && map.size() == 3)
            return VectorConfig.toMap(VectorConfig.read(map));
        var point = ConfiguredLocation.read(map);
        if (local && point.world() != null)
            throw new IllegalArgumentException("Expected local coordinates");
        return LocationConfig.toMap(point);
    }

    private static final Set<String> INVALID_FIELDS =
            Set.of("world", "world-name", "world_key", "==");

    private static void checkKey(Object key) {
        if (INVALID_FIELDS.contains(key))
            throw new IllegalArgumentException("Invalid map field: " + key);
    }

    private void normalizeSection(ConfigurationSection section, String parent) {
        for (var entry : section.getValues(false).entrySet()) {
            String key = entry.getKey();
            checkKey(key);
            Object value = entry.getValue();
            String path = parent.isEmpty() ? key : parent + "." + key;
            Object replacement = normalizeValue(path, value);
            if (replacement == value) continue;
            changed = true;
            if (replacement instanceof Map<?, ?> map) section.createSection(key, map);
            else section.set(key, replacement);
        }
    }

    private static final Pattern ROW_INDEX = Pattern.compile("\\[\\d+\\]");

    private Object normalizeValue(String path, Object value) {
        String keyPath = path.indexOf('[') < 0 ? path : ROW_INDEX.matcher(path).replaceAll("");
        if (value instanceof Number number
                && (path.equals("player-spawn-yaw") || path.equals("player-spawn-pitch"))) {
            var rounded = LocationConfig.angle(number);
            return rounded.equals(value) ? value : rounded;
        }
        if (value instanceof Vector
                || value instanceof ConfiguredLocation
                || value instanceof String && (locationPath(keyPath) || blockPath(keyPath)))
            throw new IllegalArgumentException("Expected coordinate mapping at " + path);
        if (value instanceof List<?> list) {
            ArrayList<Object> copy = null;
            for (int i = 0; i < list.size(); i++) {
                var item = list.get(i);
                var replacement = normalizeValue(path + "[" + i + "]", item);
                if (item == replacement) continue;
                if (copy == null) copy = new ArrayList<>(list);
                copy.set(i, replacement);
            }
            return copy == null ? value : copy;
        }
        Object raw =
                value instanceof ConfigurationSection section ? section.getValues(false) : value;
        if (raw instanceof Map<?, ?> map
                && (map.containsKey("x") || map.containsKey("y") || map.containsKey("z"))) {
            Map<String, ?> result;
            try {
                result = coordinates(keyPath, map);
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException(
                        "Invalid coordinates at " + path + ": " + failure.getMessage(), failure);
            }
            if (result.equals(map)
                    && new ArrayList<>(result.keySet()).equals(new ArrayList<>(map.keySet())))
                return value;
            return result;
        }
        if (value instanceof ConfigurationSection section) normalizeSection(section, path);
        else if (value instanceof Map<?, ?> map) {
            LinkedHashMap<Object, Object> copy = null;
            for (var entry : map.entrySet()) {
                Object key = entry.getKey();
                checkKey(key);
                var item = entry.getValue();
                var replacement = normalizeValue(path + "." + key, item);
                if (item == replacement) continue;
                if (copy == null) copy = new LinkedHashMap<>(map);
                copy.put(key, replacement);
            }
            if (copy != null) return copy;
        }
        return value;
    }
}
