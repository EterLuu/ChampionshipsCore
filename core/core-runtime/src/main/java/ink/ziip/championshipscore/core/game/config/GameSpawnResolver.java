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
        return firstSectionLocation(null, section);
    }

    @Nullable
    public static Location firstSectionLocation(
            @Nullable BaseGameConfig config, @Nullable ConfigurationSection section) {
        if (section == null) return null;
        for (String key : section.getKeys(false)) {
            List<?> values = section.getList(key);
            Location location = firstPoint(config, values);
            if (location != null) return location;
            location = parse(config, section.get(key));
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
        return firstPoint(null, lists);
    }

    @SafeVarargs
    @Nullable
    public static Location firstString(
            @Nullable BaseGameConfig config, @Nullable List<String>... lists) {
        return firstPoint(config, lists);
    }

    @SafeVarargs
    @Nullable
    public static Location firstPoint(@Nullable List<?>... lists) {
        return firstPoint(null, lists);
    }

    /**
     * Apply a view's world and offset only to raw lists. Projected lists use the overload above.
     */
    @SafeVarargs
    @Nullable
    public static Location firstPoint(@Nullable BaseGameConfig config, @Nullable List<?>... lists) {
        if (lists == null) return null;
        for (List<?> list : lists) {
            if (list == null) continue;
            for (Object value : list) {
                Location location = parse(config, value);
                if (location != null) return location;
            }
        }
        return null;
    }

    @Nullable
    private static Location parse(@Nullable BaseGameConfig config, @Nullable Object value) {
        try {
            return config == null ? LocationConfig.readLocation(value) : config.runtimePoint(value);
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
