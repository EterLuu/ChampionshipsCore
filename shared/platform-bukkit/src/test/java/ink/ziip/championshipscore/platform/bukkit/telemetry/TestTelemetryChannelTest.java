package ink.ziip.championshipscore.platform.bukkit.telemetry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.gson.Gson;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

class TestTelemetryChannelTest {
    @Test
    void disabledUnleasedAndRetiredConnectionsReceiveNoBytes() {
        var player = mock(Player.class);
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        var id = UUID.randomUUID();
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(player.getUniqueId()).thenReturn(id);
        when(server.getPlayer(id)).thenReturn(player);
        send(plugin, player, true, true);
        when(player.isOnline()).thenReturn(true);
        send(plugin, player, false, true);
        send(plugin, player, true, false);
        when(server.getPlayer(id)).thenReturn(mock(Player.class));
        send(plugin, player, true, true);
        verify(player, never()).sendPluginMessage(any(), anyString(), any());
        when(server.getPlayer(id)).thenReturn(player);
        send(plugin, player, true, true);
        var data = ArgumentCaptor.forClass(byte[].class);
        verify(player).sendPluginMessage(eq(plugin), eq("cc:test_telemetry"), data.capture());
        var frame =
                new Gson()
                        .fromJson(
                                new String(data.getValue(), StandardCharsets.UTF_8),
                                TestTelemetryChannel.Frame.class);
        assertEquals(1, frame.v());
        assertEquals("bingo", frame.source());
        assertEquals("SPECTATOR", frame.role());
        assertEquals("snow ☃", frame.map());
        assertEquals(2, frame.round());
        assertTrue(frame.ts() > 0);
    }

    private static void send(Plugin plugin, Player player, boolean enabled, boolean leased) {
        TestTelemetryChannel.send(
                plugin,
                enabled,
                player,
                p -> leased,
                "bingo",
                "bingo",
                "snow ☃",
                "COUNTDOWN",
                2,
                true);
    }
}
