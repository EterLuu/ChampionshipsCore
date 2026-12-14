package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;

class PairedScheduleTest {
    private static List<List<ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector>>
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

    @Test
    void realAreasFeedTheSameWinAndDrawRules() throws Exception {
        var teams = List.<ChampionshipTeam>of(new TestTeam(1), new TestTeam(2));
        for (var entry :
                Map.<GameTypeEnum, Class<? extends BasePairedGameInstance>>of(
                                GameTypeEnum.BattleBox,
                                BattleBoxArea.class,
                                GameTypeEnum.LaserBox,
                                LaserBoxArea.class,
                                GameTypeEnum.ParkourTag,
                                ParkourTagArea.class)
                        .entrySet()) {
            var schedule =
                    new PairedSchedule(
                            allocate(ChampionshipsCore.class),
                            allocate(ScheduleManager.class),
                            entry.getKey());
            var area = allocate(entry.getValue());
            set(area, "rightChampionshipTeam", teams.getFirst());
            set(area, "leftChampionshipTeam", teams.getLast());
            schedule.recordFinish(area);
            set(area, "matchWinner", teams.getFirst());
            schedule.recordFinish(area);
            assertEquals(
                    Map.of(teams.getFirst(), 1.5, teams.getLast(), 0.5),
                    field(PairedSchedule.class, "standings").get(schedule));
        }
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            super(id, "team-" + id, "red", "#FFFFFF", null);
        }
    }
}
