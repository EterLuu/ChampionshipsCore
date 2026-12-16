package ink.ziip.championshipscore.core.config.location;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The single conversion boundary between persisted coordinates and Bukkit runtime locations. */
public final class LocationConfig {
    private LocationConfig() {}

    public static Location readLocation(Object value) {
        return readLocation(value, Bukkit.getServer());
    }

    public static Location readLocation(Object value, Server server) {
        ConfiguredLocation coordinates = ConfiguredLocation.read(value);
        return coordinates == null
                ? null
                : coordinates.resolve(identifier -> resolveWorld(server, identifier));
    }

    public static World resolveWorld(Server server, String identifier) {
        identifier = normalizeWorldName(identifier);
        if (identifier == null) return null;
        if (!identifier.contains(":") || identifier.indexOf(':') != identifier.lastIndexOf(':'))
            return server.getWorld(identifier);
        NamespacedKey key = NamespacedKey.fromString(identifier);
        if (key == null) throw new IllegalArgumentException("Invalid world key: " + identifier);
        return server.getWorld(key);
    }

    public static ConfiguredLocation captureLocal(Location location) {
        return location == null
                ? null
                : new ConfiguredLocation(
                        null,
                        location.getX(),
                        location.getY(),
                        location.getZ(),
                        location.getYaw(),
                        location.getPitch());
    }

    public static String asLocalString(Location location) {
        return captureLocal(location).asLocalString();
    }

    public static void writeLocal(ConfigurationSection parent, String path, Location location) {
        writeCoordinates(parent, path, captureLocal(location));
    }

    public static String asString(Location location) {
        return capture(location, null).asString();
    }

    /** Writes a raw section, retaining its configured world if that world has not loaded yet. */
    public static void write(ConfigurationSection parent, String path, Location location) {
        ConfiguredLocation previous = ConfiguredLocation.read(parent.get(path));
        ConfiguredLocation coordinates =
                location == null
                        ? null
                        : capture(location, previous == null ? null : previous.world());
        writeCoordinates(parent, path, coordinates);
    }

    public static void writeCoordinates(
            ConfigurationSection parent, String path, ConfiguredLocation coordinates) {

        if (coordinates == null) parent.set(path, null);
        else parent.createSection(path, toMap(coordinates));
    }

    public static String normalizeWorldName(String name) {
        if (name == null || name.isBlank()) return null;
        return switch (name) {
            case "minecraft:overworld" -> "world";
            case "minecraft:the_nether" -> "world_nether";
            case "minecraft:the_end" -> "world_the_end";
            default -> name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        };
    }

    public static ConfiguredLocation lobby(Object raw) {
        var point = ConfiguredLocation.read(raw);
        return point == null || point.world() != null
                ? point
                : new ConfiguredLocation(
                        "world", point.x(), point.y(), point.z(), point.yaw(), point.pitch());
    }

    public static Number angle(Number value) {
        return VectorConfig.rounded(value, 2);
    }

    public static Map<String, Object> toMap(ConfiguredLocation point) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (point.world() != null) result.put("world", point.world());
        result.putAll(VectorConfig.toMap(point.toVector()));
        result.put("yaw", angle(point.yaw()));
        result.put("pitch", angle(point.pitch()));
        return result;
    }

    public static List<ConfiguredLocation> readList(Object raw) {
        var result = new ArrayList<ConfiguredLocation>();
        if (raw == null) return result;
        if (!(raw instanceof List<?> list))
            throw new IllegalArgumentException("Expected location list");
        for (var item : list) {
            if (item == null) throw new IllegalArgumentException("Empty location in list");
            result.add(ConfiguredLocation.read(item));
        }
        return result;
    }

    public static void writeList(
            ConfigurationSection parent, String path, List<ConfiguredLocation> points) {
        parent.set(
                path, points == null ? null : points.stream().map(LocationConfig::toMap).toList());
    }

    public static ConfiguredLocation capture(Location location, String unresolvedWorld) {
        if (location == null) return null;
        String world =
                location.getWorld() == null ? unresolvedWorld : location.getWorld().getName();
        return new ConfiguredLocation(
                world,
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch());
    }

    public static Location safeLocation(String configured) {
        return safeLocation((Object) configured);
    }

    public static Location safeLocation(Object configured) {
        try {
            Location location = LocationConfig.readLocation(configured);
            return location != null && location.getWorld() != null ? location : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
