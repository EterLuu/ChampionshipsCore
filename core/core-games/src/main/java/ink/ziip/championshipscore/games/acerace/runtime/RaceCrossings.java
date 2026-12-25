package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse;

import org.bukkit.Location;

import java.util.Set;
import java.util.function.IntConsumer;

/**
 * Merges ordered gates and proximity markers along a single movement, stopping at a valid finish.
 */
final class RaceCrossings {
    private RaceCrossings() {}

    static boolean consume(
            AceRaceCourse course,
            Location from,
            Location to,
            double start,
            double finish,
            int expected,
            Set<Integer> captured,
            IntConsumer gate,
            IntConsumer respawn) {
        if (start < 0) return false;
        var points = course.progressPoints();
        var markers = course.crossedRespawns(from, to, captured);
        int next = 0;
        double cursor = start;
        while (true) {
            double gateTime =
                    expected < points.size() ? points.get(expected).crossingProgress(from, to) : -1;
            double markerTime =
                    next < markers.size()
                            ? course.respawns()
                                    .get(markers.get(next))
                                    .point()
                                    .crossingProgress(from, to)
                            : Double.POSITIVE_INFINITY;
            if (expected == points.size() && finish >= cursor && finish <= markerTime) return true;
            if (gateTime >= cursor && gateTime <= markerTime) {
                gate.accept(expected++);
                cursor = gateTime;
                continue;
            }
            if (next == markers.size()) return false;
            int index = markers.get(next++);
            if (markerTime < cursor) continue;
            int binding = course.respawns().get(index).binding();
            // A bound marker can repair one missed gate, never a sequence of skipped gates.
            if (binding == expected) gate.accept(expected++);
            if (binding != expected - 1) continue;
            captured.add(index);
            respawn.accept(index);
            cursor = markerTime;
        }
    }
}
