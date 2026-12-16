package ink.ziip.championshipscore.worker;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class WorkerCountdownRecoveryTest {
    @Test
    void lateChannelRegistrationRefreshesOnlyTheTestConnection() {
        var registry = mock(WorkerMatchRegistry.class);
        var session = mock(WorkerMatchSession.class);
        when(registry.activeSession()).thenReturn(session);
        var listener = new WorkerListener(mock(Plugin.class), registry, null);
        var player = mock(Player.class);
        var ready = new PlayerRegisterChannelEvent(player, TestTelemetryChannel.NAME);
        listener.onChannelReady(ready);
        when(session.testRun()).thenReturn(true);
        listener.onChannelReady(new PlayerRegisterChannelEvent(player, "other:channel"));
        verify(session, never()).replayTelemetry(any());
        listener.onChannelReady(ready);
        verify(session).replayTelemetry(player);
    }

    @Test
    void belowWorldUsesExistingRecoveryOnlyBeforePlay() {
        var registry = mock(WorkerMatchRegistry.class);
        var session = mock(WorkerMatchSession.class);
        when(registry.activeSession()).thenReturn(session);
        var listener = new WorkerListener(mock(Plugin.class), registry, null);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var world = mock(World.class);
        when(world.getMinHeight()).thenReturn(-64);
        var event = mock(PlayerMoveEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getTo()).thenReturn(new Location(world, 0, -70, 0));
        when(session.access(id))
                .thenReturn(
                        new WorkerParticipantAccess(
                                ParticipantRole.PLAYER, MatchState.COUNTDOWN, false, false, true),
                        new WorkerParticipantAccess(
                                ParticipantRole.PLAYER, MatchState.RUNNING, false, false, true),
                        new WorkerParticipantAccess(
                                ParticipantRole.SPECTATOR,
                                MatchState.COUNTDOWN,
                                false,
                                false,
                                true));
        listener.onFinalCountdownMove(event);
        verify(registry).recoverRespawn(player, false);
        listener.onFinalCountdownMove(event);
        listener.onFinalCountdownMove(event);
        verify(registry).recoverRespawn(player, false);
    }
}
