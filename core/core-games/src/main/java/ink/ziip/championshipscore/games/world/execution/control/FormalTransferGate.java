package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.config.CCConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Pacing and arrival accounting for one formal routing pass. Only a Worker arrival acknowledges a
 * transfer. The gate is plain state without Bukkit calls: every call holds the owning match
 * monitor, and the caller performs the routes returned by {@link #tick}.
 */
public final class FormalTransferGate {
    private static final long RETRY_BACKOFF_MILLIS = 500L;
    private static final int RETRY_JITTER_MILLIS = 1000;

    public record Limits(
            int inFlight,
            long attemptMillis,
            int attempts,
            long stallMillis,
            long hardMillis,
            double minimumShare) {
        public static Limits configured() {
            return new Limits(
                    CCConfig.WORLD_FORMAL_MAX_IN_FLIGHT,
                    CCConfig.WORLD_FORMAL_ATTEMPT_TIMEOUT_SECONDS * 1000L,
                    CCConfig.WORLD_FORMAL_MAX_ATTEMPTS,
                    CCConfig.WORLD_FORMAL_STALL_TIMEOUT_SECONDS * 1000L,
                    CCConfig.WORLD_FORMAL_HARD_TIMEOUT_SECONDS * 1000L,
                    CCConfig.WORLD_FORMAL_MIN_ARRIVAL_SHARE);
        }
    }

    public enum Verdict {
        WAIT,
        START,
        START_SHORT,
        ABORT
    }

    public record Step(List<UUID> route, Verdict verdict) {}

    private enum Phase {
        /** Waiting on Core for a transfer window. */
        QUEUED,
        /** Sent to the proxy and not yet reported by the Worker. */
        IN_FLIGHT,
        ARRIVED,
        /** Neither on Core nor reported by the Worker. Still expected. */
        GONE,
        EXHAUSTED
    }

    private static final class Seat {
        final UUID id;
        final int team;
        Phase phase = Phase.QUEUED;
        int attempts;
        long deadline;
        long notBefore;

        Seat(UUID id, int team) {
            this.id = id;
            this.team = team;
        }
    }

    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    private final Limits limits;
    private final long openedAt;
    private long progressAt;

    /**
     * @param expected team by player, in manifest order
     * @param present players the Worker already holds from the previous round
     */
    public FormalTransferGate(
            Map<UUID, Integer> expected, Set<UUID> present, Limits limits, long now) {
        this.limits = limits;
        openedAt = progressAt = now;
        expected.forEach(
                (id, team) -> {
                    var seat = new Seat(id, team);
                    if (present.contains(id)) seat.phase = Phase.ARRIVED;
                    seats.put(id, seat);
                });
    }

    public void arrived(UUID id, long now) {
        var seat = seats.get(id);
        if (seat == null || seat.phase == Phase.ARRIVED) return;
        seat.phase = Phase.ARRIVED;
        progressAt = now;
    }

    public void withdrawn(Collection<UUID> ids) {
        seats.keySet().removeAll(ids);
    }

    /**
     * Claims a player who has just reconnected to Core. Returns false when the gate no longer
     * routes this seat and the ordinary reconnect path must handle it.
     */
    public boolean reconnected(UUID id, long now) {
        var seat = seats.get(id);
        if (seat == null) return false;
        return switch (seat.phase) {
            case ARRIVED, EXHAUSTED -> false;
            case QUEUED, IN_FLIGHT, GONE -> {
                if (seat.attempts >= limits.attempts()) {
                    seat.phase = Phase.EXHAUSTED;
                    yield false;
                }
                requeue(seat, now);
                yield true;
            }
        };
    }

    /** Whether another tick could still route a player or resolve an outstanding attempt. */
    public boolean active() {
        return seats.values().stream()
                .anyMatch(seat -> seat.phase == Phase.QUEUED || seat.phase == Phase.IN_FLIGHT);
    }

    public List<UUID> missing() {
        return seats.values().stream()
                .filter(seat -> seat.phase != Phase.ARRIVED)
                .map(seat -> seat.id)
                .toList();
    }

    /** An attempt's route expires together with its acknowledgement window. */
    public long routeExpiry(long now) {
        return now + limits.attemptMillis();
    }

    public int expected() {
        return seats.size();
    }

    public Step tick(long now, Predicate<UUID> onCore) {
        for (var seat : seats.values()) {
            switch (seat.phase) {
                case IN_FLIGHT -> {
                    if (now < seat.deadline) break;
                    if (!onCore.test(seat.id)) seat.phase = Phase.GONE;
                    else retry(seat, now);
                }
                case QUEUED -> {
                    if (!onCore.test(seat.id)) seat.phase = Phase.GONE;
                }
                case GONE -> {
                    if (onCore.test(seat.id)) retry(seat, now);
                }
                case ARRIVED, EXHAUSTED -> {}
            }
        }
        var route = nextSquads(now);
        for (var seat : route) {
            seat.phase = Phase.IN_FLIGHT;
            seat.attempts++;
            seat.deadline = routeExpiry(now);
        }
        return new Step(route.stream().map(seat -> seat.id).toList(), verdict(now));
    }

    private void retry(Seat seat, long now) {
        if (seat.attempts >= limits.attempts()) seat.phase = Phase.EXHAUSTED;
        else requeue(seat, now);
    }

    /** Spread retries, and leave the proxy time to finish the login that preceded a reconnect. */
    private void requeue(Seat seat, long now) {
        seat.phase = Phase.QUEUED;
        seat.notBefore =
                now
                        + RETRY_BACKOFF_MILLIS * Math.max(1, seat.attempts)
                        + Math.floorMod(seat.id.hashCode(), RETRY_JITTER_MILLIS);
    }

    /** Whole squads travel together unless a single squad is larger than the window. */
    private List<Seat> nextSquads(long now) {
        int used = 0;
        Map<Integer, List<Seat>> due = new LinkedHashMap<>();
        for (var seat : seats.values()) {
            if (seat.phase == Phase.IN_FLIGHT) used++;
            else if (seat.phase == Phase.QUEUED && now >= seat.notBefore)
                due.computeIfAbsent(seat.team, ignored -> new ArrayList<>()).add(seat);
        }
        List<Seat> route = new ArrayList<>();
        for (var squad : due.values()) {
            int free = limits.inFlight() - used;
            if (squad.size() <= free) {
                route.addAll(squad);
                used += squad.size();
            } else if (used == 0) {
                route.addAll(squad.subList(0, free));
                break;
            }
        }
        return route;
    }

    private Verdict verdict(long now) {
        Set<Integer> teams = new HashSet<>(), represented = new HashSet<>();
        int arrived = 0;
        boolean pending = false, returnable = false;
        for (var seat : seats.values()) {
            teams.add(seat.team);
            switch (seat.phase) {
                case ARRIVED -> {
                    arrived++;
                    represented.add(seat.team);
                }
                case QUEUED, IN_FLIGHT -> pending = true;
                case GONE -> returnable |= seat.attempts < limits.attempts();
                case EXHAUSTED -> {}
            }
        }
        if (arrived == seats.size()) return Verdict.START;
        boolean withinLimits =
                now - progressAt < limits.stallMillis() && now - openedAt < limits.hardMillis();
        if (pending && withinLimits) return Verdict.WAIT;
        // The epsilon keeps shares such as 0.9 * 10 from demanding one player too many.
        if (represented.size() == teams.size()
                && arrived + 1e-9 >= limits.minimumShare() * seats.size())
            return Verdict.START_SHORT;
        // A dropped connection may still come back before the pass is declared a failure.
        return returnable && withinLimits ? Verdict.WAIT : Verdict.ABORT;
    }
}
