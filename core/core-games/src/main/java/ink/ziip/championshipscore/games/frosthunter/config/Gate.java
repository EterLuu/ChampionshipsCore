package ink.ziip.championshipscore.games.frosthunter.config;

import ink.ziip.championshipscore.core.config.location.VectorConfig;

import org.bukkit.util.Vector;

import java.util.LinkedHashMap;
import java.util.Map;

/** Inclusive block cuboid, kept local in the template. */
public record Gate(Vector min, Vector max) {
    public Gate {
        if (!block(min) || !block(max) || !min.isInAABB(min, max))
            throw new IllegalArgumentException("gates.min/max");
        min = min.clone();
        max = max.clone();
    }

    private static boolean block(Vector v) {
        return v != null
                && v.getX() == v.getBlockX()
                && v.getY() == v.getBlockY()
                && v.getZ() == v.getBlockZ();
    }

    @Override
    public Vector min() {
        return min.clone();
    }

    @Override
    public Vector max() {
        return max.clone();
    }

    double volume() {
        return (max.getX() - min.getX() + 1)
                * (max.getY() - min.getY() + 1)
                * (max.getZ() - min.getZ() + 1);
    }

    static Gate read(Object raw) {
        if (!(raw instanceof Map<?, ?> row)) throw new IllegalArgumentException("gates");
        return new Gate(VectorConfig.read(row.get("min")), VectorConfig.read(row.get("max")));
    }

    Map<String, Object> write() {
        var row = new LinkedHashMap<String, Object>();
        row.put("min", VectorConfig.toMap(min));
        row.put("max", VectorConfig.toMap(max));
        return row;
    }
}
