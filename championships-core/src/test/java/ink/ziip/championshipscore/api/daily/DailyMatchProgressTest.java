package ink.ziip.championshipscore.api.daily;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.parkourwarrior.runtime.ParkourWarriorTeamArea;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;

class DailyMatchProgressTest {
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
        var area = allocate(ParkourWarriorTeamArea.class);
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
