package ink.ziip.championshipscore.core.game.spatial;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Remembers lobby departures in Core's player data, including proxy transfers and reconnects. */
public final class LobbyReturnLocations {
    private static final NamespacedKey LAST_LOBBY_LOCATION =
            NamespacedKey.fromString("championshipscore:last_lobby_location");

    private LobbyReturnLocations() {}

    public static void remember(
            @NotNull Player player, @Nullable Location location, @Nullable Location lobby) {
        if (lobby == null
                || lobby.getWorld() == null
                || location == null
                || !lobby.getWorld().equals(location.getWorld())
                || !TeleportPositions.grounded(location)) return;
        player.getPersistentDataContainer()
                .set(
                        LAST_LOBBY_LOCATION,
                        PersistentDataType.STRING,
                        location.getWorld().getName()
                                + ":"
                                + location.getX()
                                + ":"
                                + location.getY()
                                + ":"
                                + location.getZ()
                                + ":"
                                + location.getYaw()
                                + ":"
                                + location.getPitch());
    }

    public static @Nullable Location resolve(@NotNull Player player, @Nullable Location lobby) {
        if (lobby == null || lobby.getWorld() == null) return lobby;
        String saved =
                player.getPersistentDataContainer()
                        .get(LAST_LOBBY_LOCATION, PersistentDataType.STRING);
        if (saved != null) {
            try {
                Location location =
                        decode(saved)
                                .resolve(id -> LocationConfig.resolveWorld(player.getServer(), id));
                if (location != null
                        && lobby.getWorld().equals(location.getWorld())
                        && TeleportPositions.grounded(location)
                        && TeleportPositions.unoccupied(location, player)) return location;
            } catch (IllegalArgumentException invalid) {
                player.getPersistentDataContainer().remove(LAST_LOBBY_LOCATION);
            }
        }
        return TeleportPositions.getScatteredLobbyLocation(lobby, player);
    }

    // PDC is a separate wire format. A world name may itself contain colons.
    static ConfiguredLocation decode(String saved) {
        String[] fields = saved.split(":", -1);
        int i = fields.length - 5;
        if (i < 1 || fields[0].isBlank())
            throw new IllegalArgumentException("Invalid lobby return point");
        return new ConfiguredLocation(
                String.join(":", java.util.Arrays.copyOf(fields, i)),
                Double.parseDouble(fields[i]),
                Double.parseDouble(fields[i + 1]),
                Double.parseDouble(fields[i + 2]),
                Float.parseFloat(fields[i + 3]),
                Float.parseFloat(fields[i + 4]));
    }
}
