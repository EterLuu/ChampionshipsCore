package ink.ziip.championshipscore.bingo.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.CompletionObservation;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

class BingoScoringEngineTest {
    private static final UUID MATCH_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID RED_ONE = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID RED_TWO = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID BLUE_ONE = UUID.fromString("30000000-0000-0000-0000-000000000001");

    @Test
    void completedLineWinsOverSixScatteredCellsOnBothLiveAndReplayedBoards() {
        var rules =
                new BingoScoringRules(
                        5,
                        List.of(1),
                        0,
                        0,
                        0,
                        new BingoVariantRules(
                                BingoMode.DOMINATION, BingoDifficulty.NORMAL, 1, BingoRemix.NONE));
        var source = manifest();
        var seats = Map.of(RED_ONE, 1, BLUE_ONE, 2);
        var live = new BingoScoringEngine(MATCH_ID, 1, rules, source.teams(), seats);
        var replay = new BingoScoringEngine(MATCH_ID, 1, rules, source.teams(), seats);
        var board = live.liveBoard(1, id -> id);
        for (int cell : List.of(5, 6, 11, 13, 18, 24, 0, 1, 2, 3, 4)) {
            boolean red = cell < 5;
            var decision =
                    board.complete(0, red ? 1 : 2, red ? RED_ONE : BLUE_ONE, cell, 100)
                            .orElseThrow();
            assertTrue(replay.apply(decision.observation()).accepted());
        }
        assertEquals(BingoBoard.End.WIN, board.end());
        assertEquals(6, live.score(2));
        assertEquals(5, live.score(1));
        assertEquals(1, live.result().winnerTeamId());
        assertEquals(live.result(), replay.result());
    }

    @Test
    void preservesClaimRankAndPerMemberLineAwards() {
        BingoScoringEngine engine = new BingoScoringEngine(manifest());

        ScoringDecision first = engine.apply(observation(1, 1, RED_ONE, 0, 20));
        ScoringDecision second = engine.apply(observation(2, 2, BLUE_ONE, 0, 21));
        ScoringDecision line = engine.apply(observation(3, 1, RED_ONE, 1, 22));

        assertTrue(first.accepted());
        assertEquals(0, first.claimRank());
        assertEquals(60, first.cellPoints());
        assertEquals(1, second.claimRank());
        assertEquals(50, second.cellPoints());

        assertEquals(50, line.linePointsPerMember());
        assertEquals(3, line.awards().size());
        assertEquals(220, line.teamScore());
        assertEquals(220, engine.result().teamScores().get(1));
        assertEquals(50, engine.result().teamScores().get(2));
        assertEquals(
                "4dc94c3ff47acba8fe9df3b978ede5775c22b8477f1554c9ca1361b5507c596c",
                engine.result().resultHash());
    }

    @Test
    void replayIsIdempotentAndSequenceGapsAreRejected() {
        BingoScoringEngine engine = new BingoScoringEngine(manifest());
        CompletionObservation observation = observation(1, 1, RED_ONE, 0, 20);

        ScoringDecision original = engine.apply(observation);
        assertEquals(original, engine.apply(observation));
        assertEquals(60, engine.result().teamScores().get(1));

        assertThrows(
                IllegalStateException.class, () -> engine.apply(observation(3, 1, RED_ONE, 1, 21)));
        assertThrows(
                IllegalStateException.class, () -> engine.apply(observation(1, 1, RED_ONE, 1, 21)));
    }

    @Test
    void resultHashMatchesIndependentReplay() {
        CompletionObservation first = observation(1, 1, RED_ONE, 0, 20);
        CompletionObservation second = observation(2, 2, BLUE_ONE, 0, 21);
        BingoScoringEngine worker = new BingoScoringEngine(manifest());
        BingoScoringEngine core = new BingoScoringEngine(manifest());

        worker.apply(first);
        worker.apply(second);
        core.apply(first);
        core.apply(second);

        assertEquals(worker.result(), core.result());
        assertFalse(worker.result().boardFullyClaimed());
    }

