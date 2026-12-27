package ink.ziip.championshipscore.games.frostbite.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.*;
import org.bukkit.util.Vector;

import java.util.*;

@Getter
@Setter
public final class FrostbiteConfig extends FourArenaConfig {
    private final String resourceName = "frostbite-showdown/map.yml";
    private final String folderName = "games/frostbite-showdown/";

    @ConfigOption(path = "replication.spacing", nullable = true)
    private int copySpacing = 256;

    @ConfigOption(path = "spawn-points")
    private List<ConfiguredLocation> spawnPoints = List.of();

    @ConfigOption(path = "item-points")
    private List<ConfiguredLocation> itemPoints = List.of();

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    public FrostbiteConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.FrostbiteShowdown;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @Override
    public Vector getAreaPos1() {
        return resolveRuntimeVector(hasCopyLayout() ? getCopyGrid().origin(0) : getArenaMin());
    }

    @Override
    public Vector getAreaPos2() {
        if (hasCopyLayout())
            return resolveRuntimeVector(
                    getCopyGrid().origin(3).add(getCopySize()).subtract(new Vector(1, 1, 1)));
        return getArenaMax() == null
                ? null
                : resolveRuntimeVector(getArenaMax()).add(new Vector(copySpacing, 0, copySpacing));
    }

    public Vector offset(int arena) {
        if (hasCopyLayout()) return resolveRuntimeVector(getCopyGrid().delta(arena));
        return resolveRuntimeVector(
                new Vector((arena % 2) * copySpacing, 0, (arena / 2) * copySpacing));
    }

    public Location point(ConfiguredLocation text, int arena) {
        Location location = parsePoint(text, runtimeWorldName());
        location.setWorld(Bukkit.getWorld(runtimeWorldName()));
        return location.add(offset(arena));
    }

    static Location parsePoint(Object text, String worldName) {
        ConfiguredLocation point =
                text instanceof ConfiguredLocation typed ? typed : ConfiguredLocation.read(text);
        if (point == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.FrostbiteShowdown.validation.missing-point"));
        return point.acceptWorld(worldName).resolve(identifier -> null);
    }

    public List<Location> spawns(int arena) {
        return spawnPoints.stream().map(p -> point(p, arena)).toList();
    }

    public boolean contains(Location location, int arena) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        Vector p = location.toVector().subtract(offset(arena));
        return p.isInAABB(getArenaMin(), getArenaMax());
    }

    public void validate() {
        Vector arenaMin = getArenaMin();
        Vector arenaMax = getArenaMax();
        if (!isPrebuilt()) validateCopies();
        if (getTimer() < 30 || getTimer() > 600)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.FrostbiteShowdown.validation.settings-out-of-range"));
        if (arenaMin == null
                || arenaMax == null
                || copySpacing < 64
                || copySpacing > 4096
                || arenaMin.getX() >= arenaMax.getX()
                || arenaMin.getY() >= arenaMax.getY()
                || arenaMin.getZ() >= arenaMax.getZ()
                || !hasCopyLayout()
                        && (arenaMax.getX() - arenaMin.getX() >= copySpacing
                                || arenaMax.getZ() - arenaMin.getZ() >= copySpacing))
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.FrostbiteShowdown.validation.invalid-boundaries"));
        if (spawnPoints.size() < 16
                || spawnPoints.size() > 128
                || itemPoints.isEmpty()
                || itemPoints.size() > 128)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.FrostbiteShowdown.validation.invalid-point-count"));
        for (var p :
                java.util.stream.Stream.concat(spawnPoints.stream(), itemPoints.stream())
                        .toList()) {
            var point = p.acceptWorld(runtimeWorldName());
            if (!point.toVector().isInAABB(arenaMin, arenaMax))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.FrostbiteShowdown.validation.invalid-point", p));
        }
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int players = FormalCapacity.distinct(spawnPoints) * Math.min(ARENA_COUNT, selectedArenas);
        return new FormalCapacity(16, 4, players, "spawn-points");
    }
}
