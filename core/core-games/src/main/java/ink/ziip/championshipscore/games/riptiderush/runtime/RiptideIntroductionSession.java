package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.core.game.framework.PhaseGraph;
import ink.ziip.championshipscore.core.world.template.GridCellBinding;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/** Owns the teaching footprint and its chunk tickets, including inside a formal match grid. */
public final class RiptideIntroductionSession implements AutoCloseable {
    /** Marks every non-persistent lesson entity so a restart can sweep leftovers. */
    static final String TAG = "cc_riptide_introduction";

    private final RuntimePlugin plugin;
    private final RiptideIntroductionConfig config;
    private final Set<ArenaChunkPreloader.ChunkTicket> tickets = new HashSet<>();
    private final List<TextDisplay> labels = new ArrayList<>();
    private RiptideCourseGeometry geometry;
    private RiptideRushSession owner;

    private enum Build {
        LOADING,
        READY
    }

    private final PhaseGraph<Build> phases = new PhaseGraph<>();
    private BukkitTask buildTask;
    private boolean closed;
    private boolean ready;
    private final java.util.concurrent.CompletableFuture<Void> initialized =
            new java.util.concurrent.CompletableFuture<>();

    public java.util.concurrent.CompletableFuture<Void> readiness() {
        return initialized.copy();
    }

    public RiptideIntroductionSession(RuntimePlugin plugin, RiptideIntroductionConfig lesson) {
        this.plugin = plugin;
        phases.phase(Build.LOADING, () -> {}, () -> {}, () -> {});
        phases.phase(Build.READY, () -> {}, () -> {}, () -> {});
        phases.transitionTo(Build.LOADING);
        config = lesson;
    }

    public void load() {
        bind(null);
    }

    private boolean embedded;

    public void bind(World mounted) {
        bind(mounted, null);
    }

    public void bind(World mounted, GridCellBinding origin) {
        embedded = origin != null;
        try {
            if (!config.isEnabled()) return;
            ConfiguredLocation spawn =
                    ConfiguredLocation.read(config.getConfiguration().get("spawn"));
            if (spawn == null) throw new IllegalArgumentException("Teaching spawn is required");
            // A lesson must never write into a lobby, saved race map or unrelated existing world.
            String lesson = "riptide_introduction";
            if (spawn.world() != null
                    && (!spawn.world().matches("[a-z0-9_]+") || !spawn.world().equals(lesson)))
                throw new IllegalArgumentException("Teaching world must be riptide_introduction");
            World world = mounted;
            if (world == null) {
                if (!plugin.getWorldManager().loadWorld(lesson, World.Environment.NORMAL, false))
                    throw new IllegalStateException("Cannot load the Riptide teaching world");
                world = LocationConfig.resolveWorld(plugin.getServer(), lesson);
                if (world == null)
                    throw new IllegalStateException("Missing Riptide teaching world");
            }
            Location start = projectedSpawn(world, spawn, origin);
            geometry = lessonGeometry(start);
            if (geometry.floorY() + RiptideIntroductionBlueprint.MIN_HEIGHT
                            < start.getWorld().getMinHeight()
                    || geometry.floorY() + RiptideIntroductionBlueprint.MAX_HEIGHT
                            >= start.getWorld().getMaxHeight())
                throw new IllegalArgumentException("Teaching arena exceeds the world height");
            // Lease every chunk of the build footprint, whichever way the route is turned.
            Set<Long> keys = new HashSet<>();
            List<int[]> corners = new ArrayList<>();
            List<Location> chunks = new ArrayList<>();
            for (int f :
                    new int[] {
                        RiptideIntroductionBlueprint.MIN_FORWARD,
                        RiptideIntroductionBlueprint.MAX_FORWARD
                    })
                for (int x :
                        new int[] {
                            -RiptideIntroductionBlueprint.MAX_LATERAL,
                            RiptideIntroductionBlueprint.MAX_LATERAL
                        }) corners.add(new int[] {geometry.blockX(f, x), geometry.blockZ(f, x)});
            int minX = corners.stream().mapToInt(c -> c[0]).min().orElseThrow() >> 4;
            int maxX = corners.stream().mapToInt(c -> c[0]).max().orElseThrow() >> 4;
            int minZ = corners.stream().mapToInt(c -> c[1]).min().orElseThrow() >> 4;
            int maxZ = corners.stream().mapToInt(c -> c[1]).max().orElseThrow() >> 4;
            for (int x = minX; x <= maxX; x++)
                for (int z = minZ; z <= maxZ; z++)
                    if (keys.add(((long) x << 32) ^ (z & 0xffffffffL)))
                        chunks.add(new Location(start.getWorld(), x * 16, start.getY(), z * 16));
            var preload = ArenaChunkPreloader.preload(plugin, chunks, 0, tickets, () -> !closed);
            // The owner can cancel this wait even if an async chunk load never completes.
            buildTask =
                    phases.repeat(
                            plugin,
                            () -> {
                                if (closed || !plugin.isLoaded()) {
                                    close();
                                    return;
                                }
                                if (!preload.isDone()) return;
                                buildTask.cancel();
                                buildTask = null;
                                try {
                                    preload.join();
                                    if (mounted == null) build();
                                    else finishBuild();
                                } catch (RuntimeException failure) {
                                    fail(failure);
                                }
                            },
                            1L,
                            1L);
        } catch (RuntimeException error) {
            fail(error);
        }
    }

