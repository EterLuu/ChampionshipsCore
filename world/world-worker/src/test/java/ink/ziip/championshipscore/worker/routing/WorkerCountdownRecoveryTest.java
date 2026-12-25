package ink.ziip.championshipscore.worker.routing;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class WorkerCountdownRecoveryTest {
    private static Plugin plugin() {
        var plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("championshipsworldworker");
        return plugin;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void asynchronousRevivalAdmitsOnlyTheOriginalLiveConnection(boolean replaced) {
        var registry = mock(WorkerMatchRegistry.class);
        var plugin = plugin();
        when(plugin.isEnabled()).thenReturn(true);
        var listener = new WorkerListener(plugin, registry);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getServer().getPlayer(id)).thenReturn(player);
        when(player.isOnline()).thenReturn(true);
        when(player.isDead()).thenReturn(true);
        var callback = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        when(player.getScheduler().execute(eq(plugin), callback.capture(), any(), eq(1L)))
                .thenReturn(true);
        listener.onJoin(
                new org.bukkit.event.player.PlayerJoinEvent(
                        player, (net.kyori.adventure.text.Component) null));
        verify(player.spigot()).respawn();
        verify(registry, never()).onJoin(any());
        verify(player, never()).getInventory();
        if (replaced) when(player.getServer().getPlayer(id)).thenReturn(mock(Player.class));
        when(player.isDead()).thenReturn(false);
        when(player.getHealth()).thenReturn(20D);
        callback.getValue().run();
        verify(registry, times(replaced ? 0 : 1)).onJoin(player);
    }

    @Test
    void lateChannelRegistrationRefreshesOnlyTheTestConnection() {
        var registry = mock(WorkerMatchRegistry.class);
        var session = mock(WorkerMatchSession.class);
        var audience = mock(ink.ziip.championshipscore.worker.session.WorkerSessionAudience.class);
        when(session.audience()).thenReturn(audience);
        when(registry.session(any())).thenReturn(session);
        var listener = new WorkerListener(plugin(), registry);
        var player = mock(Player.class);
        var ready = new PlayerRegisterChannelEvent(player, TestTelemetryChannel.NAME);
        listener.onChannelReady(ready);
        when(session.testRun()).thenReturn(true);
        listener.onChannelReady(new PlayerRegisterChannelEvent(player, "other:channel"));
        verify(audience, never()).replayTelemetry(any());
        listener.onChannelReady(ready);
        verify(audience).replayTelemetry(player);
        when(session.testRun()).thenReturn(false);
        when(session.dailyMode()).thenReturn(true);
        listener.onChannelReady(ready);
        verify(audience, times(2)).replayTelemetry(player);

        when(session.dailyMode()).thenReturn(false);
        var botId = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(botId);
        var botChannelReady =
                new PlayerRegisterChannelEvent(player, TestTelemetryChannel.BOT_STATE_CHANNEL);
        listener.onChannelReady(botChannelReady);
        verify(audience, times(2)).replayTelemetry(player);
        when(audience.isAuthorizedBot(eq(botId), anyLong())).thenReturn(true);
        listener.onChannelReady(botChannelReady);
        verify(audience, times(3)).replayTelemetry(player);
    }

    @Test
    void belowWorldUsesExistingRecoveryOnlyBeforePlay() {
        var registry = mock(WorkerMatchRegistry.class);
        var session = mock(WorkerMatchSession.class);
        when(registry.session(any())).thenReturn(session);
        var listener = new WorkerListener(plugin(), registry);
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
