package ink.ziip.championshipscore.games.parkourtag.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;

class ParkourTagEliminationTest {

    @Test
    void onlyFirstWipeFindsLiveRunnersAcrossTheMirrorCourt() {
        UUID a = UUID.randomUUID(),
                b = UUID.randomUUID(),
                c = UUID.randomUUID(),
                d = UUID.randomUUID(),
                e = UUID.randomUUID();
        var right = new ChampionshipTeam(1, "r", "r", "", Set.of(a, b, c), null) {};
        var left = new ChampionshipTeam(2, "l", "l", "", Set.of(d, e), null) {};
        var match = new ParkourTagMatch(0, right, left, null, new ParkourTagRotation(4));
        match.setRightAreaChaser(a);
        match.setLeftAreaChaser(d);
        match.recordElimination(c, 3);
        assertTrue(match.updateTeamSurviveTimes(3).isEmpty());
        match.recordElimination(e, 10);
        assertEquals(
                List.of(b),
                match.updateTeamSurviveTimes(10).stream()
                        .flatMap(t -> match.mirrorSurvivors(t).stream())
                        .toList());
        assertTrue(match.updateTeamSurviveTimes(11).isEmpty());
        match.recordElimination(b, 12);
        assertEquals(List.of(right), match.updateTeamSurviveTimes(12));
        assertTrue(match.mirrorSurvivors(right).isEmpty());
    }

    @Test
    void quittingOrTaggingTwiceCannotOverwriteFirstSurvivalTimeOrAwardAnotherCatch() {
        UUID runner = UUID.randomUUID(), hunter = UUID.randomUUID();
        var right = new ChampionshipTeam(1, "r", "r", "", Set.of(runner, hunter), null) {};
        var left = new ChampionshipTeam(2, "l", "l", "", Set.of(), null) {};
        var match = new ParkourTagMatch(0, right, left, null, new ParkourTagRotation(4));
        match.setRightAreaChaser(hunter);
        assertTrue(match.recordElimination(runner, 12));
        assertFalse(match.recordElimination(runner, 59));
        assertFalse(match.recordElimination(hunter, 60));
        assertFalse(match.recordElimination(UUID.randomUUID(), 60));
        assertEquals(Map.of(runner, 12), match.getPlayerSurviveTimes());
        assertEquals(List.of(right), match.updateTeamSurviveTimes(12));
        assertTrue(match.updateTeamSurviveTimes(59).isEmpty());
        assertEquals(12, match.getRightTeamSurviveTime());
    }

    @Test
    void caughtRunnersDoNotReceiveTheSharedEnderEyeFeedback() {
        var session = mock(ParkourTagSession.class, CALLS_REAL_METHODS);
        var caught = mock(org.bukkit.entity.Player.class);
        doReturn(false).when(session).isGameplayParticipant(caught);
        session.showEnderEye(List.of(caught));
        verifyNoInteractions(caught);
    }

    @Test
    void countdownQuitLatchesZeroWithoutASecondTag() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var c = UUID.randomUUID();
        var right = new ChampionshipTeam(1, "r", "r", "", Set.of(a, b), null) {};
        var left = new ChampionshipTeam(2, "l", "l", "", Set.of(c), null) {};
        var match = new ParkourTagMatch(0, right, left, null, new ParkourTagRotation(4));
        match.setRightAreaChaser(a);
        match.setLeftAreaChaser(c);
        match.reconcileRunners(Set.of(a, c)::contains);
        match.updateTeamSurviveTimes(0);
        assertTrue(match.cleared());
        assertFalse(match.recordElimination(b, 30));
        assertEquals(Map.of(b, 0), match.getPlayerSurviveTimes());
        assertTrue(match.useFeather(a));
        assertFalse(match.useFeather(a));
        assertFalse(match.useFeather(b));
    }
}