    @Test
    void resultRankingReusesLocalScoreAndCompletionTimeSemantics() {
        BingoResult result =
                new BingoResult(
                        3,
                        false,
                        Map.of(1, 60, 2, 60, 3, 0),
                        Map.of(1, 1, 2, 1, 3, 0),
                        Map.of(1, 40L, 2, 20L, 3, Long.MAX_VALUE),
                        null,
                        "hash");

        assertEquals(List.of(2, 1, 3), result.rankedTeamIds());
        assertEquals(2, result.winnerTeamId());
    }

    @Test
    void dominationLocksAClaimedCellAndSpeedrunEndsOnConfiguredLines() {
        BingoScoringEngine domination =
                new BingoScoringEngine(
                        manifest(
                                new BingoVariantRules(
                                        BingoMode.DOMINATION,
                                        BingoDifficulty.NORMAL,
                                        1,
                                        BingoRemix.NONE)));
        assertTrue(domination.apply(observation(1, 1, RED_ONE, 0, 1)).accepted());
        assertFalse(domination.apply(observation(2, 2, BLUE_ONE, 0, 2)).accepted());

        BingoScoringEngine speedrun =
                new BingoScoringEngine(
                        manifest(
                                new BingoVariantRules(
                                        BingoMode.SPEEDRUN,
                                        BingoDifficulty.NORMAL,
                                        1,
                                        BingoRemix.NONE)));
        speedrun.apply(observation(1, 1, RED_ONE, 0, 1));
        speedrun.apply(observation(2, 1, RED_ONE, 1, 2));
        assertTrue(speedrun.hasWon(1));
        assertEquals(2, speedrun.result().teamScores().get(1));
    }

    @Test
    void chainRequiresAdjacencyAndCoopSharesTheWholeCard() {
        BingoScoringEngine chain =
                new BingoScoringEngine(
                        manifest(
                                new BingoVariantRules(
                                        BingoMode.QUANTITY,
                                        BingoDifficulty.NORMAL,
                                        1,
                                        BingoRemix.CHAIN)));
        assertTrue(chain.apply(observation(1, 1, RED_ONE, 0, 1)).accepted());
        assertFalse(chain.apply(observation(2, 1, RED_ONE, 3, 2)).accepted());

        BingoScoringEngine coop =
                new BingoScoringEngine(
                        manifest(
                                new BingoVariantRules(
                                        BingoMode.POINTS,
                                        BingoDifficulty.NORMAL,
                                        1,
                                        BingoRemix.COOP)));
        coop.apply(observation(1, 1, RED_ONE, 0, 1));
        assertEquals(1, coop.result().completedCells().get(1));
        assertEquals(1, coop.result().completedCells().get(2));
        var line = coop.apply(observation(2, 2, BLUE_ONE, 1, 2));
        assertEquals(
                List.of(RED_ONE, BLUE_ONE),
                line.awards().stream().map(PlayerAward::playerId).toList());
        assertEquals(1, coop.firstClaimCount(1));
        assertEquals(1, coop.firstClaimCount(2));
        assertFalse(coop.boardFullyClaimed());
        assertEquals(1, coop.completedLines(1));
        assertEquals(1, coop.completedLines(2));
        var duplicate = coop.apply(observation(3, 1, RED_ONE, 0, 3));
        assertFalse(duplicate.accepted());
        assertEquals(1, duplicate.completedLines());
    }

    @Test
    void multipleLinesCanCompleteOnOneCellIncludingSingleCellCards() {
        for (int width : List.of(1, 3, 5)) {
            var rules = new BingoScoringRules(width, List.of(1), 2, 2, 1);
            var engine =
                    new BingoScoringEngine(
                            MATCH_ID, 1, rules, manifest().teams(), Map.of(RED_ONE, 1));
            int center = width * width / 2;
            long seq = 0;
            for (int i = 0; i < width * width; i++) {
                if (i != center) engine.apply(observation(++seq, 1, RED_ONE, i, seq));
            }
            assertEquals(2 * width - 2, engine.completedLines(1));
            var decision = engine.apply(observation(++seq, 1, RED_ONE, center, seq));
            assertEquals(2 * width + 2, decision.completedLines());
            assertEquals(decision.completedLines(), engine.completedLines(1));
        }
    }

