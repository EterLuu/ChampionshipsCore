package ink.ziip.championshipscore.games.dodgebolt.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.List;

@Getter
@Setter
public final class DodgeboltConfig extends BaseGameConfig {
    private final String resourceName = "dodgebolt/area.yml";
    private final String folderName = "dodgebolt/";

    public DodgeboltConfig(RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public int getLatestVersion() {
        return 4;
    }

    @ConfigOption(path = "area-pos1")
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2")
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
    private List<String> rightSpawnPoints;

    @ConfigOption(path = "left-spawn-points")
    private List<String> leftSpawnPoints;

    @Override
    protected boolean draftOption(String path) {
        return path.equals("right-arrow-spawn-point") || path.equals("left-arrow-spawn-point");
    }

    @ConfigOption(path = "right-arrow-spawn-point")
    private String rightArrowSpawnPoint;

    @ConfigOption(path = "left-arrow-spawn-point")
    private String leftArrowSpawnPoint;

    @ConfigOption(path = "spectator-spawn-point")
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
        return GameSpawnResolver.firstString(
                this, this.getRightSpawnPoints(), this.getLeftSpawnPoints());
    }
}
