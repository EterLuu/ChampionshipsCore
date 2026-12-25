package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Owns the fixed LaserBox rule-lesson copy of the four Laser Showdown sub-arenas.
 *
 * <p>The blocks are copied into the LaserBox world at the fixed origin below. The Laser Showdown
 * YAML is used only as the source of the authored spawn coordinates; no player is sent to, or made
 * dependent on, the Laser Showdown world at runtime.
 */
public final class LaserBoxIntroductionSession implements AutoCloseable {
    private static final int REQUIRED_LANES = 4;

    private static final int SOURCE_MIN_X = -214;
    private static final int SOURCE_MIN_Y = -37;
    private static final int SOURCE_MIN_Z = -268;

    /** Minimum block of the copied lesson area in the LaserBox world. */
    private static final int LOCAL_MIN_X = 4096;

    private static final int LOCAL_MIN_Y = -37;
    private static final int LOCAL_MIN_Z = -268;
    private static final int SOURCE_TO_LOCAL_X = LOCAL_MIN_X - SOURCE_MIN_X;
    private static final int SOURCE_TO_LOCAL_Y = LOCAL_MIN_Y - SOURCE_MIN_Y;
    private static final int SOURCE_TO_LOCAL_Z = LOCAL_MIN_Z - SOURCE_MIN_Z;
    private static final double SPAWN_OCCUPANCY_RADIUS_SQUARED = 16.0D;
    private static final double LANE_HORIZONTAL_MARGIN = 8.0D;
    private static final double LANE_VERTICAL_MARGIN_BELOW = 8.0D;
    private static final double LANE_VERTICAL_MARGIN_ABOVE = 20.0D;

    private record Lane(List<Location> spawns, BoundingBox bounds) {}

    private final RuntimePlugin plugin;
    private List<Lane> lanes = List.of();
    private Location spectatorSpawn;

    private record Admission(
            LaserBoxSession session, EventScope events, LaserBoxIntroductionRun run) {}

    private final Map<ArenaSlot<LaserBoxConfig>, Admission> admissions = new LinkedHashMap<>();
    private boolean closed;
    private final int[] spawnCursors = new int[REQUIRED_LANES];

