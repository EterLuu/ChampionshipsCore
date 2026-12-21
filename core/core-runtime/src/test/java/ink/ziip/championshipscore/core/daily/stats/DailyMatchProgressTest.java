package ink.ziip.championshipscore.core.daily.stats;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;

import org.junit.jupiter.api.Test;

import java.util.*;

class DailyMatchProgressTest {
    @Test
    void bingoAwardsUseFirstCompletedLineEvenAfterAnOriginalMemberLeaves() throws Exception {
        var red = UUID.randomUUID();
        var left = UUID.randomUUID();
        var blue = UUID.randomUUID();
        var one =
                new ChampionshipTeam(-11, "red", "red", "#ff0000", Set.of(red, left), null) {
                    void leave(UUID id) {
                        assertTrue(deleteMember(id));
                    }
                };
        var two = new ChampionshipTeam(-12, "blue", "blue", "#0000ff", Set.of(blue), null) {};
        List<ChampionshipTeam> teams = List.of(one, two);
        var area = allocate(TestArena.class);
        var session =
                new DailySession(
                        UUID.randomUUID(),
                        GameTypeEnum.Bingo,
                        "area",
                        area,
                        teams,
                        Set.of(red, left, blue),
                        1L);
        var index = Map.of(0, teams.getFirst(), 1, teams.getLast());
        var scoring =
                new BingoScoringEngine(
                        session.matchId(),
                        1,
                        new BingoScoringRules(
                                5,
                                List.of(1),
                                0,
                                0,
                                0,
                                new BingoVariantRules(
                                        BingoMode.DOMINATION,
                                        BingoDifficulty.NORMAL,
                                        1,
                                        BingoRemix.NONE)),
                        List.of(
                                new TeamSnapshot(0, "red", "red", "#ff0000", List.of(red, left)),
                                new TeamSnapshot(1, "blue", "blue", "#0000ff", List.of(blue))),
                        Map.of(red, 0, left, 0, blue, 1));
        assertNull(scoring.result().winnerTeamId());
        assertTrue(
                session.progress().capture(session, Map.of(), id -> "p").stream()
                        .noneMatch(row -> row.result().won()));
        session.removePlayers(Set.of(left));
        one.leave(left);
        var board = scoring.liveBoard(5, id -> id);
        var scores = new HashMap<UUID, Double>();
        for (int cell : List.of(5, 6, 11, 13, 18, 24, 0, 1, 2, 3, 4)) {
            boolean line = cell < 5;
            var decision =
                    board.complete(0, line ? 0 : 1, line ? red : blue, cell, 100).orElseThrow();
            for (var award : decision.awards())
                scores.merge(award.playerId(), (double) award.points(), Double::sum);
        }
        var winner = index.get(scoring.result().winnerTeamId());
        assertSame(one, winner);
        session.progress().bingoWinner(winner);
        session.progress()
                .player(red)
                .bingo(
                        scoring.completedLines(0),
                        scoring.completedCount(0),
                        scoring.firstClaimCount(0));
        var awards = session.progress().capture(session, scores, id -> "p");
        assertEquals(2, awards.size());
        var won = awards.stream().filter(a -> a.result().won()).findFirst().orElseThrow();
        assertEquals(red, won.result().uuid());
        assertEquals(1, won.result().lineCount());
        assertEquals(5, won.result().completedTasks());
        assertEquals(1, won.mapStat().wins());
        assertEquals(1, awards.stream().filter(a -> a.result().won()).count());
        assertEquals(6D, scores.get(blue));
    }

    @Test
    void eachTeamMilestoneCanBeRecordedOncePerMatch() {
        var team = new ChampionshipTeam(1, "blue", "BLUE", "#122345", Set.of(), null) {};
        var progress = new DailyMatchProgress();
        assertTrue(progress.first(team, DailyRecordType.BINGO_FIRST_LINE));
        assertFalse(progress.first(team, DailyRecordType.BINGO_FIRST_LINE));
        assertTrue(progress.first(team, DailyRecordType.BINGO_FULL_CARD));
        assertTrue(new DailyMatchProgress().first(team, DailyRecordType.BINGO_FIRST_LINE));
    }

    @Test
    void progressBelongsToASingleMatchEvenWhenMapAndTeamAreReused() throws Exception {
        var first = UUID.randomUUID();
        var left = UUID.randomUUID();
        var roster = Set.of(first, left);
        var team = new ChampionshipTeam(1, "blue", "BLUE", "#122345", roster, null) {};
        var area = allocate(TestArena.class);
        var old =
                new DailySession(
                        UUID.randomUUID(),
                        GameTypeEnum.ParkourWarrior,
                        "one",
                        area,
                        List.of(team),
                        roster,
                        1);
        var progress = old.progress();
        progress.player(first).parkour(30, true, 1000);
        progress.player(first).parkour(15, false, -1);
        progress.player(left).parkour(40, true, 900);
        old.removePlayers(Set.of(left));
        assertTrue(old.startSettlement());
        assertFalse(old.playing(first));
        var result = progress.capture(old, Map.of(first, 20D, left, 30D), id -> "Runner");
        assertEquals(1, result.size());
        var award = result.getFirst();
        assertEquals(first, award.result().uuid());
        assertEquals(30, award.mapStat().maxStars());
        assertEquals(2, award.parkour().size());
        assertEquals(1000L, award.parkour().getFirst().durationMs());

        var fresh =
                new DailySession(
                        UUID.randomUUID(),
                        GameTypeEnum.ParkourWarrior,
                        "one",
                        area,
                        List.of(team),
                        roster,
                        2);
        var results = fresh.progress().capture(fresh, Map.of(), id -> "Runner");
        assertEquals(2, results.size());
        assertTrue(
                results.stream()
                        .allMatch(a -> a.mapStat().maxStars() == 0 && a.parkour().isEmpty()));
    }
}
