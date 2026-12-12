package ink.ziip.championshipscore.api.rank;

import static ink.ziip.championshipscore.api.game.model.GameTypeEnum.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

class RankStandingsTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID LEFT = new UUID(0, 3);

    private static class Team extends ChampionshipTeam {
        Team(int id, Set<UUID> members) {
            super(id, "team" + id, "red", "&c", members, null);
        }
    }

    @Test
    void fullRosterHasRanksWhileOnlyTopTenAreRendered() {
        Set<UUID> members = new HashSet<>();
        List<PlayerPointEntry> entries = new ArrayList<>();
        for (int i = 1; i <= 64; i++) {
            UUID id = new UUID(0, i);
            members.add(id);
            entries.add(entry(id, 1, Bingo, 65 - i));
        }
        var board =
                RankStandings.calculate(
                                List.of(new Team(1, members)), entries, Map.of(), false, List.of())
                        .players();

        for (int i = 1; i <= 64; i++) {
            UUID id = new UUID(0, i);
            assertEquals(i, board.ranks().get(id));
            assertEquals(65D - i, board.points(id, -1D));
            assertEquals(id, board.rows().get(i - 1).getKey());
        }
        String bar = ScoreMessages.RANK_PLAYER_BOARD_BAR;
        String row = ScoreMessages.RANK_PLAYER_BOARD_ROW;
        try {
            ScoreMessages.RANK_PLAYER_BOARD_BAR = "Top";
            ScoreMessages.RANK_PLAYER_BOARD_ROW = "%player_rank% %player% %player_point%";
            List<String> lines =
                    RankPresentation.renderPlayerBoard(
                                    board.rows(), id -> "p" + id.getLeastSignificantBits())
                            .lines()
                            .toList();
            assertEquals(11, lines.size());
            assertEquals("1 p1 64", lines.get(1));
            assertEquals("10 p10 55", lines.getLast());
        } finally {
            ScoreMessages.RANK_PLAYER_BOARD_BAR = bar;
            ScoreMessages.RANK_PLAYER_BOARD_ROW = row;
        }
    }

    @Test
    void usesRecordedTeamButCurrentRosterForIndividualScores() {
        Team red = new Team(1, Set.of(A));
        Team blue = new Team(2, Set.of(B));
        var entries =
                List.of(
                        entry(LEFT, 1, Bingo, 7),
                        entry(A, 2, Bingo, 3),
                        entry(A, 99, Bingo, 2),
                        entry(A, 1, Dodgebolt, 900),
                        entry(A, 1, DragonEggCarnival, 900),
                        entry(A, 1, SulfurSoccer, 900),
                        PlayerPointEntry.builder()
                                .uuid(A)
                                .game(Bingo)
                                .teamId(1)
                                .points(900)
                                .valid(0)
                                .build(),
                        entry(B, 2, AceRace, 50));
        var standings =
                RankStandings.calculate(
                        List.of(red, blue),
                        entries,
                        Map.of(Bingo, 2, AceRace, 3),
                        true,
                        List.of(1D, 0.5D));
        assertEquals(10D, standings.totals().get(Bingo));
        assertEquals(1500D, standings.weights().get(Bingo));
        assertEquals(5250D, standings.teams().points(red, -1D));
        assertEquals(2250D, standings.teams().points(blue, -1D));
        assertEquals(3750D, standings.players().points(A, -1D));
        assertEquals(0D, standings.players().points(B, -1D));
        assertFalse(standings.players().ranks().containsKey(LEFT));
        assertEquals(
                List.of(Map.entry(red, 7D), Map.entry(blue, 3D)),
                RankStandings.gameLeaderboard(Bingo, List.of(blue, red), entries));
    }

    @Test
    void preservesFourPlaceWeightAndRoundsOnlyFinalSum() {
        Team red = new Team(1, Set.of(A, B));
        var standings =
                RankStandings.calculate(
                        List.of(red),
                        List.of(
                                entry(A, 1, Bingo, 1),
                                entry(B, 1, Bingo, 6),
                                entry(A, 1, BattleBox, 0.00004),
                                entry(A, 1, BattleBox, 0.00004),
                                entry(B, 1, BattleBox, -0.00008)),
                        Map.of(Bingo, 1, BattleBox, 1),
                        true,
                        List.of(1D));
        assertEquals(2142.8571D, standings.weights().get(Bingo));
        assertEquals(1D, standings.weights().get(BattleBox));
        assertEquals(2142.8572D, standings.players().points(A, -1D));
        assertEquals(14999.9997D, standings.teams().points(red, -1D));
    }

    @Test
    void tiedPlayersKeepTheExistingBoardOrderAcrossTheTopTenBoundary() {
        Random random = new Random(1);
        List<ChampionshipTeam> teams = new ArrayList<>();
        Map<UUID, Double> scores = new HashMap<>();
        for (int i = 0; i < 16; i++) {
            Set<UUID> members = new HashSet<>();
            for (int j = 0; j < 4; j++) members.add(new UUID(random.nextLong(), random.nextLong()));
            Team team = new Team(i, members);
            teams.add(team);
            for (UUID member : team.getMembers()) scores.put(member, 0D);
        }
        Map<UUID, Double> previousBoard = new ConcurrentHashMap<>();
        previousBoard.putAll(scores);
        List<Map.Entry<UUID, Double>> expected = new ArrayList<>(previousBoard.entrySet());
        Collections.reverse(expected);
        var standings = RankStandings.calculate(teams, List.of(), Map.of(), false, List.of());
        assertEquals(expected, standings.players().rows());
    }

    @Test
    void subsequentRefreshDoesNotMutatePreviousBoardOrRetainRemovedTeams() {
        Team red = new Team(1, Set.of(A));
        Team blue = new Team(2, Set.of(B));
        var first =
                RankStandings.calculate(List.of(red, blue), List.of(), Map.of(), false, List.of());
        var next = RankStandings.calculate(List.of(blue), List.of(), Map.of(), false, List.of());
        assertEquals(Set.of(1, 2), Set.copyOf(first.teams().ranks().values()));
        assertEquals(Set.of(1, 2), Set.copyOf(first.players().ranks().values()));
        assertEquals(0D, first.teams().points(red, -1D));
        assertEquals(-1D, next.teams().points(red, -1D));
        assertEquals(Map.of(B, 1), next.players().ranks());
        assertEquals(Map.of(blue, 1), next.teams().ranks());
        assertThrows(UnsupportedOperationException.class, () -> first.players().rows().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> first.teams().rows().getFirst().setValue(5D));
        assertThrows(UnsupportedOperationException.class, () -> first.players().ranks().clear());
    }

    private static PlayerPointEntry entry(UUID id, int team, GameTypeEnum game, double points) {
        return PlayerPointEntry.builder()
                .uuid(id)
                .teamId(team)
                .game(game)
                .points(points)
                .valid(1)
                .build();
    }
}
