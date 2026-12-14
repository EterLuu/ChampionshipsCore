package ink.ziip.championshipscore.api.game.parkourtag.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.FormalRoundFixture;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.TimeUnit;

class ParkourTagRotationTest {
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
    private final ChampionshipTeam blue = team(1, a, b);
    private final ChampionshipTeam red = team(2, c);

    @Test
    void togetherAcrossCopiesAndFreshOnReopeningTheSameScoreEntry() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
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
        assertTrue(same.reveal(blue, TimeUnit.SECONDS.toNanos(10)));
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
        assertFalse(ParkourTagRotation.covers(blue, 9, 4));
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
        assertEquals(6, rotation.revealCooldownSeconds(blue, TimeUnit.SECONDS.toNanos(4) + 1L));
        assertEquals(1, rotation.revealCooldownSeconds(blue, TimeUnit.SECONDS.toNanos(9) + 1L));
        assertEquals(0, rotation.revealCooldownSeconds(blue, TimeUnit.SECONDS.toNanos(10)));
    }

    private static ChampionshipTeam team(int id, UUID... players) {
        return new ChampionshipTeam(id, "t" + id, "RED", "#ff0000", Set.of(players), null) {};
    }
}
