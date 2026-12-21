package ink.ziip.championshipscore.games.world.bingo;

import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.protocol.MatchState;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One Worker can hold exactly one finished round for the next admission. */
public final class RemoteBingoRounds {
    public record Handoff(UUID schedule, int nextRound, UUID matchId, long epoch) {
        public Map<String, String> attributes() {
            return Map.of(
                    "coreSettlement", "true",
                    "previousMatchId", matchId.toString(),
                    "previousEpoch", Long.toString(epoch));
        }
    }

    private final Map<UUID, RemoteWorldMatch> matches;
    private Handoff held;
    private RemoteWorldMatch owner;

    public RemoteBingoRounds(Map<UUID, RemoteWorldMatch> matches) {
        this.matches = matches;
    }

    public synchronized void hold(UUID schedule, int round, UUID matchId, long epoch) {
        var previous = matches.get(matchId);
        if (round < 1
                || previous == null
                || previous.manifest().epoch() != epoch
                || !previous.manifest().runMode().formalEvent()
                || previous.state() != MatchState.FINISHED)
            throw new IllegalStateException("No finished Bingo round for handoff");
        held = new Handoff(Objects.requireNonNull(schedule), round + 1, matchId, epoch);
        owner = previous;
    }

    public synchronized Handoff previous(UUID schedule, int round) {
        if (round == 1) return null;
        if (held == null
                || !held.schedule().equals(schedule)
                || held.nextRound() != round
                || !current(held))
            throw new IllegalStateException("Missing preceding Bingo round for this schedule");
        return held;
    }

    public synchronized boolean current(Handoff expected) {
        if (expected == null) return true;
        var previous = matches.get(expected.matchId());
        return expected == held
                && previous == owner
                && owner != null
                && previous.manifest().epoch() == expected.epoch()
                && previous.state() == MatchState.FINISHED;
    }

    public synchronized boolean permits(UUID schedule, int round) {
        long count =
                matches.values().stream()
                        .filter(
                                m ->
                                        m.manifest() == null
                                                || m.manifest().gameType()
                                                        == ink.ziip.championshipscore.protocol
                                                                .GameType.BINGO)
                        .count();
        if (count == 0) return held == null;
        return count == 1
                && held != null
                && held.schedule().equals(schedule)
                && held.nextRound() == round
                && current(held)
                && !owner.releasing();
    }

    public synchronized void bindSuccessor(RemoteWorldMatch next) {
        var previous = next.previousRound();
        if (previous == null) return;
        if (!current(previous) || owner.releasing())
            throw new IllegalStateException("Bingo predecessor is no longer held");
        owner.expectSuccessor(next.manifest());
    }

    public synchronized void released(RemoteWorldMatch match) {
        if (!match.resourcesReleased()) return;
        if (owner == match) clear();
        matches.remove(match.manifest().matchId(), match);
    }

    public synchronized void clear() {
        held = null;
        owner = null;
    }
}
