package ink.ziip.championshipscore.games.world.execution;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

@ExtendWith(ConfigurationStateExtension.class)
class RemoteWorldRoutingTest {
    @Test
    void windowsRespectRosterOrderAndBoundLatency() {
        var order = new ArrayList<Integer>();
        var ticks = new ArrayList<Long>();
        for (int start = 0; start < 64; ) {
            int end = RemoteWorldMatch.windowEnd(start, 64, true);
            assertTrue(end - start <= 12 && end > start);
            ticks.add(ticks.size() * RemoteWorldMatch.TEST_ROUTE_BATCH_INTERVAL_TICKS);
            for (int i = start; i < end; i++) order.add(i);
            start = end;
        }
        assertEquals(IntStream.range(0, 64).boxed().toList(), order);
        assertEquals(List.of(0L, 4L, 8L, 12L, 16L, 20L), ticks);
        assertEquals(64, RemoteWorldMatch.windowEnd(0, 64, false));
    }

    @ParameterizedTest
    @EnumSource(
            value = MatchRunMode.class,
            names = {"GAME", "EVENT"})
    void aFormalRosterTravelsInSquadsAndCommitsOnlyAfterTheVerdict(MatchRunMode mode)
            throws Exception {
        var f = new FormalMatchFixture(mode, 64);
        assertTrue(f.ready());
        assertEquals(f.players.subList(0, 8), f.routed);
        for (int first = 0; first < 64; first += 8) {
            for (var id : f.players.subList(first, first + 8)) assertTrue(f.arrive(id));
            assertTrue(f.commands.isEmpty());
            assertEquals(MatchState.ROUTING, f.match.state());
            f.tick(500);
            if (first < 56) assertEquals(f.players.subList(0, first + 16), f.routed);
        }
        assertEquals(List.of(MatchCommandType.START_COMMIT), f.sent());
        assertEquals(MatchState.COUNTDOWN, f.match.state());
        // Manifest spectators never compete with the roster for a transfer slot.
        assertEquals(65, f.routed.size());
        assertEquals(f.spectator, f.routed.getLast());
        assertTrue(f.ticks.isEmpty());
    }

    @Test
    void aShortStartKeepsRoutingAndRecordsArrivalsDuringCountdownAndPlay() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 20);
        f.ready();
        var late = List.of(f.players.get(18), f.players.get(19));
        for (var id : f.players.subList(0, 18)) f.arrive(id);
        f.tick(500);
        assertTrue(f.routed.containsAll(late));
        f.tick(44_000);
        assertTrue(f.commands.isEmpty());
        f.tick(500);
        assertEquals(List.of(MatchCommandType.START_COMMIT), f.sent());
        assertEquals(MatchState.COUNTDOWN, f.match.state());
        assertEquals(late, f.match.pendingArrivalPlayers());

        f.routed.clear();
        f.tick(5_000);
        assertEquals(late, f.routed);
        assertTrue(f.arrive(late.getFirst()));
        assertEquals(List.of(late.getLast()), f.match.pendingArrivalPlayers());
        assertTrue(f.apply(MatchEventType.STARTED, Map.of()));
        assertEquals(MatchState.RUNNING, f.match.state());
        f.tick(35_000);
        f.tick(5_000);
        assertEquals(List.of(late.getFirst(), late.getLast(), late.getLast()), f.routed);
        assertTrue(f.arrive(late.getLast()));
        assertTrue(f.match.pendingArrivalPlayers().isEmpty());
        f.tick(500);
        assertTrue(f.ticks.isEmpty());
        assertEquals(List.of(MatchCommandType.START_COMMIT), f.sent());
    }

    @Test
    void rejectedAndThrowingRoutesExpireInsteadOfStartingTheMatch() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 4);
        f.router =
                route -> {
                    if (route.playerId().equals(f.players.getFirst()))
                        throw new IllegalStateException("closed");
                    return CompletableFuture.failedFuture(new IllegalStateException("offline"));
                };
        assertTrue(f.ready());
        assertEquals(4, f.routed.size());
        assertTrue(f.commands.isEmpty());
        assertEquals(f.players, f.match.pendingArrivalPlayers());
        f.tick(35_000);
        f.tick(5_000);
        assertEquals(8, f.routed.size());
    }

    @Test
    void aReconnectingPlayerIsClaimedByTheGateUntilItsSeatIsResolved() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 4);
        var id = f.players.getFirst();
        assertFalse(f.match.claimReconnect(id));
        f.ready();
        assertTrue(f.match.claimReconnect(id));
        assertFalse(f.match.claimReconnect(f.spectator));
        f.tick(5_000);
        assertEquals(2, Collections.frequency(f.routed, id));
        f.arrive(id);
        assertFalse(f.match.claimReconnect(id));
    }

    @Test
    void aFailedStartCommitIsPublishedAgainByALaterTick() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 4);
        f.ready();
        f.players.forEach(f::arrive);
        f.commandReplies.add(CompletableFuture.failedFuture(new IllegalStateException("offline")));
        f.tick(500);
        assertEquals(1, f.commands.size());
        assertEquals(MatchState.ROUTING, f.match.state());
        f.tick(500);
        assertEquals(1, f.commands.size());
        f.tick(2_000);
        assertEquals(2, f.commands.size());
        assertEquals(MatchState.COUNTDOWN, f.match.state());
    }

    @Test
    void retainedAndOfflinePlayersNeitherTravelNorBlockTheNextRound() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 8);
        f.online.remove(f.players.get(7));
        f.ready(f.players.subList(0, 6).toArray(UUID[]::new));
        assertEquals(List.of(f.players.get(6)), f.routed);
        f.arrive(f.players.get(6));
        f.tick(500);
        assertEquals(MatchState.COUNTDOWN, f.match.state());
    }
}
