package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;

class PairedScheduleTest {
    private static List<List<ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector>>
            roundPairs(List<ChampionshipTeam> teams) {
        return FormalPairingScheduler.roundRobin(
                teams, FormalPairingScheduler.totalRounds(teams.size()));
    }

    @Test
    void roundRobinPairsEveryTeamOncePerRoundWithoutRepeatingOpponents() {
        for (int count = 2; count <= 16; count += 2) {
            List<ChampionshipTeam> teams = new ArrayList<>();
            for (int id = 0; id < count; id++) teams.add(new TestTeam(id));
            var rounds = roundPairs(teams);
            assertEquals(Math.min(9, count - 1), rounds.size());
            Set<Set<ChampionshipTeam>> matches = new HashSet<>();
            for (var round : rounds) {
                Set<ChampionshipTeam> playing = new HashSet<>();
                assertEquals(count / 2, round.size());
                for (var pair : round) {
                    assertTrue(playing.add(pair.getTeamOne()));
                    assertTrue(playing.add(pair.getTeamTwo()));
                    assertTrue(matches.add(Set.of(pair.getTeamOne(), pair.getTeamTwo())));
                }
                assertEquals(Set.copyOf(teams), playing);
            }
        }
    }

    @Test
    void invalidTeamCountsAndRepeatedTeamsCannotCreateASchedule() {
        var team = new TestTeam(1);
        assertTrue(roundPairs(List.of()).isEmpty());
        assertTrue(roundPairs(List.of(team)).isEmpty());
        assertTrue(roundPairs(List.of(team, team)).isEmpty());
        assertTrue(roundPairs(List.of(team, new TestTeam(2), new TestTeam(3))).isEmpty());
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            super(id, "team-" + id, "red", "#FFFFFF", null);
        }
    }
}
