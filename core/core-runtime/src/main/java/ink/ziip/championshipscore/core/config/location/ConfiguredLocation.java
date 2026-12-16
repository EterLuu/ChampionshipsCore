package ink.ziip.championshipscore.core.config.location;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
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
        world = LocationConfig.normalizeWorldName(world);
    }

    public static ConfiguredLocation read(Object value) {
        if (value == null) return null;

        if (value instanceof ConfiguredLocation point) return point;
        if (value instanceof ConfigurationSection section) value = section.getValues(false);
        if (value instanceof Map<?, ?> map) {
            if (map.containsKey("=="))
                throw new IllegalArgumentException("Unexpected Bukkit marker");
            var position = VectorConfig.read(map);
            Object world = map.get("world");
            if (world == null) world = map.get("world_key");
            return new ConfiguredLocation(
                    world == null ? null : world.toString(),
                    position.getX(),
                    position.getY(),
                    position.getZ(),
                    rotation(map, "yaw"),
                    rotation(map, "pitch"));
        }
        if (value instanceof String text) {
            String[] parts = text.split(":", -1);
            int end = parts.length;
            if (end < 3) throw new IllegalArgumentException("Missing coordinates");
            // Count from the right. A numeric fourth field alone is an incomplete rotation.
            int count = 0;
            while (count < Math.min(5, end)) {
                try {
                    Double.parseDouble(parts[end - 1 - count]);
                } catch (NumberFormatException prefix) {
                    break;
                }
                count++;
            }
            if (count != 3 && count != 5)
                throw new IllegalArgumentException("Expected three or five coordinates");
            int start = end - count;
            for (int i = 0; i < start; i++)
                if (parts[i].isBlank())
                    throw new IllegalArgumentException("Empty world identifier");
            String world = start == 0 ? null : String.join(":", Arrays.copyOf(parts, start));
            return new ConfiguredLocation(
                    world,
                    Double.parseDouble(parts[start]),
                    Double.parseDouble(parts[start + 1]),
                    Double.parseDouble(parts[start + 2]),
                    count == 5 ? Float.parseFloat(parts[end - 2]) : 0,
                    count == 5 ? Float.parseFloat(parts[end - 1]) : 0);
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
        if (world == null || !world.equals(LocationConfig.normalizeWorldName(expected))) {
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

    public String asLocalString() {
        return x + ":" + y + ":" + z + ":" + yaw + ":" + pitch;
    }

    public String asCoordinateString() {
        return world == null ? asLocalString() : asString();
    }

    public String asString() {
        if (world == null)
            throw new IllegalStateException(
                    "Location requires a world to write a coordinate string");
        return world + ":" + asLocalString();
    }

    private static float rotation(Map<?, ?> section, String key) {
        Object value = section.get(key);
        if (value == null) return 0F;
        if (!(value instanceof Number number))
            throw new IllegalArgumentException("Location requires numeric " + key);
        return number.floatValue();
    }
}
