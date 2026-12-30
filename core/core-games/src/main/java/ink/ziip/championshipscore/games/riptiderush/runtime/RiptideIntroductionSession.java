package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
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
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Owns the teaching footprint and its chunk tickets, including inside a formal match grid. */
public final class RiptideIntroductionSession implements AutoCloseable {
    static final String TAG = "cc_riptide_lesson";
    private final RuntimePlugin plugin;
    private final Set<ArenaChunkPreloader.ChunkTicket> tickets = new HashSet<>();
    private final List<TextDisplay> labels = new ArrayList<>();
    private final RiptideCourseGeometry geometry;
    private final BoundingBox bounds;
    private final World world;
    private final boolean embedded;
    private final CompletableFuture<Void> initialized;
    private RiptideRushSession owner;
    private boolean closed;

    public RiptideIntroductionSession(
            RuntimePlugin plugin,
            RiptideIntroductionConfig config,
            World world,
            GridCellBinding cell) {
        this.plugin = plugin;
        this.world = world;
        embedded = cell != null;
        if (!config.fits(world)) throw new IllegalArgumentException("Invalid lesson bounds");
        var point = config.getSpawn();
        var spawn = point.toVector().toLocation(world, point.yaw(), point.pitch());
        bounds = config.bounds();
        if (embedded) {
            spawn.add(cell.deltaBlockX(), 0, cell.deltaBlockZ());
            bounds.shift(cell.deltaBlockX(), 0, cell.deltaBlockZ());
        }
        geometry =
                RiptideCourseGeometry.resolve(
                        spawn,
                        spawn.clone().add(0, 0, RiptideIntroductionLesson.COURSE_LENGTH),
                        7,
                        9);
        var chunks = new ArrayList<Location>();
        int lastX = (bounds.getMax().getBlockX() - 1) >> 4;
        int lastZ = (bounds.getMax().getBlockZ() - 1) >> 4;
        for (int x = bounds.getMin().getBlockX() >> 4; x <= lastX; x++)
            for (int z = bounds.getMin().getBlockZ() >> 4; z <= lastZ; z++)
                chunks.add(new Location(world, x * 16, spawn.getY(), z * 16));
        initialized =
                ArenaChunkPreloader.preload(plugin, chunks, 0, tickets, () -> !closed)
                        .thenRun(this::prepareCourse);
        initialized.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && !closed) {
                        plugin.getLogger()
                                .log(
                                        Level.SEVERE,
                                        MessageConfig.logText(
                                                "logs.games.RiptideRush.introduction.load-failed"),
                                        failure);
                        close();
                    }
                });
    }

    public CompletableFuture<Void> readiness() {
        return initialized.copy();
    }

    private void prepareCourse() {
        if (closed || !plugin.isLoaded()) throw new IllegalStateException("Lesson retired");
        if (!embedded) prepareLighting(world, null);
        for (var entity : world.getEntities())
            if (entity.getScoreboardTags().contains(TAG) && contains(entity.getLocation()))
                entity.remove();
        // Labels sit beside the course and never cover a real wall opening.
        for (var sign : RiptideIntroductionLesson.SIGNS) {
            Location at = geometry.centerAt(sign.forward()).add(sign.lateral(), 3.5, 0);
            String label = RiptideIntroductionRun.text("zone." + sign.zone());
            TextDisplay display =
                    world.spawn(
                            at,
                            TextDisplay.class,
                            text -> {
                                text.text(LegacyText.component(label));
                                MessageConfig.worldTextStyle(
                                                ink.ziip.championshipscore.core.presentation.display
                                                        .WorldTextStyles.Profile
                                                        .RIPTIDE_INSTRUCTION)
                                        .apply(text);
                                text.setPersistent(false);
                                text.addScoreboardTag(TAG);
                            });
            labels.add(display);
        }
        RiptideCourseGenerator.build(
                world,
                geometry,
                RiptideIntroductionLesson.plan(),
                Material.OAK_PLANKS,
                Material.STRIPPED_SPRUCE_LOG);
    }

    public boolean busy() {
        return owner != null || !initialized.isDone();
    }

    public boolean availableTo(RiptideRushSession area) {
        return initialized.isDone()
                && !initialized.isCompletedExceptionally()
                && !closed
                && (owner == null || owner == area);
    }

    RiptideIntroductionRun begin(RiptideRushSession area) {
        if (!availableTo(area) || owner != null) return null;
        Location start = area.slot().getGameConfig().getStartPoint();
        if (!embedded) prepareLighting(world, start == null ? null : start.getWorld());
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
        return geometry.centerAt(0);
    }

    Location spectatorSpawn() {
        // Above the water just behind the first raft, looking down the route.
        return geometry.centerAt(-6).add(0, 4, 0);
    }

    boolean contains(Location location) {
        return location != null
                && location.getWorld() == world
                && bounds.contains(location.toVector());
    }

    @Override
    public void close() {
        if (owner != null) owner.slot().cancelIntroduction();
        owner = null;
        closed = true;
        initialized.cancel(false);
        for (TextDisplay label : labels) if (label.isValid()) label.remove();
        labels.clear();
        ArenaChunkPreloader.release(plugin, tickets);
    }
}
