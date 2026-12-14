package ink.ziip.championshipscore.spi.game;

import org.bukkit.Location;

import java.util.Map;

public interface SpectateMenuDescriptor<T> {

    default String spectatorDisplayName(String area, String token) {
        return area;
    }

    default Map<Integer, Location> spectatorArenaLocations() {
        return Map.of();
    }

    default Map<String, Location> namedSpectatorLocations() {
        return Map.of();
    }

    default boolean hasTeamBaseMenu() {
        return false;
    }

    default Map<T, Location> spectatorTeamBases() {
        return Map.of();
    }
}