    private void build() {
        if (config.getConfiguration().getInt("prototype-version", 0)
                >= RiptideIntroductionBlueprint.VERSION) {
            finishBuild();
            return;
        }
        // An older prototype is replaced as a whole: clear the footprint, then place the new one.
        var blueprint = RiptideIntroductionBlueprint.blocks();
        var blocks = new ArrayList<Map.Entry<RiptideIntroductionBlueprint.Cell, Material>>();
        for (int f = RiptideIntroductionBlueprint.MIN_FORWARD;
                f <= RiptideIntroductionBlueprint.MAX_FORWARD;
                f++)
            for (int x = -RiptideIntroductionBlueprint.MAX_LATERAL;
                    x <= RiptideIntroductionBlueprint.MAX_LATERAL;
                    x++)
                for (int y = RiptideIntroductionBlueprint.MIN_HEIGHT;
                        y <= RiptideIntroductionBlueprint.MAX_HEIGHT;
                        y++) {
                    var cell = new RiptideIntroductionBlueprint.Cell(f, x, y);
                    if (!blueprint.containsKey(cell)) blocks.add(Map.entry(cell, Material.AIR));
                }
        blocks.addAll(blueprint.entrySet());
        final int[] index = {0};
        buildTask =
                phases.repeat(
                        plugin,
                        () -> {
                            if (closed || !plugin.isLoaded()) {
                                close();
                                return;
                            }
                            try {
                                for (int n = 0;
                                        n < 1000 && index[0] < blocks.size();
                                        n++, index[0]++) {
                                    var entry = blocks.get(index[0]);
                                    var cell = entry.getKey();
                                    world().getBlockAt(
                                                    geometry.blockX(cell.forward(), cell.lateral()),
                                                    geometry.floorY() + cell.height(),
                                                    geometry.blockZ(cell.forward(), cell.lateral()))
                                            .setType(entry.getValue(), false);
                                    if (entry.getValue() == Material.JUNGLE_LEAVES) {
                                        var block =
                                                world().getBlockAt(
                                                                geometry.blockX(
                                                                        cell.forward(),
                                                                        cell.lateral()),
                                                                geometry.floorY() + cell.height(),
                                                                geometry.blockZ(
                                                                        cell.forward(),
                                                                        cell.lateral()));
                                        var leaves =
                                                (org.bukkit.block.data.type.Leaves)
                                                        block.getBlockData();
                                        leaves.setPersistent(true);
                                        block.setBlockData(leaves, false);
                                    }
                                }
                                if (index[0] == blocks.size()) {
                                    buildTask.cancel();
                                    buildTask = null;
                                    finishBuild();
                                    world().save();
                                    config.getConfiguration()
                                            .set(
                                                    "prototype-version",
                                                    RiptideIntroductionBlueprint.VERSION);
                                    config.saveRuntimeConfiguration();
                                }
                            } catch (Exception error) {
                                fail(error);
                            }
                        },
                        1L,
                        1L);
    }

