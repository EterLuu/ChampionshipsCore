package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

class TestTelemetryPublisherTest {
    @Test
    void coreRequiresCurrentLeaseForEachRoleChange() {
        var plugin = mock(RuntimePlugin.class);
        var server = mock(Server.class);
        var area = mock(BaseGameInstance.class);
        var player = mock(Player.class);
        var leases = mock(TestSessionManager.class);
        var config = mock(BaseGameConfig.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getTestSessionManager()).thenReturn(leases);
        when(area.getGameConfig()).thenReturn(config);
        when(config.getAreaName()).thenReturn("arena");
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.RiptideRush);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("bot");
        when(server.getPlayer(id)).thenReturn(player);
        var enabled = CCConfig.TEST_ENABLED;
        try {
            CCConfig.TEST_ENABLED = true;
            TestTelemetryPublisher.publish(plugin, area, player, 3);
            when(leases.hasTestLease("bot")).thenReturn(true);
            CCConfig.TEST_ENABLED = false;
            TestTelemetryPublisher.publish(plugin, area, player, 3);
            verify(player, never()).sendPluginMessage(any(), anyString(), any());
            CCConfig.TEST_ENABLED = true;
            TestTelemetryPublisher.publish(plugin, area, player, 3);
            when(area.isManagedSpectator(player)).thenReturn(true);
            TestTelemetryPublisher.publish(plugin, area, player, 3);
            var bytes = ArgumentCaptor.forClass(byte[].class);
            verify(player, times(2))
                    .sendPluginMessage(eq(plugin), eq("cc:test_telemetry"), bytes.capture());
            var first = new String(bytes.getAllValues().getFirst(), StandardCharsets.UTF_8);
            assertTrue(first.contains("\"role\":\"PLAYER\""));
            assertTrue(first.contains("\"game\":\"riptide\""));
            assertTrue(
                    new String(bytes.getValue(), StandardCharsets.UTF_8)
                            .contains("\"role\":\"SPECTATOR\""));
        } finally {
            CCConfig.TEST_ENABLED = enabled;
        }
    }
}
