package ink.ziip.championshipscore.games.riptiderush.course;

import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.editor.RiptideWorkshop;

import org.bukkit.Material;
import org.bukkit.block.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Keeps upcoming buildings off the course until the raft is close. The saved map is untouched. */
public final class RiptideCourseReveal implements AutoCloseable {
    public static final int LEAD_BLOCKS = 10;
    private final RiptideCourseGeometry geometry;
    private final int side;
    private final int height;
    private final PriorityQueue<HiddenLevel> hidden =
            new PriorityQueue<>(Comparator.comparingInt(HiddenLevel::front));

    private record HiddenLevel(int front, List<BlockState> originals) {
        void restore() {
            originals.forEach(block -> block.update(true, false));
        }
    }

    RiptideCourseReveal(RiptideRushConfig config, RiptideCourseGeometry geometry) {
        this.geometry = geometry;
        side = RiptideWorkshop.halfWidth(config, geometry);
        height = config.getClearHeight();
    }

    /** Lessons and editor trials start with an already built course. */
    public RiptideCourseReveal(
            RiptideRushConfig config,
            RiptideCourseGeometry geometry,
            List<RiptideCoursePlan.Level> levels) {
        this(config, geometry);
        try {
            for (var level : levels) conceal(level);
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    void conceal(RiptideCoursePlan.Level level) {
        int extent = level.isSideSweep() ? 0 : level.extent();
        int front = level.step() - extent;
        var originals = new ArrayList<BlockState>();
        hidden.add(new HiddenLevel(front, originals));
        var world = geometry.centerAt(level.step()).getWorld();
        for (int forward = front; forward <= level.step() + extent; forward++) {
            for (int lateral = -side; lateral <= side; lateral++) {
                for (int y = 1; y <= height; y++) {
                    var block =
                            world.getBlockAt(
                                    geometry.blockX(forward, lateral),
                                    geometry.floorY() + y,
                                    geometry.blockZ(forward, lateral));
                    if (block.isEmpty()) continue;
                    // Retain tile state as well as block data.
                    originals.add(block.getState());
                    block.setType(Material.AIR, false);
                }
            }
        }
    }

    public void tick(int raftStep) {
        int limit = raftStep + geometry.halfLength() + LEAD_BLOCKS;
        while (!hidden.isEmpty() && hidden.peek().front() <= limit) {
            hidden.element().restore();
            hidden.remove();
        }
    }

    @Override
    public void close() {
        hidden.forEach(HiddenLevel::restore);
        hidden.clear();
    }
}
