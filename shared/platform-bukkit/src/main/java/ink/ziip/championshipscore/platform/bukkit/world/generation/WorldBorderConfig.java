package ink.ziip.championshipscore.platform.bukkit.world.generation;

import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/** Shared Core catalog and Worker slot schema, in command argument order. */
public final class WorldBorderConfig {
    private WorldBorderConfig() {}

    public static final List<String> KEYS =
            List.of(
                    "overworld.border",
                    "nether.border",
                    "end.border",
                    "overworld.pregen-radius",
                    "nether.pregen-radius",
                    "end.pregen-radius");

    public static WorldBorderSpec read(ConfigurationSection world) {
        if (world == null) throw new IllegalArgumentException("Missing world section");
        int[] values = new int[KEYS.size()];
        for (int i = 0; i < values.length; i++) {
            String path = KEYS.get(i);
            if (!(world.get(path) instanceof Integer n))
                throw new IllegalArgumentException(
                        "Expected integer at " + world.getCurrentPath() + "." + path);
            values[i] = n;
        }
        return new WorldBorderSpec(
                values[0], values[1], values[2], values[3], values[4], values[5]);
    }

    public static List<Integer> values(WorldBorderSpec spec) {
        return List.of(
                spec.overworldDiameter(),
                spec.netherDiameter(),
                spec.endDiameter(),
                spec.overworldRadius(),
                spec.netherRadius(),
                spec.endRadius());
    }
}
