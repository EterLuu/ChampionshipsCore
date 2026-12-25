package ink.ziip.championshipscore.games.acerace.model;

import java.util.*;

/** Owns ordered race progress and reuses placement ranges until progress or the roster changes. */
public final class AceRaceProgress {
    public record PlacementRange(int first, int last) {}

    public record Lap(int number, long lapMillis, long raceMillis) {}

    private static final class Racer {
        int nextPoint;
        long raceStart;
        Long lapStart;
        final List<Long> laps = new ArrayList<>(3);
    }

    private static final PlacementRange ABSENT = new PlacementRange(0, 0);
    private final Map<UUID, Racer> racers = new HashMap<>();
    private final Map<UUID, Integer> finishPlaces = new LinkedHashMap<>();
    private List<UUID> finishedOrder = List.of();
    private List<UUID> cachedRoster = List.of();
    private int cachedPointCount;
    private Map<UUID, PlacementRange> cachedPlacements;

    public void reset() {
        racers.clear();
        finishPlaces.clear();
        finishedOrder = List.of();
        cachedRoster = List.of();
        cachedPlacements = null;
    }

    /** Discard the live clock and gate progress, keeping finish places already announced. */
    public void leave(UUID player) {
        racers.remove(player);
        cachedPlacements = null;
    }

    public int nextPoint(UUID player) {
        Racer racer = racers.get(player);
        return racer == null ? 0 : racer.nextPoint;
    }

    public int completedLaps(UUID player) {
        Racer racer = racers.get(player);
        return racer == null ? 0 : racer.laps.size();
    }

    public void reachPoint(UUID player, int nextPoint) {
        Racer racer = racers.get(player);
        if (racer == null || racer.lapStart == null) return;
        if (racer.nextPoint == nextPoint) return;
        racer.nextPoint = nextPoint;
        cachedPlacements = null;
    }

    public boolean lapRunning(UUID player) {
        Racer racer = racers.get(player);
        return racer != null && racer.lapStart != null;
    }

    public void startLap(UUID player, long nowNanos) {
        if (isFinished(player)) return;
        Racer racer = racers.computeIfAbsent(player, ignored -> new Racer());
        if (racer.lapStart != null) return;
        if (racer.laps.isEmpty()) racer.raceStart = nowNanos;
        racer.lapStart = nowNanos;
    }

    /** A turn counts toward the race time only. The next lap needs a new start crossing. */
    public Lap completeLap(UUID player, long nowNanos) {
        Racer racer = racers.get(player);
        if (racer == null || racer.lapStart == null || isFinished(player))
            throw new IllegalStateException("No active lap for " + player);
        long lapMillis = elapsedMillis(racer.lapStart, nowNanos);
        racer.lapStart = null;
        racer.nextPoint = 0;
        racer.laps.add(lapMillis);
        cachedPlacements = null;
        return new Lap(racer.laps.size(), lapMillis, elapsedMillis(racer.raceStart, nowNanos));
    }

    public long currentLapSeconds(UUID player, long nowNanos) {
        Racer racer = racers.get(player);
        if (racer == null) return 0;
        if (isFinished(player) && !racer.laps.isEmpty()) return racer.laps.getLast() / 1000L;
        return racer.lapStart == null ? 0 : elapsedMillis(racer.lapStart, nowNanos) / 1000L;
    }

    public OptionalLong lapMillis(UUID player, int lap) {
        Racer racer = racers.get(player);
        if (racer == null || lap < 1 || lap > racer.laps.size()) return OptionalLong.empty();
        return OptionalLong.of(racer.laps.get(lap - 1));
    }

    private static long elapsedMillis(long start, long end) {
        return Math.max(0L, end - start) / 1_000_000L;
    }

    public boolean isFinished(UUID player) {
        return finishPlaces.containsKey(player);
    }

    /** Returns the finish position, or zero when this player already finished. */
    public int finish(UUID player) {
        if (isFinished(player)) return 0;
        int place = finishPlaces.size() + 1;
        finishPlaces.put(player, place);
        finishedOrder = List.copyOf(finishPlaces.keySet());
        cachedPlacements = null;
        return place;
    }

    public List<UUID> finishedPlayers() {
        return finishedOrder;
    }

    public PlacementRange placement(UUID player, List<UUID> roster, int pointCount) {
        return placements(roster, pointCount).getOrDefault(player, ABSENT);
    }

    /** The roster is compared by value because DAILY can remove participants during a run. */
    public Map<UUID, PlacementRange> placements(List<UUID> roster, int pointCount) {
        if (cachedPlacements != null
                && cachedPointCount == pointCount
                && cachedRoster.equals(roster)) return cachedPlacements;
        Map<UUID, PlacementRange> result = new HashMap<>();
        Map<Integer, List<UUID>> groups = new TreeMap<>(Comparator.reverseOrder());
        for (UUID player : roster) {
            Integer place = finishPlaces.get(player);
            if (place != null) result.put(player, new PlacementRange(place, place));
            else {
                int reached = completedLaps(player) * pointCount + nextPoint(player);
                groups.computeIfAbsent(reached, ignored -> new ArrayList<>()).add(player);
            }
        }
        // Finish positions remain fixed even when a DAILY roster no longer contains a finisher.
        int ahead = finishPlaces.size();
        for (List<UUID> group : groups.values()) {
            PlacementRange range = new PlacementRange(ahead + 1, ahead + group.size());
            for (UUID player : group) result.put(player, range);
            ahead += group.size();
        }
        cachedRoster = List.copyOf(roster);
        cachedPointCount = pointCount;
        cachedPlacements = Map.copyOf(result);
        return cachedPlacements;
    }
}
