package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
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

    private static final Object REMOVE = new Object();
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
        if (local) remove(yaml, "world-name");
        normalizeSection(yaml);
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

    private static boolean isLocation(Map<?, ?> values) {
        return !values.containsKey("==")
                && values.get("x") instanceof Number
                && values.get("y") instanceof Number
                && values.get("z") instanceof Number;
    }

    private void normalizeSection(ConfigurationSection section) {
        var values = section.getValues(false);
        if ("Vector".equals(values.get("=="))) {
            if (inspectOnly) {
                changed = true;
                return;
            }
            var vector = VectorConfig.toMap(VectorConfig.read(values));
            for (String key : values.keySet()) section.set(key, null);
            vector.forEach(section::set);
            changed = true;
            return;
        }
        boolean location = isLocation(values);
        for (var entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            Object replacement = normalizeEntry(location, key, value);
            if (replacement != value) {
                if (!inspectOnly) {
                    if (replacement instanceof Map<?, ?> map && value instanceof Vector)
                        section.createSection(key, map);
                    else section.set(key, replacement == REMOVE ? null : replacement);
                }
                changed = true;
            }
        }
    }

    private Object normalizeEntry(boolean location, Object key, Object value) {
        if (local && location && ("world".equals(key) || "world_key".equals(key))) return REMOVE;
        if (key instanceof String name && WORLD_KEYS.contains(name)) return value;
        return normalizeValue(value);
    }

    // Collections inside YAML lists can be immutable. Only replace containers with changed entries.
    private Object normalizeValue(Object value) {
        if (value instanceof Vector v) return VectorConfig.toMap(v);
        if (local && value instanceof String text) return localString(text);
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
            if ("Vector".equals(map.get("=="))) return VectorConfig.toMap(VectorConfig.read(map));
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
