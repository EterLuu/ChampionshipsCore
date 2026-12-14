package ink.ziip.championshipscore.api.rank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class RankManagerTest {
    private static final UUID LEFT = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID SUBSTITUTE = UUID.fromString("00000000-0000-4000-8000-00000000000b");
    private static final UUID STAYER = UUID.fromString("00000000-0000-4000-8000-00000000000c");
    private static final UUID BLUE = UUID.fromString("00000000-0000-4000-8000-00000000000d");

    private static final ChampionshipArchiveBuilder.ArchiveTeam RED_TEAM =
            new ChampionshipArchiveBuilder.ArchiveTeam(
                    1, "红队", Map.of(SUBSTITUTE, "SubPlayer", STAYER, "Stayer"), Set.of(SUBSTITUTE));
    private static final ChampionshipArchiveBuilder.ArchiveTeam BLUE_TEAM =
            new ChampionshipArchiveBuilder.ArchiveTeam(
                    2, "蓝队", Map.of(BLUE, "BluePlayer"), Set.of());

    @Test
    void resolvesOneBasedConfiguredRoundsAndRejectsOutOfRangeRounds() {
        List<Double> multipliers = List.of(0.75D, 1D, 2.25D);

        assertEquals(0D, RankStandings.configuredPointMultiple(0, multipliers));
        assertEquals(0.75D, RankStandings.configuredPointMultiple(1, multipliers));
        assertEquals(1D, RankStandings.configuredPointMultiple(2, multipliers));
        assertEquals(2.25D, RankStandings.configuredPointMultiple(3, multipliers));
        assertEquals(0D, RankStandings.configuredPointMultiple(4, multipliers));
    }

    @Test
    void substituteSwapExportsWhoActuallyPlayedAndKeepsDepartedPointsInTeamTotals() {
        ChampionshipArchiveSnapshot snapshot =
                build(
                        Map.of(GameTypeEnum.BattleBox, 1, GameTypeEnum.TNTRun, 2),
                        List.of(
                                entry(1, LEFT, "LeftPlayer", 1, "红队", GameTypeEnum.BattleBox, 10),
                                entry(2, STAYER, "Stayer", 1, "红队", GameTypeEnum.BattleBox, 5),
                                entry(3, BLUE, "BluePlayer", 2, "蓝队", GameTypeEnum.BattleBox, 3),
                                entry(4, SUBSTITUTE, "SubPlayer", 1, "红队", GameTypeEnum.TNTRun, 7),
                                // Zero-point participation rows.
                                entry(5, STAYER, "Stayer", 1, "红队", GameTypeEnum.TNTRun, 0),
                                entry(6, BLUE, "BluePlayer", 2, "蓝队", GameTypeEnum.TNTRun, 0)),
                        new ArrayList<>());

        assertEquals(
                List.of(
                        new ChampionshipArchiveSnapshot.ArchiveGame("BattleBox", 1),
                        new ChampionshipArchiveSnapshot.ArchiveGame("TNTRun", 2)),
                snapshot.games());
        ChampionshipArchiveSnapshot.TeamScore red = snapshot.teams().getFirst();
        assertEquals("红队", red.name());
        assertEquals(1, red.rank());
        assertEquals(22D, red.totalScore());
        assertEquals(
                List.of(15D, 7D), red.gameScores().stream().map(score -> score.score()).toList());
        ChampionshipArchiveSnapshot.TeamScore blue = snapshot.teams().get(1);
        assertEquals(2, blue.rank());
        assertEquals(
                List.of(3D, 0D), blue.gameScores().stream().map(score -> score.score()).toList());

        ChampionshipArchiveSnapshot.PlayerScore left = player(snapshot, LEFT);
        assertEquals("LeftPlayer", left.name());
        assertEquals("红队", left.teamName());
        assertFalse(left.isSubstitute());
        assertEquals(10D, left.totalScore());
        assertEquals(List.of("BattleBox"), gameKeys(left));

        ChampionshipArchiveSnapshot.PlayerScore substitute = player(snapshot, SUBSTITUTE);
        assertTrue(substitute.isSubstitute());
        assertEquals(List.of("TNTRun"), gameKeys(substitute));
        assertEquals(2, substitute.gameScores().getFirst().sortOrder());

        ChampionshipArchiveSnapshot.PlayerScore stayer = player(snapshot, STAYER);
        assertEquals(List.of("BattleBox", "TNTRun"), gameKeys(stayer));
        assertEquals(0D, stayer.gameScores().get(1).score());
        assertEquals(4, snapshot.players().size());
    }

    @Test
    void zeroPointParticipantIsExportedWithTheGameTheyPlayed() {
        ChampionshipArchiveSnapshot snapshot =
                build(
                        Map.of(GameTypeEnum.Bingo, 1),
                        List.of(entry(1, BLUE, "BluePlayer", 2, "蓝队", GameTypeEnum.Bingo, 0)),
                        new ArrayList<>());
        ChampionshipArchiveSnapshot.PlayerScore blue = player(snapshot, BLUE);
        assertEquals(0D, blue.totalScore());
        assertEquals(List.of("Bingo"), gameKeys(blue));
        assertEquals(1, snapshot.players().size());
        // Every team still lists every started game.
        assertEquals(1, snapshot.teams().get(1).gameScores().size());
    }

    @Test
    void renumbersStartedGamesAndWeightsWithTheStoredRound() {
        ChampionshipArchiveSnapshot snapshot =
                build(
                        Map.of(
                                GameTypeEnum.TNTRun,
                                5,
                                GameTypeEnum.Bingo,
                                2,
                                GameTypeEnum.Dodgebolt,
                                3),
                        List.of(
                                entry(1, STAYER, "Stayer", 1, "红队", GameTypeEnum.Bingo, 10),
                                entry(2, STAYER, "Stayer", 1, "红队", GameTypeEnum.TNTRun, 1),
                                entry(3, STAYER, "Stayer", 1, "红队", GameTypeEnum.Dodgebolt, 50),
                                entry(4, STAYER, "Stayer", 1, "红队", GameTypeEnum.AceRace, 99)),
                        new ArrayList<>(),
                        (entry, order) -> entry.getPoints() * order);

        assertEquals(
                List.of(
                        new ChampionshipArchiveSnapshot.ArchiveGame("Bingo", 1),
                        new ChampionshipArchiveSnapshot.ArchiveGame("TNTRun", 2)),
                snapshot.games());
        ChampionshipArchiveSnapshot.PlayerScore stayer = player(snapshot, STAYER);
        assertEquals(25D, stayer.totalScore());
        assertEquals(
                List.of(1, 2),
                stayer.gameScores().stream().map(score -> score.sortOrder()).toList());
        assertEquals(25D, snapshot.teams().getFirst().totalScore());
    }

    @Test
    void resolvesRecreatedTeamsByNameAndSkipsUnknownTeamsWithAWarning() {
        UUID ghost = UUID.randomUUID();
        List<String> warnings = new ArrayList<>();
        ChampionshipArchiveSnapshot snapshot =
                build(
                        Map.of(GameTypeEnum.Bingo, 1),
                        List.of(
                                entry(1, LEFT, null, 99, "红队", GameTypeEnum.Bingo, 4),
                                entry(2, ghost, "Ghost", 98, "Gone", GameTypeEnum.Bingo, 8)),
                        warnings);

        assertEquals(4D, snapshot.teams().getFirst().totalScore());
        ChampionshipArchiveSnapshot.PlayerScore left = player(snapshot, LEFT);
        assertEquals("红队", left.teamName());
        // No username on the row and not in the current roster: fall back to the UUID.
        assertEquals(LEFT.toString(), left.name());
        assertTrue(
                snapshot.players().stream()
                        .noneMatch(player -> player.uuid().equals(ghost.toString())));
        assertTrue(warnings.stream().anyMatch(warning -> warning.contains("Gone")));
        assertTrue(warnings.stream().anyMatch(warning -> warning.contains(ghost.toString())));
    }

    @Test
    void playerTeamFollowsTheirLatestGame() {
        ChampionshipArchiveSnapshot snapshot =
                build(
                        Map.of(GameTypeEnum.BattleBox, 1, GameTypeEnum.TNTRun, 2),
                        List.of(
                                entry(1, BLUE, "OldName", 1, "红队", GameTypeEnum.BattleBox, 2),
                                entry(2, BLUE, "BluePlayer", 2, "蓝队", GameTypeEnum.TNTRun, 3)),
                        new ArrayList<>());
        ChampionshipArchiveSnapshot.PlayerScore blue = player(snapshot, BLUE);
        assertEquals("蓝队", blue.teamName());
        assertEquals("BluePlayer", blue.name());
        assertEquals(5D, blue.totalScore());
        assertEquals(2D, snapshot.teams().get(1).totalScore());
    }

    private static ChampionshipArchiveSnapshot build(
            Map<GameTypeEnum, Integer> order,
            List<PlayerPointEntry> entries,
            List<String> warnings) {
        return build(order, entries, warnings, (entry, storedOrder) -> entry.getPoints());
    }

    private static ChampionshipArchiveSnapshot build(
            Map<GameTypeEnum, Integer> order,
            List<PlayerPointEntry> entries,
            List<String> warnings,
            ChampionshipArchiveBuilder.ArchiveWeighting weighting) {
        return ChampionshipArchiveBuilder.build(
                order, List.of(RED_TEAM, BLUE_TEAM), entries, weighting, warnings::add);
    }

    private static PlayerPointEntry entry(
            int id,
            UUID uuid,
            String username,
            int teamId,
            String team,
            GameTypeEnum game,
            double points) {
        return PlayerPointEntry.builder()
                .id(id)
                .uuid(uuid)
                .username(username)
                .teamId(teamId)
                .team(team)
                .game(game)
                .points(points)
                .valid(1)
                .build();
    }

    private static ChampionshipArchiveSnapshot.PlayerScore player(
            ChampionshipArchiveSnapshot snapshot, UUID uuid) {
        return snapshot.players().stream()
                .filter(player -> player.uuid().equals(uuid.toString()))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> gameKeys(ChampionshipArchiveSnapshot.PlayerScore player) {
        return player.gameScores().stream().map(score -> score.gameKey()).toList();
    }
}
