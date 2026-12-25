package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.start.StartAllocation;

import org.bukkit.Location;

import java.util.*;

/**
 * A physical arena is identified by its layout index, even when two spawn lists contain equal
 * coordinates.
 */
final class LaserArenaAssignments {
    record Seat(int arena, Location initial, List<Location> respawns, LaserRoundPlayer player) {}

    private static final class Pool {
        final int index;
        final List<Location> positions;
        int next;

        Pool(int index, List<Location> configured) {
            this.index = index;
            if (configured.isEmpty())
                throw new IllegalArgumentException("Empty laser arena " + (index + 1));
            var seen = new HashSet<List<Double>>();
            var shuffled = new ArrayList<Location>();
            for (var p : configured)
                if (p != null && seen.add(List.of(p.getX(), p.getY(), p.getZ()))) shuffled.add(p);
            if (shuffled.isEmpty()) throw new IllegalArgumentException("Missing laser positions");
            Collections.shuffle(shuffled);
            positions = List.copyOf(shuffled);
        }

        Seat seat() {
            return new Seat(
                    index,
                    positions.get(next++ % positions.size()),
                    positions,
                    new LaserRoundPlayer());
        }
    }

    private final Map<UUID, Seat> seats = new HashMap<>();

    /**
     * Shuffle each team's order independently. Reuse a spawn only after every point has been
     * assigned.
     */
    static LaserArenaAssignments assign(
            List<List<Location>> layout,
            List<Integer> selected,
            List<ChampionshipTeam> teams,
            Collection<UUID> roster) {
        return assign(layout, selected, teams, roster, false);
    }

    static LaserArenaAssignments assign(
            List<List<Location>> layout,
            List<Integer> selected,
            List<ChampionshipTeam> teams,
            Collection<UUID> roster,
            boolean allowSharedSpawns) {
        var assignments = new LaserArenaAssignments();
        var remaining = new HashSet<>(roster);
        var pools = new ArrayList<Pool>();
        for (int index : selected) pools.add(new Pool(index, layout.get(index)));
        if (pools.isEmpty()) throw new IllegalArgumentException("No laser arena selected");
        var groups =
                teams.stream()
                        .map(t -> t.getMembers().stream().filter(remaining::contains).toList())
                        .toList();
        if (!groups.isEmpty()
                && !roster.isEmpty()
                && StartAllocation.contestedArenas(groups, pools.size()) < pools.size())
            throw new IllegalArgumentException("Not enough opponents for selected arenas");
        for (var team : teams) {
            // Stable sorting preserves random tie breaking. A full pass adds one seat to
            // every pool, so this order remains least-loaded first on subsequent passes.
            Collections.shuffle(pools);
            pools.sort(
                    Comparator.<Pool>comparingInt(pool -> pool.next)
                            .thenComparingInt(pool -> -pool.positions.size()));
            int next = 0;
            for (var id : team.getMembers()) {
                if (!remaining.remove(id)) continue;
                var pool = pools.get(next++ % pools.size());
                if (pool.next >= pool.positions.size() && !allowSharedSpawns)
                    throw new IllegalArgumentException("Insufficient laser spawn points");
                assignments.seats.put(id, pool.seat());
            }
        }
        if (!remaining.isEmpty())
            throw new IllegalStateException("Laser roster has unassigned players");
        if (!roster.isEmpty()) assignments.contest(groups, selected);
        return assignments;
    }

    Seat seat(UUID id) {
        return seats.get(id);
    }

    LaserRoundPlayer player(UUID id) {
        var seat = seat(id);
        return seat == null ? null : seat.player();
    }

    boolean together(UUID first, UUID second) {
        var a = seat(first);
        var b = seat(second);
        return a != null && b != null && a.arena() == b.arena();
    }

    void remove(UUID id) {
        seats.remove(id);
    }

    private void contest(List<List<UUID>> groups, List<Integer> selected) {
        var teams = new HashMap<UUID, Integer>();
        for (int i = 0; i < groups.size(); i++) for (var id : groups.get(i)) teams.put(id, i);
        for (int arena : selected) {
            var local = seats.keySet().stream().filter(id -> seat(id).arena() == arena).toList();
            if (local.size() < 2) throw new IllegalArgumentException("Uncontested laser arena");
            if (local.stream().map(teams::get).distinct().count() > 1) continue;
            var first = local.getFirst();
            var team = teams.get(first);
            var swap =
                    seats.keySet().stream()
                            .filter(id -> !teams.get(id).equals(team))
                            .filter(
                                    id ->
                                            seats.keySet().stream()
                                                    .anyMatch(
                                                            other ->
                                                                    !other.equals(id)
                                                                            && together(other, id)
                                                                            && !teams.get(other)
                                                                                    .equals(team)))
                            .findFirst()
                            .orElseThrow(
                                    () -> new IllegalArgumentException("No opponent available"));
            var seat = seats.put(first, seat(swap));
            seats.put(swap, seat);
        }
    }
}
