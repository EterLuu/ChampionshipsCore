package ink.ziip.championshipscore.api.game.acerace.geometry;

import java.util.*;

/**
 * One round's directional view changes. Only the viewer spinning with Riptide loses player
 * entities.
 */
public final class RacerProximity {
    private static final double RANGE = 8;

    public record Position(UUID id, UUID world, double x, double y, double z, boolean riptiding) {}

    @FunctionalInterface
    public interface Listener {
        void changed(UUID viewer, UUID target, boolean nameVisible, boolean playerVisible);
    }

    // Slots are stable across distance sorting, disconnects and reordered online snapshots.
    private static final class Row {
        final UUID id;
        final int slot;
        final BitSet previous = new BitSet();
        final BitSet nearby = new BitSet();
        Position point;
        int grace;
        boolean suppressed;

        Row(UUID id, int slot) {
            this.id = id;
            this.slot = slot;
        }
    }

    private final Map<UUID, Row> byId = new HashMap<>();
    private final List<Row> rows = new ArrayList<>();
    private final Listener listener;

    public RacerProximity(Listener listener) {
        this.listener = Objects.requireNonNull(listener);
    }

    private Row row(UUID id) {
        return byId.computeIfAbsent(
                id,
                key -> {
                    Row row = new Row(key, rows.size());
                    rows.add(row);
                    return row;
                });
    }

    public void startRiptide(UUID viewer) {
        Row row = row(viewer);
        row.grace = 3;
        if (row.suppressed) return;
        row.suppressed = true;
        for (int bit = row.previous.nextSetBit(0); bit >= 0; bit = row.previous.nextSetBit(bit + 1))
            listener.changed(viewer, rows.get(bit).id, true, false);
    }

    public void forget(UUID id) {
        var departing = byId.get(id);
        if (departing == null) return;
        departing.previous.clear();
        departing.grace = 0;
        departing.suppressed = false;
        for (Row row : rows) row.previous.clear(departing.slot);
    }

    public void clear() {
        rows.clear();
        byId.clear();
    }

    public void update(List<Position> racers) {
        for (Row row : rows) {
            row.point = null;
            row.nearby.clear();
        }
        Row[] points = new Row[racers.size()];
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        int index = 0;
        for (Position point : racers) {
            Row row = row(point.id);
            row.point = point;
            points[index++] = row;
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minZ = Math.min(minZ, point.z);
            maxZ = Math.max(maxZ, point.z);
        }
        boolean byX = maxX - minX >= maxZ - minZ;
        if ((byX ? maxX - minX : maxZ - minZ) > RANGE)
            Arrays.sort(points, Comparator.comparingDouble(r -> byX ? r.point.x : r.point.z));
        for (int i = 0; i < points.length; i++) {
            Row a = points[i];
            for (int j = i + 1; j < points.length; j++) {
                Row b = points[j];
                double dx = b.point.x - a.point.x, dz = b.point.z - a.point.z;
                if ((byX ? dx : dz) > RANGE) break;
                double dy = b.point.y - a.point.y;
                if (dx * dx + dy * dy + dz * dz <= RANGE * RANGE
                        && a.point.world.equals(b.point.world)) {
                    a.nearby.set(b.slot);
                    b.nearby.set(a.slot);
                }
            }
        }
        for (Row row : rows) publish(row);
    }

    private void publish(Row viewer) {
        if (viewer.point == null) {
            viewer.previous.clear();
            viewer.suppressed = false;
            viewer.grace = 0;
            return;
        }
        viewer.grace = viewer.point.riptiding ? 2 : Math.max(0, viewer.grace - 1);
        boolean suppressed = viewer.grace > 0;
        // Reuse the old mask for the change set. A spin transition also affects retained neighbors.
        viewer.previous.xor(viewer.nearby);
        if (viewer.suppressed != suppressed) viewer.previous.or(viewer.nearby);
        viewer.suppressed = suppressed;
        for (int bit = viewer.previous.nextSetBit(0);
                bit >= 0;
                bit = viewer.previous.nextSetBit(bit + 1)) {
            Row target = rows.get(bit);
            if (target.point == null) continue;
            boolean near = viewer.nearby.get(bit);
            listener.changed(viewer.id, target.id, near, near && !suppressed);
        }
        viewer.previous.clear();
        viewer.previous.or(viewer.nearby);
    }
}
