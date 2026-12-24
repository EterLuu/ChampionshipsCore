package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.games.acerace.model.AceRaceLine;

import org.bukkit.Location;

import java.util.*;
import java.util.function.Predicate;

/** Countdown rows may extend backwards. All columns launch from the same plane. */
final class RaceStartAllocator {
    record Seat(Location staging, Location launch) {}

    private RaceStartAllocator() {}

    static Map<UUID, Seat> allocate(
            Location start,
            AceRaceLine line,
            Collection<UUID> roster,
            long seed,
            Predicate<Location> inside) {
        var racers = new ArrayList<>(roster.stream().distinct().sorted().toList());
        Collections.shuffle(racers, new Random(seed));
        int dx = Math.abs(line.pos1().getBlockX() - line.pos2().getBlockX());
        int dz = Math.abs(line.pos1().getBlockZ() - line.pos2().getBlockZ());
        boolean alongX = dx >= dz;
        double sign =
                (alongX
                                        ? Math.cos(Math.toRadians(start.getYaw()))
                                        : -Math.sin(Math.toRadians(start.getYaw())))
                                < 0
                        ? -1
                        : 1;
        var center = line.center();
        double spacing = SpawnScatterUtil.SPACING;
        int capacity = (int) ((Math.max(dx, dz) + 1 - .6) / spacing) + 1;
        int columns = Math.min(capacity, racers.size());
        if (columns < racers.size())
            columns = Math.min(columns, (int) Math.ceil(Math.sqrt(racers.size())));
        var seats = new LinkedHashMap<UUID, Seat>();
        var gates = new ArrayList<Location>();
        for (int col = 0; col < columns; col++) {
            double lateral = TeleportPositions.lateralOffset(col, columns, spacing);
            var gate = start.clone();
            gate.setX(center.getX() + (alongX ? lateral : -sign * .31));
            gate.setZ(center.getZ() + (alongX ? -sign * .31 : lateral));
            var surface = SpawnScatterUtil.supported(gate, inside);
            if (surface != null && Math.abs(surface.getY() - start.getY()) < 1) gates.add(surface);
        }
        for (int row = 0; row < racers.size() && seats.size() < racers.size(); row++) {
            for (var gate : gates) {
                if (seats.size() == racers.size()) break;
                double back = -sign * row * spacing;
                var at =
                        SpawnScatterUtil.supported(
                                gate.clone().add(alongX ? 0 : back, 0, alongX ? back : 0), inside);
                if (at != null && at.getY() == gate.getY())
                    seats.put(racers.get(seats.size()), new Seat(at, gate.clone()));
            }
        }
        if (seats.size() != racers.size())
            throw new IllegalStateException("Insufficient safe track behind start line");
        return seats;
    }
}
