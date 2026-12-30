package ink.ziip.championshipscore.games.frostbiteconquest.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

@Getter
public final class ConquestConfig extends BaseGameConfig {
    public static final int SPAWN_COUNT = 16;
    public static final int GATE_HEIGHT = 3;

    private final String resourceName = "frostbite-conquest/map.yml";
    private final String folderName = "games/frostbite-conquest/";

    @Setter
    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @Setter
    @ConfigOption(path = "spawn-points")
    private List<ConfiguredLocation> spawnPoints = List.of();

    @Setter
    @ConfigOption(path = "objectives")
    private List<ConfiguredLocation> objectives = List.of();

    @Setter
    @ConfigOption(path = "supply-points")
    private List<ConfiguredLocation> supplyPoints = List.of();

    @Setter
    @ConfigOption(path = "item-points")
    private List<ConfiguredLocation> tacticalSupplyPoints = List.of();

    private BlockBox bounds;
    private Double waterY;
    private List<BlockBox> bridges;
    private List<BlockBox> gangways;

    public ConquestConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    protected void readSettings(MapSettings settings) {
        if (spectatorSpawnPoint == null) settings.reject("spawns.spectator");
        if (spawnPoints.size() != SPAWN_COUNT || !distinct(spawnPoints))
            settings.reject("spawn-points");
        if (objectives.size() != ConquestRound.SITE_COUNT || !distinct(objectives))
            settings.reject("objectives");
        if (!distinct(supplyPoints)) settings.reject("supply-points");
        if (!distinct(tacticalSupplyPoints)) settings.reject("item-points");

        bounds = settings.box("bounds");
        waterY = settings.number("works.water-y");
        if (waterY != null
                && bounds != null
                && (waterY < bounds.min().getY() || waterY > bounds.max().getY()))
            settings.reject("works.water-y");
        var spans = new ArrayList<BlockBox>();
        bridges = spans(settings, "works.bridges", 4, spans);
        gangways = spans(settings, "works.gangways", 8, spans);
        if (waterY != null && spans.stream().anyMatch(span -> span.min().getY() <= waterY))
            settings.reject("works.water-y");
    }

    private static boolean distinct(List<ConfiguredLocation> points) {
        return !points.isEmpty() && FormalCapacity.distinct(points) == points.size();
    }

    private List<BlockBox> spans(MapSettings settings, String key, int count, List<BlockBox> seen) {
        var rows = settings.rows(key);
        if (rows.size() != count) settings.reject(key);
        var result = new ArrayList<BlockBox>();
        for (var row : rows) {
            var span = row.box();
            if (span == null) continue;
            if (span.size().getY() != 1
                    || !BlockBox.integral(span.min())
                    || !BlockBox.integral(span.max())
                    || bounds != null
                            && (!bounds.contains(span)
                                    || span.max().getY() + GATE_HEIGHT > bounds.max().getY())
                    || !seen.isEmpty() && span.min().getY() != seen.getFirst().min().getY()
                    || seen.stream().anyMatch(span::overlaps)) row.reject();
            seen.add(span);
            result.add(span);
        }
        return List.copyOf(result);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.FrostbiteConquest;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    public BlockBox getBounds() {
        return bounds == null ? null : resolveRuntimeBox(bounds);
    }

    @Override
    public Vector getAreaPos1() {
        return bounds == null ? null : resolveRuntimeVector(bounds.min());
    }

    @Override
    public Vector getAreaPos2() {
        return bounds == null ? null : resolveRuntimeVector(bounds.max());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int teams = Math.min(SPAWN_COUNT, FormalCapacity.distinct(spawnPoints));
        return new FormalCapacity(teams, 4, teams * 4, "spawn-points");
    }
}
