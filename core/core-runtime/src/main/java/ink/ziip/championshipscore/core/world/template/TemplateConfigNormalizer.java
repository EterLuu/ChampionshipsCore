package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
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

/** Converts legacy map documents to local coordinates without resolving a Bukkit world. */
public final class TemplateConfigNormalizer {
    private static final Set<String> WORLD_KEYS = Set.of("world", "world_key", "world-name");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_./-]+");
    private static final Pattern NUMBER = Pattern.compile("[-+]?\\d+(\\.\\d+)?([eE][-+]?\\d+)?");

    private boolean changed;

    private final boolean local;
    private boolean inspectOnly;

    /**
     * Detect old documents using the same game-specific rules as conversion, without changing them.
     */
    public static boolean hasLegacyMapSchema(GameTypeEnum game, YamlConfiguration yaml) {
        var probe = new TemplateConfigNormalizer(game);
        probe.inspectOnly = true;
        probe.normalize(game, yaml);
        return probe.changed;
    }

    private void normalize(GameTypeEnum game, YamlConfiguration yaml) {
        // A world binding by itself is insufficient evidence to downgrade a version header.
        if (game != null
                && yaml.getInt("dont-edit-this.version") > 1
                && yaml.isSet("world-name")
                && yaml.getKeys(false).stream()
                        .allMatch(key -> key.equals("world-name") || key.equals("dont-edit-this")))
            return;
        remove(yaml, "world-name");
        normalizeSection(yaml, "");
        if (game != null) upgrade(game, yaml);
    }

    private TemplateConfigNormalizer(GameTypeEnum game) {
        local = game != GameTypeEnum.Bingo;
    }

    public static int legacyMaxVersion(GameTypeEnum game) {
        if (game == null) return 1;
        return switch (game) {
            case FrostbiteConquest -> 1;
            case FrostbiteFrenzy, SulfurSoccer -> 2;
            case LaserShowdown, ParkourWarrior -> 3;
            case DragonEggCarnival, Dodgebolt, HotyCodyDusky, TGTTOS -> 4;
            case Bingo, LaserBox -> 5;
            case SkyWars, SkyBlockle, TNTRun -> 6;
            case BattleBox, ParkourTag -> 8;
            case CraftingFeast -> 15;
            case BuildMart -> 17;
            case AceRace -> 18;
            case IAmNotARobot -> 20;
            case RiptideRush -> 28;
        };
    }

    public static boolean normalizeMapYaml(YamlConfiguration yaml) {
        return normalizeMapYaml(null, yaml, null);
    }

    public static boolean normalizeMapYaml(
            YamlConfiguration yaml, @Nullable Integer expectedRevision) {
        return normalizeMapYaml(null, yaml, expectedRevision);
    }

    /**
     * Never repair a missing or invalid header. Only actual schema changes identify old versions.
     */
    public static boolean normalizeMapYaml(
            @Nullable GameTypeEnum game,
            YamlConfiguration yaml,
            @Nullable Integer expectedRevision) {
        Object header = yaml.get("dont-edit-this.version");
        if (game != null
                && header != null
                && (!(header instanceof Integer version)
                        || version < 1
                        || version > legacyMaxVersion(game))) return false;
        var normalizer = new TemplateConfigNormalizer(game);
        normalizer.normalize(game, yaml);
        if (game != null && normalizer.changed && header instanceof Integer)
            yaml.set("dont-edit-this.version", 1);
        if (expectedRevision != null
                && (yaml.isConfigurationSection("prepare") || yaml.contains("prepare.revision"))
                && !Objects.equals(yaml.get("prepare.revision"), expectedRevision)) {
            yaml.set("prepare.revision", expectedRevision);
            normalizer.changed = true;
        }
        return normalizer.changed;
    }

    private void remove(ConfigurationSection yaml, String... paths) {
        for (String path : paths) {
            if (!yaml.isSet(path)) continue;
            if (!inspectOnly) yaml.set(path, null);
            changed = true;
        }
    }

    private void move(ConfigurationSection yaml, String from, String to) {
        if (!yaml.isSet(from)) return;
        if (!inspectOnly && !yaml.isSet(to)) {
            Object value = yaml.get(from);
            if (value instanceof ConfigurationSection section)
                yaml.createSection(to, section.getValues(false));
            else yaml.set(to, value);
        }
        remove(yaml, from);
    }

    private void upgrade(GameTypeEnum game, YamlConfiguration yaml) {
        if (game == GameTypeEnum.Bingo)
            remove(
                    yaml,
                    "area-pos1",
                    "area-pos2",
                    "prepare-time",
                    "card-width",
                    "points-per-rank",
                    "line-bonus",
                    "line-bonus-major-count",
                    "line-bonus-minor");
        else if (game != GameTypeEnum.RiptideRush
                && game != GameTypeEnum.IAmNotARobot
                && game != GameTypeEnum.CraftingFeast) {
            move(yaml, "arena-min", "bounds.min");
            move(yaml, "arena-max", "bounds.max");
            move(yaml, "area-pos1", "bounds.min");
            move(yaml, "area-pos2", "bounds.max");
            move(yaml, "hub-pos1", "bounds.min");
            move(yaml, "hub-pos2", "bounds.max");
        }
        move(yaml, "spectator-spawn-point", "spawns.spectator");
        move(yaml, "spectator-spawn", "spawns.spectator");
        move(yaml, "introduction-spawn-point", "spawns.introduction");
        move(yaml, "introduction-game-mode", "spawns.introduction-game-mode");
        if (game != GameTypeEnum.TGTTOS) remove(yaml, "countdown-block-disappearance");
        var layout = yaml.getConfigurationSection("copy-layout");
        if (layout != null) {
            for (String key : layout.getKeys(false)) {
                String target =
                        switch (key) {
                            case "generated-origin" -> "origin";
                            case "base-size" -> "size";
                            default -> key;
                        };
                move(yaml, "copy-layout." + key, "replication." + target);
            }
            remove(yaml, "copy-layout");
        }
        for (String key : List.of("origin", "step", "size", "spawn", "spacing", "bounds", "count"))
            move(yaml, "copy-" + key, "replication." + key);
        switch (game) {
            case AceRace -> remove(yaml, "points");
            case ParkourWarrior -> remove(yaml, "sudden-death", "points", "final-points");
            case SkyWars, SkyBlockle -> remove(yaml, "scoring");
            case LaserBox -> remove(yaml, "potion-spawn-points", "shield-hits", "scoring");
            case FrostbiteFrenzy ->
                    remove(
                            yaml,
                            "freeze-seconds",
                            "heat-seconds",
                            "item-respawn-seconds",
                            "points-per-kill",
                            "rank-points-per-player");
            case LaserShowdown -> {
                if (yaml.getBoolean("replication.generated"))
                    remove(
                            yaml,
                            "player-spawn-points.area2",
                            "player-spawn-points.area3",
                            "player-spawn-points.area4");
            }
            case BuildMart -> {
                move(yaml, "base-count", "replication.count");
                remove(yaml, "prepare-time");
            }
            case HotyCodyDusky, TNTRun -> {
                move(yaml, "copies", "replication.count");
                if (game == GameTypeEnum.HotyCodyDusky) remove(yaml, "scenery-template");
            }
            case CraftingFeast -> move(yaml, "restaurants", "replication.count");
            case IAmNotARobot -> move(yaml, "lanes", "replication.count");
            case TGTTOS -> {
                for (String kind : List.of("player", "chicken")) {
                    String area = kind + "-spawn-area";
                    if (yaml.isSet(area)
                            || (yaml.isSet(area + "-pos1") && yaml.isSet(area + "-pos2")))
                        remove(yaml, "legacy-" + kind + "-spawn-points");
                }
            }
            default -> {}
        }
    }

    public static boolean normalizeBuildMartMaterialManifest(YamlConfiguration yaml) {
        if (!yaml.isSet("world")) return false;
        yaml.set("world", null);
        return true;
    }

    private static final Set<String> LOCATION_PATHS =
            Set.of(
                    "spawns.spectator",
                    "spawns.introduction",
                    "spectator-spawn",
                    "replication.spawn",
                    "copy-spawn",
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
                    "finish-point",
                    "left-prepare-spot",
                    "right-prepare-spot",
                    "left-chaser-button",
                    "right-chaser-button");

    static boolean locationPath(String path) {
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

    static boolean blockPath(String path) {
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
                || path.endsWith(".center");
    }

    // The coordinate shape is shared by standalone sections and ordinary maps inside lists.
    static boolean coordinateMap(Map<?, ?> map) {
        return map.get("x") instanceof Number
                && map.get("y") instanceof Number
                && map.get("z") instanceof Number
                && map.keySet().stream()
                        .allMatch(
                                k -> AXES.contains(k) || WORLD_KEYS.contains(k) || "==".equals(k));
    }

    private static final Set<String> AXES = Set.of("x", "y", "z", "yaw", "pitch");

    static boolean oriented(String path, Object raw) {
        if (blockPath(path)) return false;
        if (locationPath(path)) return true;
        if (raw instanceof Map<?, ?> map)
            return map.containsKey("yaw")
                    || map.containsKey("pitch")
                    || map.containsKey("world")
                    || map.containsKey("world_key");
        if (raw instanceof String text)
            return ConfiguredLocation.read(text).world() != null || text.split(":", -1).length == 5;
        return raw instanceof ConfiguredLocation;
    }

    static boolean coordinateString(String path, String text) {
        if (path.equals("shrink-time") || path.equals("permanent-effects")) return false;
        if (locationPath(path) || blockPath(path)) {
            if (!text.contains(":") && !(blockPath(path) && text.contains(","))) return false;
            try {
                VectorConfig.read(text);
                return true;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
        String[] parts = text.split(":", -1);
        if (parts.length < 3) return false;
        int start = parts.length;
        while (start > 0 && NUMBER.matcher(parts[start - 1]).matches()) start--;
        if (parts.length - start != 5 && parts.length - start != 3) return false;
        for (int i = 0; i < start; i++) if (!IDENTIFIER.matcher(parts[i]).matches()) return false;
        try {
            ConfiguredLocation.read(text);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private Map<String, ?> coordinates(String path, Object raw) {
        if (!oriented(path, raw)
                || (raw instanceof Map<?, ?> map && "Vector".equals(map.get("=="))))
            return VectorConfig.toMap(VectorConfig.read(raw));
        var point = ConfiguredLocation.read(raw);
        return LocationConfig.toMap(local ? point.withoutWorld() : point);
    }

    static boolean normalizeCoordinates(YamlConfiguration yaml, GameTypeEnum game) {
        var normalizer = new TemplateConfigNormalizer(game);
        normalizer.normalizeSection(yaml, "");
        return normalizer.changed;
    }

    private void normalizeSection(ConfigurationSection section, String parent) {
        for (var entry : section.getValues(false).entrySet()) {
            String key = entry.getKey();
            if (WORLD_KEYS.contains(key)) continue;
            Object value = entry.getValue();
            String path = parent.isEmpty() ? key : parent + "." + key;
            Object replacement = normalizeValue(path, value);
            if (replacement == value) continue;
            changed = true;
            if (!inspectOnly) {
                if (replacement instanceof Map<?, ?> map) section.createSection(key, map);
                else section.set(key, replacement);
            }
        }
    }

    private Object normalizeValue(String path, Object value) {
        if (value instanceof Number number
                && (path.equals("player-spawn-yaw") || path.equals("player-spawn-pitch"))) {
            var rounded = LocationConfig.angle(number);
            return rounded.equals(value) ? value : rounded;
        }
        if (value instanceof Vector
                || value instanceof ConfiguredLocation
                || value instanceof String text && coordinateString(path, text))
            return coordinates(path, value);
        if (value instanceof List<?> list) {
            ArrayList<Object> copy = null;
            for (int i = 0; i < list.size(); i++) {
                var item = list.get(i);
                var replacement = normalizeValue(path, item);
                if (item == replacement) continue;
                if (copy == null) copy = new ArrayList<>(list);
                copy.set(i, replacement);
            }
            return copy == null ? value : copy;
        }
        Object raw =
                value instanceof ConfigurationSection section ? section.getValues(false) : value;
        if (raw instanceof Map<?, ?> map && coordinateMap(map)) {
            var result = coordinates(path, map);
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
                if (WORLD_KEYS.contains(key)) continue;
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
