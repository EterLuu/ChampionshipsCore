package ink.ziip.championshipscore.games.parkourwarrior.config;

import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.*;
import ink.ziip.championshipscore.games.parkourwarrior.model.CCSelection;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckPointTypeEnum;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWFinalCheckPointTypeEnum;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.*;

/** The editor and each running copy use identical, stable ordering for missing and tied orders. */
public final class ParkourCourseLoader {
    private ParkourCourseLoader() {}

    public static List<String> orderedKeys(ConfigurationSection root) {
        var order = new LinkedHashMap<String, Integer>();
        for (String key : root.getKeys(false)) {
            var row = root.getConfigurationSection(key);
            if (row != null) order.put(key, row.getInt("order", order.size() + 1));
        }
        var keys = new ArrayList<>(order.keySet());
        keys.sort(Comparator.comparingInt(order::get));
        return keys;
    }

    /**
     * A run retains a snapshot. Editing the shared configuration cannot mutate an active course.
     */
    public static List<PKWCheckpoint> load(ParkourWarriorConfig config) {
        var root = config.getCheckpoints();
        var spectator = config.getSpectatorSpawnPoint();
        if (root == null || spectator == null) return List.of();
        World world = spectator.getWorld();
        List<PKWCheckpoint> checkpoints = new ArrayList<>();
        for (String name : orderedKeys(root)) {
            ConfigurationSection row = root.getConfigurationSection(name);
            var parts = row.getConfigurationSection("sub-checkpoints");
            if (parts == null)
                throw new IllegalArgumentException(
                        "Missing " + row.getCurrentPath() + ".sub-checkpoints");
            List<CCSelection> sections = new ArrayList<>();
            for (String part : parts.getKeys(false)) sections.add(selection(parts, part, world));
            checkpoints.add(
                    new PKWCheckpoint(
                            row.getString("name", name),
                            name,
                            value(row, "type", PKWCheckPointTypeEnum.class, null),
                            List.copyOf(sections),
                            selection(row, "enter", world),
                            config.runtimePoint(row.getConfigurationSection("spawn")),
                            value(
                                    row,
                                    "final-check-point-type",
                                    PKWFinalCheckPointTypeEnum.class,
                                    PKWFinalCheckPointTypeEnum.none)));
        }
        return List.copyOf(checkpoints);
    }

    private static <T extends Enum<T>> T value(
            ConfigurationSection row, String key, Class<T> type, T fallback) {
        String raw = row.getString(key);
        if (raw == null && fallback != null) return fallback;
        if (raw != null) {
            for (T option : type.getEnumConstants()) if (option.name().equals(raw)) return option;
        }
        throw new IllegalArgumentException(
                "Invalid " + row.getCurrentPath() + "." + key + ": " + raw);
    }

    private static CCSelection selection(ConfigurationSection parent, String key, World world) {
        var min = VectorConfig.read(parent.get(key + ".pos1"));
        var max = VectorConfig.read(parent.get(key + ".pos2"));
        if (min == null || max == null)
            throw new IllegalArgumentException(
                    "Missing bounds at " + parent.getCurrentPath() + "." + key);
        return new CCSelection(min.clone(), max.clone(), world);
    }
}
