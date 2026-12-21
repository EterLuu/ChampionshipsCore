package ink.ziip.championshipscore.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.CompletionObservation;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.DeterministicIds;
import ink.ziip.championshipscore.protocol.model.MatchMessages;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

class MatchProtocolSemanticsTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.ofEpochMilli(1_800_000_000_000L), ZoneOffset.UTC);

    @Test
    void releaseProofRequiresKnownWorldDispositionAndARealSuccessorForHandoff() {
        var match = UUID.randomUUID();
        for (var worlds : java.util.List.of("reused", "reset", "unclaimed"))
            assertTrue(
                    MatchMessages.validRelease(
                            MatchMessages.event(
                                    match,
                                    1,
                                    3,
                                    MatchEventType.RELEASED,
                                    Map.of("worlds", worlds),
                                    CLOCK)));
        var attributes = new java.util.HashMap<String, String>();
        for (var invalid : java.util.List.of("", "not-known", "handoff")) {
            attributes.put("worlds", invalid);
            assertFalse(
                    MatchMessages.validRelease(
                            MatchMessages.event(
                                    match, 1, 3, MatchEventType.RELEASED, attributes, CLOCK)));
        }
        attributes.put("nextEpoch", "1");
        attributes.put("nextMatchId", match.toString());
        assertFalse(
                MatchMessages.validRelease(
                        MatchMessages.event(
                                match, 1, 3, MatchEventType.RELEASED, attributes, CLOCK)));
        attributes.put("nextMatchId", UUID.randomUUID().toString());
        assertTrue(
                MatchMessages.validRelease(
                        MatchMessages.event(
                                match, 1, 3, MatchEventType.RELEASED, attributes, CLOCK)));
        assertFalse(
                MatchMessages.validRelease(
                        MatchMessages.event(
                                match, 1, 3, MatchEventType.FINISHED, attributes, CLOCK)));
        attributes.put("nextEpoch", "0");
        assertFalse(
                MatchMessages.validRelease(
                        MatchMessages.event(
                                match, 1, 3, MatchEventType.RELEASED, attributes, CLOCK)));
    }

    @Test
    void testModesAreEventShapedButNeverFormal() {
        assertFalse(MatchRunMode.GAME.test());
        assertFalse(MatchRunMode.EVENT.test());
        assertFalse(MatchRunMode.DAILY.test());
        assertTrue(MatchRunMode.TEST.test());
        assertTrue(MatchRunMode.TEST_EVENT.test());
        assertFalse(MatchRunMode.GAME.eventLike());
        assertTrue(MatchRunMode.TEST_EVENT.eventLike());
        assertTrue(MatchRunMode.EVENT.eventLike());
        assertTrue(MatchRunMode.EVENT.formalEvent());
        assertFalse(MatchRunMode.DAILY.formalEvent());
        assertFalse(MatchRunMode.TEST.formalEvent());
        assertFalse(MatchRunMode.TEST_EVENT.formalEvent());
    }

    @Test
    void previousProtocolVersionCannotEnterTheTestModeProtocol() {
        assertThrows(IllegalArgumentException.class, () -> ProtocolVersion.requireSupported(9));
    }

    @Test
    void releaseIsAnIndependentVersionedEvent() {
        var event =
                MatchMessages.event(
                        UUID.randomUUID(),
                        3,
                        42,
                        MatchEventType.RELEASED,
                        Map.of("worlds", "reset"),
                        CLOCK);
        var codec = new BinaryProtocolCodec();
        assertEquals(event, codec.decodeEvent(codec.encodeEvent(event)));
        assertNotEquals(MatchEventType.ABORTED, event.type());
    }

    @Test
    void commandIdentityIsIndependentOfAttributeInsertionOrder() {
        UUID matchId = UUID.fromString("20000000-0000-0000-0000-000000000001");
        Map<String, String> first = new LinkedHashMap<>();
        first.put("worker", "bingo-1");
        first.put("hash", "abc");
        Map<String, String> second = new LinkedHashMap<>();
        second.put("hash", "abc");
        second.put("worker", "bingo-1");

        MatchCommand a = MatchMessages.command(matchId, 4, MatchCommandType.PREPARE, first, CLOCK);
        MatchCommand b = MatchMessages.command(matchId, 4, MatchCommandType.PREPARE, second, CLOCK);

        assertEquals(a.messageId(), b.messageId());
        assertEquals(
                new BinaryProtocolCodec().decodeCommand(new BinaryProtocolCodec().encodeCommand(a)),
                a);
    }

    @Test
    void completionAndEventSequencesRemainDistinctAcrossRoundTrip() {
        UUID matchId = UUID.fromString("30000000-0000-0000-0000-000000000001");
        UUID playerId = UUID.fromString("30000000-0000-0000-0000-000000000002");
        CompletionObservation observation =
                new CompletionObservation(matchId, 2, 8, 1, playerId, 6, 1200);

        MatchEvent event = MatchMessages.taskCompleted(observation, 15, CLOCK);
        MatchEvent decoded =
                new BinaryProtocolCodec().decodeEvent(new BinaryProtocolCodec().encodeEvent(event));

        assertEquals(15, decoded.seq());
        assertEquals(observation, MatchMessages.completionObservation(decoded));
        assertNotEquals(observation.seq(), decoded.seq());
        MatchEvent defaultSequence = MatchMessages.taskCompleted(observation, CLOCK);
        assertEquals(observation, MatchMessages.completionObservation(defaultSequence));
        assertEquals(observation.seq(), defaultSequence.seq());
        assertEquals(
                defaultSequence.messageId(),
                MatchMessages.taskCompleted(observation, CLOCK).messageId());
    }

    @Test
    void scoreTransactionIdsAreStableButNamespacedBySequence() {
        UUID first =
                DeterministicIds.scoreTransaction(new UUID(0, 2), 1, 7, new UUID(0, 1), "cell:0");
        UUID replay =
                DeterministicIds.scoreTransaction(new UUID(0, 2), 1, 7, new UUID(0, 1), "cell:0");
        UUID next =
                DeterministicIds.scoreTransaction(new UUID(0, 2), 1, 8, new UUID(0, 1), "cell:0");

        assertEquals(first, replay);
        assertNotEquals(first, next);
        assertEquals(5, first.version());
    }

    @Test
    void lifecycleRejectsBackwardsTransitionsAndCanResumeItsPreviousState() {
        MatchStateMachine lifecycle = new MatchStateMachine();
        lifecycle.transitionTo(MatchState.PREPARING);
        lifecycle.transitionTo(MatchState.READY);
        lifecycle.transitionTo(MatchState.ROUTING);
        lifecycle.transitionTo(MatchState.SUSPENDED);

        assertEquals(MatchState.ROUTING, lifecycle.resume().to());
        assertThrows(IllegalStateException.class, () -> lifecycle.transitionTo(MatchState.READY));
        lifecycle.transitionTo(MatchState.ABORTED);
        assertTrue(lifecycle.state().terminal());
        assertThrows(
                IllegalStateException.class, () -> lifecycle.transitionTo(MatchState.PREPARING));
    }

    @Test
    void difficultyDurationsMatchMineBingo() {
        assertEquals(900, BingoDifficulty.EASY.durationSeconds());
        assertEquals(1800, BingoDifficulty.LITE.durationSeconds());
        assertEquals(2700, BingoDifficulty.NORMAL.durationSeconds());
        assertEquals(3600, BingoDifficulty.HARD.durationSeconds());
        assertEquals(5400, BingoDifficulty.EXTREME.durationSeconds());
    }

    @Test
    void cardChangingRemixAddsTenMinutesOnce() {
        BingoVariantRules rules =
                new BingoVariantRules(
                        BingoMode.DOMINATION, BingoDifficulty.NORMAL, 1, BingoRemix.SCALE);
        assertEquals(3300, rules.dailyDurationSeconds());
    }
}
