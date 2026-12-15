package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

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
            var shuffled = new ArrayList<>(configured);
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
        var assignments = new LaserArenaAssignments();
        var remaining = new HashSet<>(roster);
        var pools = new ArrayList<Pool>();
        for (int index : selected) pools.add(new Pool(index, layout.get(index)));
        if (pools.isEmpty()) throw new IllegalArgumentException("No laser arena selected");
        for (var team : teams) {
            // Stable sorting preserves random tie breaking. A full pass adds one seat to
            // every pool, so this order remains least-loaded first on subsequent passes.
            Collections.shuffle(pools);
            pools.sort(Comparator.comparingInt(pool -> pool.next));
            int next = 0;
            for (var id : team.getMembers()) {
                if (!remaining.remove(id)) continue;
                assignments.seats.put(id, pools.get(next++ % pools.size()).seat());
            }
        }
        if (!remaining.isEmpty())
            throw new IllegalStateException("Laser roster has unassigned players");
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
}