    public LaserBoxIntroductionSession(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    /** Loads the first Laser Showdown map that has the four authored sub-arena spawn groups. */
    private final java.util.Map<String, YamlConfiguration> definitions =
            new java.util.LinkedHashMap<>();

    public void readDefinitions() {
        var manager = plugin.getGameManager().getAreaManager(GameTypeEnum.LaserShowdown);
        // Read the authored Laser Showdown coordinates as data only. This keeps the introduction
        // available even when Laser Showdown is disabled, without loading or registering its world.
        var store = plugin.getWorldManager().templates();
        var game = GameTypeEnum.LaserShowdown;
        try {
            for (String mapName : store.listMaps(game)) {
                var existing = manager == null ? null : manager.getMapConfig(mapName);
                if (existing != null) definitions.put(mapName, existing.getConfiguration());
                else {
                    var definition =
                            YamlConfiguration.loadConfiguration(
                                    store.activeConfigFile(new MapTemplateId(game, mapName))
                                            .toFile());
                    TemplateConfigNormalizer.normalizeMapYaml(game, definition, null);
                    definitions.put(mapName, definition);
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public LaserBoxIntroductionSession forWorld() {
        var arena = new LaserBoxIntroductionSession(plugin);
        arena.definitions.putAll(definitions);
        return arena;
    }

    public void bind(World localWorld) {
        if (boundTo(localWorld)) return;
        for (var entry : definitions.entrySet())
            if (useConfig(entry.getKey(), entry.getValue(), localWorld)) return;
        lanes = List.of();
        spectatorSpawn = null;
        plugin.getLogger()
                .warning(
                        LogText.formatModuleLog(
                                "LaserBox",
                                MessageConfig.logText("logs.games.LaserBox.introduction.tag"),
                                MessageConfig.logText(
                                        "logs.games.LaserBox.introduction.insufficient-zones",
                                        REQUIRED_LANES)));
    }

    private boolean useConfig(String mapName, YamlConfiguration config, World localWorld) {
        List<Lane> candidate = readLanes(config, localWorld);
        if (candidate.size() < REQUIRED_LANES) return false;
        ConfiguredLocation configuredSpectator =
                ConfiguredLocation.read(config.get("spawns.spectator"));
        Location spectator = toLocal(configuredSpectator, localWorld);
        if (spectator == null) return false;
        lanes = List.copyOf(candidate.subList(0, REQUIRED_LANES));
        spectatorSpawn = spectator.clone();
        plugin.getLogger()
                .info(
                        LogText.formatModuleLog(
                                "LaserBox",
                                MessageConfig.logText("logs.games.LaserBox.introduction.tag"),
                                MessageConfig.logText(
                                        "logs.games.LaserBox.introduction.copy-bound",
                                        mapName,
                                        lanes.size(),
                                        localWorld.getName(),
                                        LOCAL_MIN_X,
                                        LOCAL_MIN_Y,
                                        LOCAL_MIN_Z)));
        return true;
    }

    private static List<Lane> readLanes(YamlConfiguration config, World localWorld) {
        ConfigurationSection groups = config.getConfigurationSection("player-spawn-points");
        if (groups == null) return List.of();
        List<Lane> result = new ArrayList<>();
        for (String key :
                groups.getKeys(false).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()) {
            List<Location> spawns = new ArrayList<>();
            for (var configured : LocationConfig.readList(groups.get(key))) {
                Location location = toLocal(configured, localWorld);
                if (location != null) spawns.add(location);
            }
            if (spawns.isEmpty()) continue;
            result.add(new Lane(List.copyOf(spawns), bounds(spawns)));
        }
        if (result.size() == 1
                && groups.contains("area1")
                && config.getBoolean("replication.generated")) {
            var step =
                    ink.ziip.championshipscore.core.config.location.VectorConfig.read(
                            config.get("replication.step"));
            if (step == null || step.getX() == 0 || step.getZ() == 0) return List.of();
            for (int i = 1; i < REQUIRED_LANES; i++) {
                double x = i % 2 * step.getX(), z = i / 2 * step.getZ();
                var points =
                        result.getFirst().spawns().stream()
                                .map(p -> p.clone().add(x, 0, z))
                                .toList();
                result.add(new Lane(points, bounds(points)));
            }
        }
        return result;
    }

    private static Location toLocal(ConfiguredLocation configured, World localWorld) {
        if (configured == null || localWorld == null) return null;
        return new Location(
                localWorld,
                configured.x() + SOURCE_TO_LOCAL_X,
                configured.y() + SOURCE_TO_LOCAL_Y,
                configured.z() + SOURCE_TO_LOCAL_Z,
                configured.yaw(),
                configured.pitch());
    }

    private static BoundingBox bounds(List<Location> spawns) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (Location spawn : spawns) {
            minX = Math.min(minX, spawn.getX());
            minY = Math.min(minY, spawn.getY());
            minZ = Math.min(minZ, spawn.getZ());
            maxX = Math.max(maxX, spawn.getX());
            maxY = Math.max(maxY, spawn.getY());
            maxZ = Math.max(maxZ, spawn.getZ());
        }
        return new BoundingBox(
                minX - LANE_HORIZONTAL_MARGIN,
                minY - LANE_VERTICAL_MARGIN_BELOW,
                minZ - LANE_HORIZONTAL_MARGIN,
                maxX + LANE_HORIZONTAL_MARGIN,
                maxY + LANE_VERTICAL_MARGIN_ABOVE,
                maxZ + LANE_HORIZONTAL_MARGIN);
    }

    public boolean boundTo(World world) {
        return spectatorSpawn != null
                && spectatorSpawn.isWorldLoaded()
                && spectatorSpawn.getWorld() == world;
    }

    public boolean busy() {
        return !admissions.isEmpty();
    }

    boolean availableTo(LaserBoxSession session) {
        return !closed
                && spectatorSpawn != null
                && lanes.size() == REQUIRED_LANES
                && session.current();
    }

    private int nextLane(int copyIndex) {
        int[] counts = new int[REQUIRED_LANES];
        for (var admission : admissions.values())
            if (admission.events().active()) counts[admission.run().lane()]++;
        int lane = Math.floorMod(copyIndex, REQUIRED_LANES);
        for (int i = 0; i < REQUIRED_LANES; i++) if (counts[i] < counts[lane]) lane = i;
        return lane;
    }

    LaserBoxIntroductionRun begin(LaserBoxSession session, LaserBoxEvents bindings) {
        if (!availableTo(session)) return null;
        var previous = admissions.get(session.slot());
        if (previous != null) {
            if (ownedBy(session)) return previous.run();
            previous.run().close();
        }
        var scope = session.phaseEvents(GameStageEnum.PREPARATION);
        var run =
                new LaserBoxIntroductionRun(
                        plugin, session, this, nextLane(session.slot().getCopyIndex()));
        admissions.put(session.slot(), new Admission(session, scope, run));
        try {
            bindings.combat(scope);
            return run;
        } catch (RuntimeException | Error failure) {
            run.close();
            throw failure;
        }
    }

    boolean ownedBy(LaserBoxSession session) {
        var admission = admissions.get(session.slot());
        return !closed
                && admission != null
                && admission.session() == session
                && admission.events().active();
    }

    void release(LaserBoxSession session) {
        var admission = admissions.get(session.slot());
        if (admission == null || admission.session() != session) return;
        admissions.remove(session.slot());
        admission.events().close();
        admission.run().retire();
    }

    Location spectatorSpawn() {
        return spectatorSpawn == null ? null : spectatorSpawn.clone();
    }

    boolean contains(int lane, Location location) {
        return lane >= 0
                && lane < lanes.size()
                && location != null
                && location.getWorld() != null
                && lanes.get(lane).spawns().getFirst().getWorld().equals(location.getWorld())
                && lanes.get(lane).bounds().contains(location.toVector());
    }

    Location leastPopulatedSpawn(int lane, UUID excluded) {
        List<Location> spawns = lanes.get(lane).spawns();
        List<Location> occupied = new ArrayList<>();
        for (var admission : admissions.values()) {
            if (admission.run().lane() != lane || !admission.events().active()) continue;
            for (Player player : admission.session().players()) {
                if (player.getUniqueId().equals(excluded)) continue;
                Location at = player.getLocation();
                if (at.getWorld() == spawns.getFirst().getWorld()) occupied.add(at);
            }
        }
        int minimum = Integer.MAX_VALUE;
        List<Integer> candidates = new ArrayList<>();
        for (int index = 0; index < spawns.size(); index++) {
            Location spawn = spawns.get(index);
            int nearby = 0;
            for (Location at : occupied) {
                double distance = at.distanceSquared(spawn);
                // Prefer an empty pad even when several pads are inside the same radius.
                if (distance < 1.0D) nearby += occupied.size() + 1;
                else if (distance <= SPAWN_OCCUPANCY_RADIUS_SQUARED) nearby++;
            }
            if (nearby < minimum) {
                minimum = nearby;
                candidates.clear();
            }
            if (nearby == minimum) candidates.add(index);
        }
        if (candidates.isEmpty()) return spawns.getFirst().clone();
        int selected = candidates.get(Math.floorMod(spawnCursors[lane]++, candidates.size()));
        return spawns.get(selected).clone();
    }

    int laneCount() {
        return lanes.size();
    }

    List<Location> preloadLocations() {
        return lanes.stream().flatMap(lane -> lane.spawns().stream()).map(Location::clone).toList();
    }

    @Override
    public void close() {
        closed = true;
        for (var admission : List.copyOf(admissions.values())) {
            var session = admission.session();
            boolean current = admission.events().active() && session.current();
            release(session);
            if (current) session.slot().cancelIntroduction();
        }
        lanes = List.of();
        spectatorSpawn = null;
    }
}
