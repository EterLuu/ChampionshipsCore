package ink.ziip.championshipscore.games.parkourtag.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class ParkourTagFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final ParkourTagSession session = mock(ParkourTagSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    ParkourTagFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);
        when(event.getEntity()).thenReturn(player);
        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    void respawn() {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        callback.getValue().run();
    }

    @Test
    void cageDeathAndChaserRejoinReequipWithoutChargingACatch() throws Exception {
        var match = mock(ParkourTagMatch.class);
        set(session, "match", match);
        var spot = new Location(null, 0, 1, 2);
        when(match.cageSpawn(id)).thenReturn(spot);
        when(match.getRightAreaChaser()).thenReturn(id);
        when(match.getRightAreaChaserSpawn()).thenReturn(spot);
        doReturn(true).when(session).isChaser(player);
        doNothing().when(session).giveItemToPlayer(player);
        respawn();
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        session.handlePlayerJoin(player);
        verify(session, times(2)).giveItemToPlayer(player);
        verify(player, times(2)).teleport(spot);
        verify(session, never()).handleEscapeeQuit(player);
    }

    @Test
    void escapeeDeathRecordsLossBeforeImmediateSpectatorLanding() throws Exception {
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        doReturn(false).when(session).isChaser(player);
        doNothing().when(session).handleEscapeeQuit(player);
        var respawns =
                mock(ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait.class);
        set(session, "respawns", respawns);
        var spot = new Location(null, 4, 7, 12);
        doReturn(spot).when(session).spectatorSpawn();
        respawn();
        var order = inOrder(session, respawns);
        order.verify(session).handleEscapeeQuit(player);
        order.verify(respawns).sideline(player, SidelineReason.ELIMINATED, spot);
        verify(respawns, never()).deferSideline(any(), any(), any(), anyBoolean());
        verify(session, never()).giveItemToPlayer(player);
    }
}
