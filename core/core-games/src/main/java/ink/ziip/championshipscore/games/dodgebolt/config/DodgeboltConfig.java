package ink.ziip.championshipscore.games.dodgebolt.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.List;

@Getter
@Setter
public final class DodgeboltConfig extends BaseGameConfig {
    private final String resourceName = "dodgebolt/map.yml";
    private final String folderName = "games/dodgebolt/";

    public DodgeboltConfig(RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.Dodgebolt;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "spectator-area-pos1")
    private Vector spectatorAreaPos1;

    @ConfigOption(path = "spectator-area-pos2")
    private Vector spectatorAreaPos2;

    @ConfigOption(path = "platform-pos1")
    private Vector platformPos1;

    @ConfigOption(path = "platform-pos2")
    private Vector platformPos2;

    @ConfigOption(path = "right-area-pos1")
    private Vector rightAreaPos1;

    @ConfigOption(path = "right-area-pos2")
    private Vector rightAreaPos2;

    @ConfigOption(path = "left-area-pos1")
    private Vector leftAreaPos1;

    @ConfigOption(path = "left-area-pos2")
    private Vector leftAreaPos2;

    @ConfigOption(path = "right-shoot-pos1")
    private Vector rightShootPos1;

    @ConfigOption(path = "right-shoot-pos2")
    private Vector rightShootPos2;

    @ConfigOption(path = "left-shoot-pos1")
    private Vector leftShootPos1;

    @ConfigOption(path = "left-shoot-pos2")
    private Vector leftShootPos2;

    @ConfigOption(path = "right-spawn-points")
    private List<ConfiguredLocation> rightSpawnPoints;

    @ConfigOption(path = "left-spawn-points")
    private List<ConfiguredLocation> leftSpawnPoints;

    @Override
    protected boolean draftOption(String path) {
        return path.equals("right-arrow-spawn-point") || path.equals("left-arrow-spawn-point");
    }

    @ConfigOption(path = "right-arrow-spawn-point")
    private ConfiguredLocation rightArrowSpawnPoint;

    @ConfigOption(path = "left-arrow-spawn-point")
    private ConfiguredLocation leftArrowSpawnPoint;

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "round-restart-delay")
    private int roundRestartDelay;

    @ConfigOption(path = "shots-per-shrink")
    private int shotsPerShrink;

    @ConfigOption(path = "max-shrink-levels")
    private int maxShrinkLevels;

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstPoint(
                this, this.getRightSpawnPoints(), this.getLeftSpawnPoints());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int left = FormalCapacity.distinct(leftSpawnPoints),
                right = FormalCapacity.distinct(rightSpawnPoints);
        return FormalCapacity.sides(
                1,
                Math.min(left, right),
                left <= right ? "left-spawn-points" : "right-spawn-points");
    }

    public List<ConfiguredLocation> uniqueSpawns(boolean right) {
        var raw = right ? rightSpawnPoints : leftSpawnPoints;
        if (raw == null) return List.of();
        var seen = new java.util.HashSet<List<Double>>();
        return raw.stream()
                .filter(p -> p != null && seen.add(List.of(p.x(), p.y(), p.z())))
                .toList();
    }
}
