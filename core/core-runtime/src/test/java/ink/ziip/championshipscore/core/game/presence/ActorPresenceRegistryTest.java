package ink.ziip.championshipscore.core.game.presence;

import static ink.ziip.championshipscore.core.game.presence.ActorPresence.Role.*;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;

import org.junit.jupiter.api.Test;

import java.util.*;

class ActorPresenceRegistryTest {
    private final ActorPresenceRegistry actors = new ActorPresenceRegistry();
    private final UUID id = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final GameTypeEnum game = GameTypeEnum.RiptideRush;

    private TestArena match(GameRunMode mode) throws Exception {
        var area = allocate(TestArena.class);
        gameMode(area, mode);
        set(area, "gameTypeEnum", game);
        return area;
    }

    private void idle(UUID player) {
        assertEquals(LOBBY_IDLE, actors.presenceOf(player).role());
        assertFalse(actors.isOccupied(player));
        assertFalse(actors.isAliveCompetitor(player));
        assertFalse(actors.isSpectating(player));
        assertNull(actors.activeMatchOf(player));
    }

    @Test
    void delayedAdmissionAndViewerRequestsCannotReopenDisposedMatches() throws Exception {
        var previous = match(GameRunMode.EVENT);
        set(previous, "disposed", true);
        assertFalse(actors.watch(id, previous));
        assertThrows(IllegalStateException.class, () -> actors.claim(previous, List.of(id), false));
        idle(id);
    }

    @Test
    void partyMigrationAndQueueCancellationCannotStealAnEditor() throws Exception {
        idle(id);
        var session = org.mockito.Mockito.mock(EditorSession.class);
        assertTrue(actors.enterEditor(id, session));
        assertSame(session, actors.presenceOf(id).editor());
        assertEquals(EDITOR, actors.presenceOf(id).role());
        assertFalse(actors.queue(List.of(other, id), game));
        idle(other);
        assertFalse(actors.watch(id, match(GameRunMode.EVENT)));
        actors.exitEditor(id, org.mockito.Mockito.mock(EditorSession.class));
        assertTrue(actors.isOccupied(id));
        actors.exitEditor(id, session);
        idle(id);
        assertTrue(actors.queue(List.of(other, id), game));
        assertTrue(actors.queue(List.of(other, id), GameTypeEnum.AceRace));
        actors.leaveQueue(id, game);
        assertSame(GameTypeEnum.AceRace, actors.presenceOf(id).queuedGame());
        actors.leaveQueue(id, GameTypeEnum.AceRace);
        idle(id);
        assertEquals(Set.of(other), actors.queuedPlayers());
    }

    @Test
    void dailyClaimRollbackRestoresQueueAndCommitPreservesRoster() throws Exception {
        var area = match(GameRunMode.DAILY);
        assertTrue(actors.queue(List.of(id), game));
        var before = actors.claim(area, List.of(id), false);
        assertTrue(actors.isAliveCompetitor(id));
        actors.release(area, List.of(id), false, before);
        assertEquals(DAILY_QUEUED, actors.presenceOf(id).role());
        actors.claim(area, List.of(id), false);
        actors.leaveQueue(id, game);
        assertSame(area, actors.activeMatchOf(id));
        assertFalse(actors.watch(id, area));
        assertFalse(actors.enterEditor(id, org.mockito.Mockito.mock(EditorSession.class)));
        actors.release(area, List.of(id), false, Map.of());
        idle(id);
    }

    @Test
    void eliminationAndRespawnRetainTheMatchAndRejectStaleCallbacks() throws Exception {
        var first = match(GameRunMode.GAME);
        var second = match(GameRunMode.GAME);
        actors.claim(first, List.of(id), false);
        var original = actors.presenceOf(id);
        assertEquals(COMPETITOR_ALIVE, original.role());
        assertFalse(original.leaveOnDisconnect());
        assertTrue(actors.sideline(id, first, SidelineReason.ELIMINATED));
        assertEquals(COMPETITOR_SPECTATING, actors.presenceOf(id).role());
        assertEquals(COMPETITOR_ALIVE, original.role());
        assertSame(first, actors.activeMatchOf(id));
        assertTrue(actors.isSpectating(id));
        assertFalse(actors.isAliveCompetitor(id));
        assertFalse(actors.returnToField(id, second));
        assertTrue(actors.returnToField(id, first));
        assertTrue(actors.isAliveCompetitor(id));
        assertFalse(actors.isSpectating(id));
        assertThrows(
                IllegalStateException.class, () -> actors.claim(second, List.of(other, id), false));
        idle(other);
        actors.release(first, List.of(id), false, Map.of());
        actors.claim(second, List.of(id), false);
        assertFalse(actors.sideline(id, first, SidelineReason.ELIMINATED));
        actors.dispose(first);
        assertSame(second, actors.activeMatchOf(id));
    }

