package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderMapIds;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderPuzzle;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderStationId;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.BitSet;

/** The tiles physically exposed in this incarnation of the lane. All halls share pixel IDs. */
final class SliderAudience {
    private final Vector origin;
    private final World world;
    private final SliderRoom room;
    private final BitSet tracked = new BitSet();
    private final BitSet visible = new BitSet();
    private final SliderMaps.Edition edition;

    SliderAudience(World world, Vector origin, SliderMaps.Edition edition, SliderRoom room) {
        this.room = room;
        this.world = world;
        this.origin = origin;
        this.edition = edition;
        edition.halls.add(this);
    }

    void prioritize(Player viewer, Location location) {
        if (visible.isEmpty() || world != location.getWorld()) return;
        int chunks = Math.min(world.getViewDistance(), viewer.getClientViewDistance());
        double x = location.getX() - origin.getX(), z = location.getZ() - origin.getZ();
        int range = Math.min(64, 16 * Math.max(1, chunks));
        if (!room.inFrameRange(x, z, range)) return;
        selectTracked(room, visible, tracked, x, z, range);
        edition.delivery.prioritize(viewer.getUniqueId(), tracked);
    }

    static void selectTracked(
            SliderRoom room, BitSet visible, BitSet result, double x, double z, int range) {
        result.clear();
        result.or(visible);
        // Rows on a vertical screen share the same horizontal tracking range.
        for (int i = 0; i < room.stations().size(); i++) {
            var hall = room.stations().get(i);
            double dz = z - hall.frameZ();
            double widthSquared = range * range - dz * dz;
            double first = x - hall.mapX(0) - .5;
            double last = x - hall.mapX(SliderPuzzle.MAP_COLUMNS - 1) - .5;
            if (Math.max(first * first, last * last) <= widthSquared) continue;
            for (int column = 0; column < SliderPuzzle.MAP_COLUMNS; column++) {
                double dx = x - hall.mapX(column) - .5;
                if (dx * dx <= widthSquared) continue;
                for (int round = 1; round <= 2; round++)
                    for (int row = 0; row < SliderPuzzle.MAP_ROWS; row++)
                        result.clear(
                                SliderMapIds.index(
                                        hall.id(), round, row * SliderPuzzle.MAP_COLUMNS + column));
            }
        }
    }

    void expose(SliderStationId hall, int round, int tile) {
        int slot = SliderMapIds.index(hall, round, tile);
        visible.clear(slot ^ SliderMapIds.TILES);
        visible.set(slot);
    }

    void retire() {
        edition.halls.remove(this);
    }
}
