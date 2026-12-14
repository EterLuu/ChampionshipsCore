package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.config.location.LocationConfig;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Resolves the first configured player-facing game spawn for admin/editing teleports. */
public final class GameSpawnResolver {
    private GameSpawnResolver() {}

    @Nullable
    public static Location resolve(@NotNull BaseGameConfig config) {
        Location location = config.configuredPlayerSpawn();
        Location fallback = location != null ? location : spectator(config);
        if (fallback != null
                && (config.getActiveRuntimeWorldName() != null || fallback.getWorld() == null)) {
            World world = world(config);
            if (world != null) fallback.setWorld(world);
        }
        return fallback;
    }

    @Nullable
    public static Location firstSectionLocation(@Nullable ConfigurationSection section) {
        if (section == null) return null;
        for (String key : section.getKeys(false)) {
            List<String> values = section.getStringList(key);
            Location location = firstString(values);
            if (location != null) return location;
            String value = section.getString(key);
            location = parse(value);
            if (location != null) return location;
        }
        return null;
    }

    @SafeVarargs
    @Nullable
    public static Location first(@Nullable Location... locations) {
        if (locations == null) return null;
        for (Location location : locations) if (location != null) return location;
        return null;
    }

    @SafeVarargs
    @Nullable
    public static Location firstString(@Nullable List<String>... lists) {
        if (lists == null) return null;
        for (List<String> list : lists) {
            if (list == null) continue;
            for (String value : list) {
                Location location = parse(value);
                if (location != null) return location;
            }
        }
        return null;
    }

    @Nullable
    private static Location parse(@Nullable String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocationConfig.readLocation(value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Nullable
    public static World world(@NotNull BaseGameConfig config) {
        String name = config.runtimeWorldName();
        return name == null || name.isBlank() ? null : Bukkit.getWorld(name);
    }

    @Nullable
    private static Location spectator(@NotNull BaseGameConfig config) {
        return config.getSpectatorSpawnPoint();
    }
}
