package ink.ziip.championshipscore.core.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.junit.jupiter.api.Test;

class FormalTickGuardTest {
    @Test
    void recognizesPlayerAndConsoleCommands() {
        for (var cmd :
                new String[] {
                    "/tick sprint 50",
                    "minecraft:tick sprint 5s",
                    " /Minecraft:Tick  RATE 70 ",
                    "tick rate"
                }) assertTrue(FormalTickGuard.changesClock(cmd));
        for (var cmd :
                new String[] {
                    "/tick query",
                    "say tick sprint",
                    "tick sprinting",
                    "tick freeze",
                    "/cc admin match"
                }) assertFalse(FormalTickGuard.changesClock(cmd));
    }

    @Test
    void cancelsBothPathsOnlyDuringProtectedActivity() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getGameManager().getStoppableInstances()).thenReturn(java.util.List.of());
        var guard = new FormalTickGuard(plugin);
        var console = mock(ServerCommandEvent.class, RETURNS_DEEP_STUBS);
        when(console.getCommand()).thenReturn("tick rate 100");
        guard.server(console);
        verify(console, never()).setCancelled(true);
        when(plugin.hasOnlineFormalBots()).thenReturn(true);
        guard.server(console);
        verify(console).setCancelled(true);
        when(plugin.hasOnlineFormalBots()).thenReturn(false);
        when(plugin.getScheduleManager().hasRunningFormalEvent()).thenReturn(true);
        var player = mock(PlayerCommandPreprocessEvent.class, RETURNS_DEEP_STUBS);
        when(player.getMessage()).thenReturn("/minecraft:tick sprint 600");
        guard.player(player);
        verify(player).setCancelled(true);
        when(plugin.getScheduleManager().hasRunningFormalEvent()).thenReturn(false);
        when(plugin.getVoteManager().isVotingOrRevealing()).thenReturn(true);
        guard.server(console);
        verify(console, times(2)).setCancelled(true);
    }
}
