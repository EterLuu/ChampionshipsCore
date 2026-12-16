package ink.ziip.championshipscore.core.config.location;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain coordinates on disk, including when reading old Bukkit serialized vectors. */
public final class VectorConfig {
    private VectorConfig() {}

    public static Vector read(Object raw) {
        if (raw == null) return null;
        if (raw instanceof ConfiguredLocation point) return point.toVector();
        if (raw instanceof Vector vector) {
            finite(vector.getX());
            finite(vector.getY());
            finite(vector.getZ());
            return vector.clone();
        }
        if (raw instanceof ConfigurationSection section) raw = section.getValues(false);
        if (raw instanceof Map<?, ?> map)
            return new Vector(finite(map.get("x")), finite(map.get("y")), finite(map.get("z")));
        if (raw instanceof String text) {
            String[] parts = text.split(text.contains(":") ? ":" : ",", -1);
            if (parts.length > 3 && text.contains(":"))
                return ConfiguredLocation.read(text).toVector();
            if (parts.length == 3)
                return new Vector(
                        finite(Double.parseDouble(parts[0])),
                        finite(Double.parseDouble(parts[1])),
                        finite(Double.parseDouble(parts[2])));
        }
        throw new IllegalArgumentException("Expected three vector coordinates");
    }

    private static double finite(Object value) {
        if (value instanceof Number number && Double.isFinite(number.doubleValue()))
            return number.doubleValue();
        throw new IllegalArgumentException("Expected a finite vector coordinate");
    }

    // Paper emits BigDecimal as a plain numeric scalar. Double.toString uses exponents at 0.0001.
    static Number rounded(Number value, int scale) {
        finite(value);
        BigDecimal decimal =
                new BigDecimal(value.toString())
                        .setScale(scale, RoundingMode.HALF_UP)
                        .stripTrailingZeros();
        if (decimal.scale() > 0) {
            double d = decimal.doubleValue();
            if (Math.abs(d) >= 0.001 && Math.abs(d) < 10000000) return d;
            return decimal;
        }
        if (decimal.compareTo(BigDecimal.valueOf(Integer.MIN_VALUE)) >= 0
                && decimal.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0)
            return decimal.intValueExact();
        var integer = decimal.toBigIntegerExact();
        if (integer.bitLength() < 64) return integer.longValue();
        return integer;
    }

    private static Number coordinate(double value) {
        return rounded(value, 4);
    }

    public static LinkedHashMap<String, Number> toMap(Vector vector) {
        var result = new LinkedHashMap<String, Number>();
        result.put("x", coordinate(vector.getX()));
        result.put("y", coordinate(vector.getY()));
        result.put("z", coordinate(vector.getZ()));
        return result;
    }

    public static void write(ConfigurationSection section, String path, Vector vector) {
        section.set(path, vector == null ? null : toMap(vector));
    }

    public static void writeList(ConfigurationSection section, String path, List<Vector> vectors) {
        section.set(
                path, vectors == null ? null : vectors.stream().map(VectorConfig::toMap).toList());
    }
}
