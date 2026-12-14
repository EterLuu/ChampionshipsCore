package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.location.LocationConfig;

import org.bukkit.Location;

import java.util.Map;

public interface SpectateMenuDescriptor {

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

    default Map<ChampionshipTeam, Location> spectatorTeamBases() {
        return Map.of();
    }

    static Location safeLocation(String configured) {
        try {
            Location location = LocationConfig.readLocation(configured);
            return location != null && location.getWorld() != null ? location : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
