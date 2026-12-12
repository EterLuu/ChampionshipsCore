package ink.ziip.championshipscore.api.game.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.laser.model.LaserGun;
import ink.ziip.championshipscore.api.game.lasershowdown.model.LaserShowdownStats;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;

class LaserShowdownSettlementTest {
    @Test
    void zeroKillTeamsReceiveTheirRankAwardInEveryMode() throws Exception {
        for (GameRunMode mode : List.of(GameRunMode.EVENT, GameRunMode.GAME, GameRunMode.DAILY)) {
            var area = area();
            area.awards = new HashMap<>();
            Team a = new Team(1), b = new Team(2), c = new Team(3), d = new Team(4);
            ink.ziip.championshipscore.support.TestObjects.gameMode(area, mode);
            set(area, "gameTeams", List.of(d, b, a, c));
            LaserScoreFixture.seed(area, Map.of(a, 8, b, 8, c, 2));
            area.calculatePoints();
            assertEquals(
                    Map.of(a.member, 60D, b.member, 60D, c.member, 55D, d.member, 50D),
                    area.awards,
                    mode.toString());
            assertEquals(List.of(a, b, c, d), area.getRankedTeams());
        }
    }

    @Test
    void allZeroTeamsTieAtTheFirstAwardTier() throws Exception {
        var area = area();
        area.awards = new HashMap<>();
        Team a = new Team(1), b = new Team(2);
        set(area, "gameTeams", List.of(a, b));
        LaserScoreFixture.seed(area, Map.of());
        area.calculatePoints();
        assertEquals(Map.of(a.member, 60D, b.member, 60D), area.awards);
    }

    @Test
    void lowestRankAwardStopsAtTenPoints() throws Exception {
        var area = area();
        area.awards = new HashMap<>();
        List<ChampionshipTeam> teams = new ArrayList<>();
        Map<ChampionshipTeam, Integer> kills = new HashMap<>();
        for (int i = 0; i < 14; i++) {
            var team = new Team(i);
            teams.add(team);
            kills.put(team, 13 - i);
        }
        set(area, "gameTeams", teams);
        LaserScoreFixture.seed(area, kills);
        area.calculatePoints();
        assertEquals(14, area.awards.size());
        assertEquals(10D, area.awards.get(((Team) teams.getLast()).member));
    }

    @Test
    void departingPlayerDropsPersonalCountersButLeavesTeamResultsAndExistingSnapshotsIntact() {
        var team = new Team(1);
        var player = team.member;
        var scores = new LaserShowdownScores();
        scores.life(player, LaserGun.RIFLE);
        scores.hit(player, true);
        scores.hit(player, false);
        assertEquals(1, scores.elimination(player, team));
        var first = scores.snapshot(player);
        scores.hit(player, true);
        scores.life(player, LaserGun.SMG);
        assertEquals(3, scores.snapshot(player).enemyHits());
        scores.remove(player);
        assertEquals(0, scores.individual(player));
        assertEquals(1, scores.score(team));
        assertEquals(new LaserShowdownStats(1, 1, 2, 1, 0, 1, 0, 0, 0), first);
        assertEquals(new LaserShowdownStats(1, 0, 0, 0, 0, 0, 0, 0, 0), scores.snapshot(player));
    }

    private static Area area() throws ReflectiveOperationException {
        var area = allocate(Area.class);
        set(
                area,
                "audience",
                new ink.ziip.championshipscore.api.game.instance.GameAudience(area) {
                    @Override
                    public void message(String message) {}
                });
        return area;
    }

    private static class Area extends LaserShowdownTeamArea {
        Map<UUID, Double> awards;

        private Area() {
            super(null, null);
        }

        @Override
        public void addPlayerPoints(UUID id, double amount) {
            awards.merge(id, amount, Double::sum);
        }

        @Override
        public String getTeamPointsRank() {
            return "rank";
        }
    }

    private static class Team extends ChampionshipTeam {
        final UUID member = UUID.randomUUID();

        Team(int id) {
            super(id, "team" + id, "white", "#ffffff", null);
        }

        @Override
        public Set<UUID> getMembers() {
            return Set.of(member);
        }
    }
}
