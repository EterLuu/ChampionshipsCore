package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.protocol.MatchState;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One Worker can hold exactly one finished round for the next admission. */
final class RemoteBingoRounds {
    record Handoff(UUID schedule, int nextRound, UUID matchId, long epoch) {
        Map<String, String> attributes() {
            return Map.of(
                    "coreSettlement", "true",
                    "previousMatchId", matchId.toString(),
                    "previousEpoch", Long.toString(epoch));
        }
    }

    private final Map<UUID, RemoteBingoMatch> matches;
    private Handoff held;
    private RemoteBingoMatch owner;

    RemoteBingoRounds(Map<UUID, RemoteBingoMatch> matches) {
        this.matches = matches;
    }

    synchronized void hold(UUID schedule, int round, UUID matchId, long epoch) {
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

    synchronized Handoff previous(UUID schedule, int round) {
        if (round == 1) return null;
        if (held == null
                || !held.schedule().equals(schedule)
                || held.nextRound() != round
                || !current(held))
            throw new IllegalStateException("Missing preceding Bingo round for this schedule");
        return held;
    }

    synchronized boolean current(Handoff expected) {
        if (expected == null) return true;
        var previous = matches.get(expected.matchId());
        return expected == held
                && previous == owner
                && owner != null
                && previous.manifest().epoch() == expected.epoch()
                && previous.state() == MatchState.FINISHED;
    }

    synchronized boolean permits(UUID schedule, int round) {
        if (matches.isEmpty()) return held == null;
        return matches.size() == 1
                && held != null
                && held.schedule().equals(schedule)
                && held.nextRound() == round
                && current(held)
                && !owner.releasing();
    }

    synchronized void bindSuccessor(RemoteBingoMatch next) {
        var previous = next.previousRound();
        if (previous == null) return;
        if (!current(previous) || owner.releasing())
            throw new IllegalStateException("Bingo predecessor is no longer held");
        owner.expectSuccessor(next.manifest());
    }

    synchronized void released(RemoteBingoMatch match) {
        if (!match.resourcesReleased()) return;
        if (owner == match) clear();
        matches.remove(match.manifest().matchId(), match);
    }

    synchronized void clear() {
        held = null;
        owner = null;
    }
}
