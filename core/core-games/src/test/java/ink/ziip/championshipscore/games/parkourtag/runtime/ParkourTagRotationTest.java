package ink.ziip.championshipscore.games.parkourtag.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.schedule.FormalRoundFixture;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.*;

class ParkourTagRotationTest {
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
    private final ChampionshipTeam blue = team(1, a, b);
    private final ChampionshipTeam red = team(2, c);

    @Test
    void togetherAcrossCopiesAndFreshOnReopeningTheSameScoreEntry() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var game = GameTypeEnum.ParkourTag;
        var series = new FormalRoundFixture(plugin, game);
        var manager = plugin.getScheduleManager();
        var first = series.round(1);
        var rotation =
                manager.roundHistory(
                        game, first, ParkourTagRotation.class, () -> new ParkourTagRotation(1));
        var match = new ParkourTagMatch(1, blue, red, null, rotation);
        match.setRightAreaChaser(a);
        match.assignChasers();
        match.assignChasers();
        assertEquals(0, rotation.remaining(a));
        assertEquals(0, rotation.remaining(c));
        assertTrue(rotation.reveal(blue, 0L));
        var next = series.round(2);
        assertThrows(
                IllegalStateException.class,
                () ->
                        manager.roundHistory(
                                game,
                                first,
                                ParkourTagRotation.class,
                                () -> new ParkourTagRotation(1)));
        var same =
                manager.roundHistory(
                        game, next, ParkourTagRotation.class, () -> fail("lost history"));
        assertFalse(same.reveal(blue, 1L));
        assertTrue(same.reveal(red, 1L));
        assertFalse(same.reveal(blue, 199L));
        assertTrue(same.reveal(blue, 200L));
        var otherCopy = new ParkourTagMatch(0, blue, team(3, UUID.randomUUID()), null, same);
        otherCopy.setRightAreaChaser(a);
        otherCopy.assignChasers();
        assertEquals(b, otherCopy.getRightAreaChaser());
        var fresh =
                manager.roundHistory(
                        game,
                        series.reopen(),
                        ParkourTagRotation.class,
                        () -> new ParkourTagRotation(1));
        assertEquals(1, fresh.remaining(a));
        assertTrue(fresh.reveal(blue, 2L));
        assertThrows(
                IllegalStateException.class,
                () ->
                        manager.roundHistory(
                                game,
                                next,
                                ParkourTagRotation.class,
                                () -> new ParkourTagRotation(1)));
    }

    @Test
    void missingChaserNeverConsumesOpponentsTurnOrCreatesAFakePlayer() {
        assertTrue(ParkourTagRotation.covers(blue, 8, 4));
        assertTrue(ParkourTagRotation.covers(blue, 9, 4));
        var rotation = new ParkourTagRotation(1);
        rotation.record(c);
        var match = new ParkourTagMatch(0, blue, red, null, rotation);
        assertThrows(IllegalStateException.class, match::assignChasers);
        assertEquals(1, rotation.remaining(a));
        assertEquals(1, rotation.remaining(b));
        assertNull(match.getRightAreaChaser());
        assertNull(match.getLeftAreaChaser());
    }

    @Test
    void revealCooldownSecondsRoundsUpAndClearsAfterTenSeconds() {
        var rotation = new ParkourTagRotation(1);
        assertEquals(0, rotation.revealCooldownSeconds(blue, 0L));
        assertTrue(rotation.reveal(blue, 0L));
        assertEquals(10, rotation.revealCooldownSeconds(blue, 1L));
        assertEquals(6, rotation.revealCooldownSeconds(blue, 81L));
        assertEquals(1, rotation.revealCooldownSeconds(blue, 199L));
        assertEquals(0, rotation.revealCooldownSeconds(blue, 200L));
    }

    private static ChampionshipTeam team(int id, UUID... players) {
        return new ChampionshipTeam(id, "t" + id, "RED", "#ff0000", Set.of(players), null) {};
    }

    @Test
    void relaxedQuotaFollowsActiveMatchesAndRosterSize() {
        for (int size = 1; size <= 4; size++) {
            var team =
                    team(
                            1,
                            java.util.stream.Stream.generate(UUID::randomUUID)
                                    .limit(size)
                                    .toArray(UUID[]::new));
            for (int rounds : List.of(4, 7, 9)) {
                var rotation = new ParkourTagRotation(4);
                rotation.configure(team, rounds);
                for (var id : team.getMembers())
                    assertEquals(Math.max(4, Math.ceilDiv(rounds, size)), rotation.remaining(id));
                for (int i = 0; i < rounds; i++) rotation.record(rotation.candidate(team, null));
            }
        }
    }

    @Test
    void soloOrOnlyConnectedChaserClearsBothCagesAtZeroExactlyOnce() {
        var match = new ParkourTagMatch(0, blue, red, null, new ParkourTagRotation(4));
        match.setRightAreaChaser(b);
        match.assignChasers(Set.of(a, c));
        assertEquals(a, match.getRightAreaChaser());
        assertTrue(match.getRightTeamEscapees().isEmpty());
        assertTrue(match.getLeftTeamEscapees().isEmpty());
        assertEquals(List.of(blue, red), match.updateTeamSurviveTimes(0));
        assertTrue(match.cleared());
        assertEquals(0, match.getRightTeamSurviveTime());
        assertEquals(0, match.getLeftTeamSurviveTime());
        assertTrue(match.updateTeamSurviveTimes(1).isEmpty());
        for (var id : Set.of(a, c)) {
            assertEquals(80, match.clearPoints(id, 0, 60, 80));
            assertEquals(0, match.clearPoints(id, 0, 60, 80));
        }
    }
}
