package ink.ziip.championshipscore.worker.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.protocol.ClockPolicy;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;

import org.junit.jupiter.api.Test;

import java.util.*;

class WorkerMatchIndexTest {
    private static WorkerMatchSession session(String slot, UUID player) {
        var manifest = mock(MatchManifest.class);
        when(manifest.slotId()).thenReturn(slot);
        when(manifest.matchId()).thenReturn(UUID.randomUUID());
        when(manifest.participants())
                .thenReturn(
                        List.of(
                                new PlayerSnapshot(
                                        player, "viewer", ParticipantRole.SPECTATOR, null)));
        var match = mock(WorkerMatchSession.class);
        when(match.manifest()).thenReturn(manifest);
        return match;
    }

    private static List<UUID> worlds() {
        return List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    @Test
    void pendingSeatsCannotBeUsedByConcurrentAdmissionsAndReleaseIsLocal() {
        var index = new WorkerMatchIndex();
        var player = UUID.randomUUID();
        var hunter = UUID.randomUUID();
        var bingo = session("bingo", player);
        var hunt = session("minehunt", hunter);
        var conflict = session("minehunt", player);
        var a = worlds();
        var b = worlds();
        assertTrue(index.reserve(bingo.manifest(), null));
        assertFalse(index.reserve(conflict.manifest(), null));
        assertFalse(index.takeSeat(player, hunt));
        assertTrue(index.reserve(hunt.manifest(), null));
        index.activate(null, bingo, a);
        assertThrows(IllegalStateException.class, () -> index.activate(null, hunt, a));
        index.activate(null, hunt, b);
        assertSame(bingo, index.player(player));
        assertSame(hunt, index.player(hunter));
        assertFalse(index.takeSeat(hunter, bingo));
        index.release(bingo);
        for (var id : a) assertNull(index.world(id));
        for (var id : b) assertSame(hunt, index.world(id));
        assertSame(hunt, index.match(hunt.manifest().matchId()));
        assertTrue(index.takeSeat(player, hunt));
        index.removeSeat(player, bingo);
        assertSame(hunt, index.player(player));
    }

    @Test
    void replacementOwnsAllThreeDimensionsAfterHandoffEvenWhenOldCleanupArrivesLate() {
        var index = new WorkerMatchIndex();
        var player = UUID.randomUUID();
        var before = session("bingo", player);
        var after = session("bingo", player);
        var ids = worlds();
        assertTrue(index.reserve(before.manifest(), null));
        index.activate(null, before, ids);
        assertTrue(index.reserve(after.manifest(), before));
        index.activate(before, after, ids);
        index.release(before);
        for (var id : ids) assertSame(after, index.world(id));
        assertSame(after, index.player(player));
        assertNull(index.match(before.manifest().matchId()));
    }

    @Test
    void elapsedClockHasNoDeadlineOrDailyWrap() {
        var manifest = mock(MatchManifest.class);
        when(manifest.clockPolicy()).thenReturn(ClockPolicy.ELAPSED);
        var clock = new WorkerMatchClock(null, null, manifest, System::nanoTime);
        assertFalse(clock.expired(0));
        assertFalse(clock.expired(Long.MAX_VALUE));
        assertEquals("100:02:03", WorkerMatchClock.elapsedText(360123));
    }

    @Test
    void revocationsSurviveRetirementButAreBounded() {
        var index = new WorkerMatchIndex();
        var id = UUID.randomUUID();
        var match = session("minehunt", id);
        index.revoke(Set.of(id));
        index.release(match);
        assertTrue(index.revoked(id));
        for (int i = 0; i < 4096; i++) index.revoke(Set.of(new UUID(0, i)));
        assertFalse(index.revoked(id));
    }
}
