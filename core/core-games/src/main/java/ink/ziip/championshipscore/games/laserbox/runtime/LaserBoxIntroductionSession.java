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
import java.util.List;
import java.util.Set;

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

    /** Only one copy may teach in this world at a time. A reused slot has a different run. */
    private record Admission(ArenaSlot<LaserBoxConfig> slot, EventScope events) {
        boolean matches(LaserBoxSession session) {
            return slot == session.slot() && events.run() == session.run();
        }
    }

    private Admission owner;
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
        return owner != null;
    }

    boolean availableTo(LaserBoxSession session) {
        return !closed
                && spectatorSpawn != null
                && lanes.size() == REQUIRED_LANES
                && session.current()
                && (owner == null || owner.matches(session));
    }

    LaserBoxIntroductionRun begin(LaserBoxSession session, LaserBoxEvents bindings) {
        if (!availableTo(session) || owner != null) return null;
        var scope = session.phaseEvents(GameStageEnum.PREPARATION);
        owner = new Admission(session.slot(), scope);
        try {
            java.util.Arrays.fill(spawnCursors, 0);
            bindings.combat(scope);
            return new LaserBoxIntroductionRun(plugin, session, this);
        } catch (RuntimeException | Error failure) {
            release(session);
            throw failure;
        }
    }

    boolean ownedBy(LaserBoxSession session) {
        return !closed && owner != null && owner.matches(session) && owner.events().active();
    }

    void release(LaserBoxSession session) {
        if (owner == null || !owner.matches(session)) return;
        var previous = owner;
        owner = null;
        previous.events().close();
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

    Location leastPopulatedSpawn(
            int lane,
            LaserBoxSession area,
            Set<java.util.UUID> assignedPlayers,
            java.util.UUID excluded) {
        if (lane < 0 || lane >= lanes.size()) return spectatorSpawn();
        List<Location> spawns = lanes.get(lane).spawns();
        List<Player> players = new ArrayList<>();
        for (java.util.UUID uuid : assignedPlayers) {
            if (uuid.equals(excluded)) continue;
            Player player = org.bukkit.Bukkit.getPlayer(uuid);
            if (player != null && area.isIntroductionParticipant(player)) players.add(player);
        }
        int minimum = Integer.MAX_VALUE;
        List<Integer> candidates = new ArrayList<>();
        for (int index = 0; index < spawns.size(); index++) {
            Location spawn = spawns.get(index);
            int nearby = 0;
            for (Player player : players)
                if (player.getLocation().distanceSquared(spawn) <= SPAWN_OCCUPANCY_RADIUS_SQUARED)
                    nearby++;
            if (nearby < minimum) {
                minimum = nearby;
                candidates.clear();
            }
            if (nearby == minimum) candidates.add(index);
        }
        if (candidates.isEmpty()) return spawns.getFirst().clone();
        int selected = candidates.get(spawnCursors[lane]++ % candidates.size());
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
        var previous = owner;
        owner = null;
        if (previous != null) {
            previous.events().close();
            if (previous.events().run().isCurrent()) previous.slot().cancelIntroduction();
        }
        lanes = List.of();
        spectatorSpawn = null;
    }
}
