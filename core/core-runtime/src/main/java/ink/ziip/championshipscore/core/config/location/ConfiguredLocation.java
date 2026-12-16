package ink.ziip.championshipscore.core.config.location;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;

/** World-independent coordinates; resolving a world is a separate runtime operation. */
public record ConfiguredLocation(
        String world, double x, double y, double z, float yaw, float pitch) {
    public ConfiguredLocation {
        if (!Double.isFinite(x)
                || !Double.isFinite(y)
                || !Double.isFinite(z)
                || !Float.isFinite(yaw)
                || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("Location coordinates and rotation must be finite");
        }
        if (world != null && world.isBlank())
            throw new IllegalArgumentException("Empty world identifier");
    }

    public static ConfiguredLocation read(Object value) {
        if (value == null) return null;

        if (value instanceof ConfigurationSection section) value = section.getValues(false);
        if (value instanceof Map<?, ?> map) {
            Object world = map.get("world");
            if (map.containsKey("world") && (!(world instanceof String name) || name.isBlank()))
                throw new IllegalArgumentException("Expected a world name");
            if (map.size() != (world == null ? 5 : 6))
                throw new IllegalArgumentException(
                        "Expected x, y, z, yaw, pitch and optional world");
            var position = VectorConfig.position(map);
            return new ConfiguredLocation(
                    (String) world,
                    position.getX(),
                    position.getY(),
                    position.getZ(),
                    rotation(map, "yaw"),
                    rotation(map, "pitch"));
        }
        throw new IllegalArgumentException("Expected location coordinates");
    }

    public org.bukkit.util.Vector toVector() {
        return new org.bukkit.util.Vector(x, y, z);
    }

    public ConfiguredLocation offset(org.bukkit.util.Vector delta) {
        return new ConfiguredLocation(
                world, x + delta.getX(), y + delta.getY(), z + delta.getZ(), yaw, pitch);
    }

    public Location resolve(Function<String, World> worlds) {
        return new Location(world == null ? null : worlds.apply(world), x, y, z, yaw, pitch);
    }

    public ConfiguredLocation requireWorld(String expected) {
        if (world == null || !world.equals(expected)) {
            throw new IllegalArgumentException(
                    "Location must belong to the configured world: " + expected);
        }
        return this;
    }

    public ConfiguredLocation withoutWorld() {
        return world == null ? this : new ConfiguredLocation(null, x, y, z, yaw, pitch);
    }

    public ConfiguredLocation acceptWorld(@Nullable String expectedWorld) {
        if (world != null && expectedWorld != null && !expectedWorld.isBlank())
            requireWorld(expectedWorld);
        return this;
    }

    private static float rotation(Map<?, ?> section, String key) {
        Object value = section.get(key);
        if (!(value instanceof Number number))
            throw new IllegalArgumentException("Location requires numeric " + key);
        return number.floatValue();
    }
}
