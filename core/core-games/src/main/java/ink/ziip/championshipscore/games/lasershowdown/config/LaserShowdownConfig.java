package ink.ziip.championshipscore.games.lasershowdown.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class LaserShowdownConfig extends FourArenaConfig {
    private final String resourceName = "lasershowdown/map.yml";
    private final String folderName = "games/lasershowdown/";

    public LaserShowdownConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.LaserShowdown;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "player-spawn-points")
    private ConfigurationSection playerSpawnPoints;

    /** Ensures newly-created maps have the section used by the prepare list steps. */
    public ConfigurationSection ensurePlayerSpawnPoints() {
        if (playerSpawnPoints == null) {
            playerSpawnPoints = configuration.createSection("player-spawn-points");
        }
        return playerSpawnPoints;
    }

    public List<ConfiguredLocation> templateSpawns() {
        return LocationConfig.readList(ensurePlayerSpawnPoints().get("area1"));
    }

    /** Generated maps derive all four lists; prebuilt maps retain their individual coordinates. */
    public List<List<Location>> arenaSpawns() {
        if (!hasCopyLayout()) {
            ConfigurationSection section = ensurePlayerSpawnPoints();
            return section.getKeys(false).stream()
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .map(
                            key ->
                                    LocationConfig.readList(section.get(key)).stream()
                                            .map(this::runtimePoint)
                                            .toList())
                    .toList();
        }
        List<List<Location>> result = new ArrayList<>();
        for (int arena = 0; arena < ARENA_COUNT; arena++) {
            Vector offset = getCopyGrid().delta(arena);
            result.add(
                    templateSpawns().stream()
                            .map(
                                    raw ->
                                            resolveRuntimeLocation(
                                                            raw.acceptWorld(runtimeWorldName()))
                                                    .add(offset))
                            .toList());
        }
        return result;
    }

    @Override
    public Vector getAreaPos1() {
        return hasCopyLayout() ? getCopyGrid().origin(0) : getArenaMin();
    }

    @Override
    public Vector getAreaPos2() {
        return hasCopyLayout()
                ? getCopyGrid().origin(3).add(getCopySize()).subtract(new Vector(1, 1, 1))
                : getArenaMax();
    }

    public void validate() {
        if (!isPrebuilt()) validateCopies();
        if (getTimer() < 1
                || getArenaMin() == null
                || getArenaMax() == null
                || !getArenaMin().isInAABB(getArenaMin(), getArenaMax()))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.LaserShowdown.validation.invalid-spawns"));
        for (int i = 1; i <= (isPrebuilt() ? ARENA_COUNT : 1); i++) {
            var points = LocationConfig.readList(ensurePlayerSpawnPoints().get("area" + i));
            if (points.isEmpty() || points.size() > 128)
                throw new IllegalArgumentException(
                        "area"
                                + i
                                + " · "
                                + MessageConfig.codeText(
                                        "studio.games.LaserShowdown.validation.invalid-spawns"));
            for (var point : points) {
                if (point == null
                        || !point.acceptWorld(runtimeWorldName())
                                .toVector()
                                .isInAABB(getArenaMin(), getArenaMax()))
                    throw new IllegalArgumentException(
                            "area"
                                    + i
                                    + " · "
                                    + MessageConfig.codeText(
                                            "studio.games.LaserShowdown.validation.spawn-outside",
                                            point));
            }
        }
    }

    public boolean contains(Location location, int arena) {
        if (!hasCopyLayout()
                || location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        Vector point = location.toVector().subtract(getCopyGrid().delta(arena));
        return point.isInAABB(getArenaMin(), getArenaMax().clone().add(new Vector(1, 1, 1)));
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstSectionLocation(this, this.getPlayerSpawnPoints());
    }

    @Override
    public FormalCapacity formalCapacity(List<Integer> selected) {
        if (playerSpawnPoints == null || selected.isEmpty())
            return FormalCapacity.players(0, "player-spawn-points");
        var keys =
                playerSpawnPoints.getKeys(false).stream()
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .toList();
        int min = Integer.MAX_VALUE;
        String path = "player-spawn-points";
        for (int index : selected) {
            String key = hasCopyLayout() ? "area1" : index < keys.size() ? keys.get(index) : null;
            if (key == null) return FormalCapacity.players(0, path);
            int count =
                    FormalCapacity.distinct(LocationConfig.readList(playerSpawnPoints.get(key)));
            if (count < min) {
                min = count;
                path = "player-spawn-points." + key;
            }
        }
        return FormalCapacity.players((long) min * selected.size(), path);
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return formalCapacity(java.util.stream.IntStream.range(0, selectedArenas).boxed().toList());
    }
}