    @Test
    void onlyFrozenParticipantsCanScoreAndRosterInputsAreValidated() {
        MatchManifest manifest = manifest();
        var engine =
                new BingoScoringEngine(
                        MATCH_ID,
                        1,
                        manifest.scoring(),
                        manifest.teams(),
                        Map.of(RED_ONE, 1, BLUE_ONE, 2));
        assertFalse(engine.apply(observation(1, 1, RED_TWO, 0, 1)).accepted());
        assertFalse(engine.apply(observation(2, 2, RED_ONE, 0, 2)).accepted());
        assertEquals(0, engine.score(1));
        assertEquals(0, engine.completedCount(2));
        assertTrue(engine.apply(observation(3, 1, RED_ONE, 0, 3)).accepted());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new BingoScoringEngine(
                                MATCH_ID,
                                1,
                                manifest.scoring(),
                                manifest.teams(),
                                Map.of(RED_ONE, 2)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new BingoScoringEngine(
                                MATCH_ID,
                                1,
                                manifest.scoring(),
                                List.of(manifest.teams().getFirst(), manifest.teams().getFirst()),
                                Map.of()));
    }

    private static CompletionObservation observation(
            long seq, int teamId, UUID playerId, int cellIndex, long tick) {
        return new CompletionObservation(MATCH_ID, 1, seq, teamId, playerId, cellIndex, tick);
    }

    private static MatchManifest manifest() {
        TeamSnapshot red = new TeamSnapshot(1, "red", "RED", "#ff0000", List.of(RED_ONE, RED_TWO));
        TeamSnapshot blue = new TeamSnapshot(2, "blue", "BLUE", "#0000ff", List.of(BLUE_ONE));
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                MATCH_ID,
                1,
                1_700_000_000_000L,
                "scc-bingo-1",
                MatchRunMode.EVENT,
                600,
                42,
                "config-hash",
                new BingoScoringRules(2, List.of(60, 50, 40), 50, 4, 25),
                new BingoRuntimeRules(
                        new BingoStartRules(10, 5, 6, 0, 32, 180, List.of("night_vision:1")),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(java.util.Map.of())),
                BingoDeck.shared(
                        List.of(
                                new BingoTaskSpec(
                                        0, "task-0", "item", Map.of("item", "minecraft:stone")),
                                new BingoTaskSpec(
                                        1, "task-1", "item", Map.of("item", "minecraft:dirt")),
                                new BingoTaskSpec(
                                        2, "task-2", "item", Map.of("item", "minecraft:oak_log")),
                                new BingoTaskSpec(
                                        3,
                                        "task-3",
                                        "item",
                                        Map.of("item", "minecraft:iron_ingot")))),
                List.of(red, blue),
                List.of(
                        new PlayerSnapshot(RED_ONE, "RedOne", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(RED_TWO, "RedTwo", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(BLUE_ONE, "BlueOne", ParticipantRole.PLAYER, 2)));
    }

    private static MatchManifest manifest(BingoVariantRules variant) {
        MatchManifest base = manifest();
        BingoScoringRules rules =
                new BingoScoringRules(
                        base.scoring().cardWidth(),
                        base.scoring().claimPoints(),
                        base.scoring().lineBonus(),
                        base.scoring().lineBonusMajorCount(),
                        base.scoring().lineBonusMinor(),
                        variant);
        return new MatchManifest(
                base.protocolVersion(),
                base.matchId(),
                base.epoch(),
                base.createdAtEpochMilli(),
                base.workerId(),
                MatchRunMode.DAILY,
                base.durationSeconds(),
                base.cardSeed(),
                base.configHash(),
                rules,
                base.runtimeRules(),
                base.deck(),
                base.teams(),
                base.participants());
    }
}