    private void finishBuild() {
        if (!embedded) prepareLighting(world(), null);
        // The moving deck strip is reserved for mechanics. Recover even after an abrupt shutdown
        // saved a moving raft or a painted floor; docks, water and authored decoration stay intact.
        for (int f = -geometry.halfLength();
                f <= RiptideIntroductionLesson.FINISH_STEP + geometry.halfLength();
                f++)
            for (int x = -geometry.halfWidth(); x <= geometry.halfWidth(); x++)
                world().getBlockAt(geometry.blockX(f, x), geometry.floorY(), geometry.blockZ(f, x))
                        .setType(
                                Math.abs(f) <= geometry.halfLength()
                                        ? Material.OAK_PLANKS
                                        : Material.AIR,
                                false);
        for (var entity : world().getEntities())
            if (entity.getScoreboardTags().contains(TAG) && contains(entity.getLocation()))
                entity.remove();
        if (!embedded) world().setSpawnLocation(geometry.centerAt(-10));
        // Labels sit beside the course and never cover a real wall opening.
        for (var sign : RiptideIntroductionBlueprint.SIGNS) {
            Location at = geometry.centerAt(sign.forward()).add(sign.lateral(), 3.5, 0);
            String label = RiptideIntroductionRun.text("zone." + sign.zone());
            TextDisplay display =
                    world().spawn(
                                    at,
                                    TextDisplay.class,
                                    text -> {
                                        text.text(LegacyText.component(label));
                                        MessageConfig.worldTextStyle(
                                                        ink.ziip.championshipscore.core.presentation
                                                                .display.WorldTextStyles.Profile
                                                                .RIPTIDE_INSTRUCTION)
                                                .apply(text);
                                        text.setPersistent(false);
                                        text.addScoreboardTag(TAG);
                                    });
            labels.add(display);
        }
        // Mechanic volumes are rebuilt too: a crash may have saved a hidden building or rhythm
        // gate.
        for (var level : RiptideIntroductionLesson.plan().levels())
            for (int f = level.step() - level.extent(); f <= level.step() + level.extent(); f++)
                for (int x = -7; x <= 7; x++)
                    for (int y = 1; y <= 12; y++)
                        world().getBlockAt(
                                        geometry.blockX(f, x),
                                        geometry.floorY() + y,
                                        geometry.blockZ(f, x))
                                .setType(Material.AIR, false);
        RiptideCourseGenerator.build(
                world(),
                geometry,
                RiptideIntroductionLesson.plan(),
                Material.OAK_PLANKS,
                Material.STRIPPED_SPRUCE_LOG);
        phases.transitionTo(Build.READY);
        ready = true;
        initialized.complete(null);
    }

    private void fail(Throwable error) {
        initialized.completeExceptionally(error);
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        MessageConfig.logText("logs.games.RiptideRush.introduction.load-failed"),
                        error);
        close();
    }

    public boolean busy() {
        return owner != null || buildTask != null;
    }

    public boolean availableTo(RiptideRushSession area) {
        return ready && !closed && (owner == null || owner == area);
    }

    RiptideIntroductionRun begin(RiptideRushSession area) {
        if (!availableTo(area) || owner != null) return null;
        Location start = area.slot().getGameConfig().getStartPoint();
        if (!embedded) prepareLighting(world(), start == null ? null : start.getWorld());
        var run = new RiptideIntroductionRun(plugin, area, this, geometry);
        owner = area;
        return run;
    }

    /** Use the selected race's daylight; an idle teaching world defaults to the race's noon. */
    static void prepareLighting(World teaching, World race) {
        teaching.setTime(race == null ? 6000L : race.getTime());
        teaching.setGameRule(GameRules.ADVANCE_TIME, false);
        teaching.setStorm(false);
        teaching.setThundering(false);
        teaching.setClearWeatherDuration(Integer.MAX_VALUE);
    }

    boolean ownedBy(RiptideRushSession area) {
        return !closed && owner == area;
    }

    void release(RiptideRushSession area) {
        if (owner == area) owner = null;
    }

    public Location spawn() {
        return geometry == null ? null : geometry.centerAt(0);
    }

    Location spectatorSpawn() {
        // Above the water just behind the first raft, looking down the route.
        return geometry.centerAt(-6).add(0, 4, 0);
    }

    boolean contains(Location location) {
        if (geometry == null || location == null || location.getWorld() != world()) return false;
        double forward = geometry.forwardOffset(location, 0);
        double height = location.getY() - geometry.floorY();
        return forward >= RiptideIntroductionBlueprint.MIN_FORWARD - .5
                && forward <= RiptideIntroductionBlueprint.MAX_FORWARD + .5
                && Math.abs(geometry.lateralOffset(location, 0))
                        <= RiptideIntroductionBlueprint.MAX_LATERAL + .5
                && height >= RiptideIntroductionBlueprint.MIN_HEIGHT
                && height < RiptideIntroductionBlueprint.MAX_HEIGHT + 1;
    }

    private World world() {
        return geometry.centerAt(0).getWorld();
    }

    @Override
    public void close() {
        if (owner != null) owner.slot().cancelIntroduction();
        owner = null;
        closed = true;
        phases.dispose();
        initialized.cancel(false);
        ready = false;
        if (buildTask != null) buildTask.cancel();
        buildTask = null;
        for (TextDisplay label : labels) if (label.isValid()) label.remove();
        labels.clear();
        ArenaChunkPreloader.release(plugin, tickets);
    }

    static Location projectedSpawn(World world, ConfiguredLocation spawn, GridCellBinding origin) {
        var start =
                new Location(world, spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch());
        if (origin != null) start.add(origin.deltaBlockX(), 0, origin.deltaBlockZ());
        return start;
    }

    static RiptideCourseGeometry lessonGeometry(Location start) {
        return RiptideCourseGeometry.resolve(
                start, start.clone().add(0, 0, RiptideIntroductionLesson.COURSE_LENGTH), 7, 9);
    }
}