    @Test
    void reasonFollowsTheLatestOutcomeAndNeverChangesTheRole() throws Exception {
        var area = match(GameRunMode.EVENT);
        actors.claim(area, List.of(id, other), false);
        assertNull(actors.presenceOf(id).sideline());
        assertThrows(NullPointerException.class, () -> actors.sideline(id, area, null));
        for (var reason : SidelineReason.values()) {
            assertTrue(actors.sideline(id, area, reason));
            assertEquals(reason, actors.presenceOf(id).sideline());
            assertEquals(COMPETITOR_SPECTATING, actors.presenceOf(id).role());
            assertTrue(actors.isExcludedFromGameplay(id));
        }
        actors.returnToField(id, area);
        assertNull(actors.presenceOf(id).sideline());

        // A settled round leaves nobody eliminated. The player waits for the next one.
        actors.sideline(id, area, SidelineReason.ELIMINATED);
        actors.release(area, List.of(id, other), true, Map.of());
        assertEquals(SidelineReason.WAITING, actors.presenceOf(id).sideline());
        assertNull(actors.presenceOf(other).sideline());
        var next = match(GameRunMode.EVENT);
        actors.claim(next, List.of(id), false);
        assertEquals(SidelineReason.WAITING, actors.presenceOf(id).sideline());
    }

    @Test
    void guestsHaveNoReasonAndCannotBeGivenOne() throws Exception {
        var area = match(GameRunMode.EVENT);
        actors.watch(id, area);
        assertTrue(actors.isSpectating(id));
        assertNull(actors.presenceOf(id).sideline());
        assertFalse(actors.sideline(id, area, SidelineReason.ELIMINATED));
        assertEquals(EXTERNAL_SPECTATOR, actors.presenceOf(id).role());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ActorPresence(
                                COMPETITOR_SPECTATING, area, null, null, null, false, null));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ActorPresence(
                                EXTERNAL_SPECTATOR,
                                area,
                                null,
                                null,
                                null,
                                false,
                                SidelineReason.WAITING));
    }

    @Test
    void eventHoldRetainsPresentationAndRollbackRestoresOriginalIdentity() throws Exception {
        var previous = match(GameRunMode.EVENT);
        var next = match(GameRunMode.EVENT);
        actors.claim(previous, List.of(id, other), false);
        actors.sideline(id, previous, SidelineReason.ELIMINATED);
        actors.release(previous, List.of(id, other), true, Map.of());
        var held = actors.presenceOf(id);
        assertEquals(HELD_INTERMISSION, held.role());
        assertTrue(actors.isOccupied(id));
        assertTrue(actors.isSpectating(id));
        assertFalse(actors.isSpectating(other));
        assertNull(actors.activeMatchOf(id));
        assertThrows(IllegalStateException.class, () -> actors.claim(next, List.of(id), true));
        var rollback = actors.claim(next, List.of(id), false);
        assertSame(next, actors.activeMatchOf(id));
        actors.release(next, List.of(id), false, rollback);
        assertSame(held, actors.presenceOf(id));
        assertTrue(actors.endEvent(GameTypeEnum.Bingo).isEmpty());
        assertEquals(Set.of(id, other), actors.endEvent(game).keySet());
        idle(id);
        idle(other);
    }

    @Test
    void externalViewerTransferDisconnectAndRejoinUseExactAdmission() throws Exception {
        var first = match(GameRunMode.EVENT);
        var second = match(GameRunMode.EVENT);
        assertTrue(actors.watch(id, first));
        var seat = actors.presenceOf(id);
        assertEquals(EXTERNAL_SPECTATOR, seat.role());
        assertSame(first, actors.activeMatchOf(id));
        assertTrue(seat.leaveOnDisconnect());
        assertTrue(actors.holdViewer(id, seat));
        assertFalse(actors.presenceOf(id).leaveOnDisconnect());
        assertTrue(actors.isSpectating(id));
        assertNull(actors.activeMatchOf(id));
        assertNull(actors.presenceOf(id).spectatorArea());
        assertTrue(actors.watch(id, second));
        assertFalse(actors.leaveViewer(id, seat));
        var connection = actors.presenceOf(id);
        assertTrue(actors.leaveViewer(id, connection));
        idle(id);
        assertTrue(actors.watch(id, second));
        assertFalse(actors.leaveViewer(id, connection));
        assertSame(second, actors.activeMatchOf(id));
        actors.dispose(second);
        idle(id);
    }

    @Test
    void disposalCleansEliminatedPlayersHoldsAndViewersWithoutClearingOtherDomains()
            throws Exception {
        var area = match(GameRunMode.TEST_EVENT);
        var queued = UUID.randomUUID();
        var viewer = UUID.randomUUID();
        actors.queue(List.of(queued), game);
        actors.watch(viewer, area);
        actors.claim(area, List.of(id, other), false);
        actors.sideline(id, area, SidelineReason.ELIMINATED);
        actors.release(area, List.of(other), true, Map.of());
        assertTrue(actors.endEvent(game).isEmpty());
        actors.dispose(area);
        idle(id);
        idle(other);
        idle(viewer);
        assertEquals(DAILY_QUEUED, actors.presenceOf(queued).role());
        actors.clear();
        idle(queued);
    }
}
