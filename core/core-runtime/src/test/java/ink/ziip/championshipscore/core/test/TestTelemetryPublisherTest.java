package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

class TestTelemetryPublisherTest {
    @Test
    void coreRequiresCurrentLeaseForEachRoleChange() {
        var plugin = mock(RuntimePlugin.class);
        var server = mock(Server.class);
        var area = mock(ArenaSlot.class);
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            ink.ziip.championshipscore.spi.game.GameRunMode.class)
    void slotPublishesOnlyToLeasedConnectionsInEveryMode(
            ink.ziip.championshipscore.spi.game.GameRunMode mode) throws Exception {
        var plugin = mock(RuntimePlugin.class);
        var server = mock(Server.class);
        var leases = mock(TestSessionManager.class);
        var area =
                mock(
                        ArenaSlot.class,
                        invocation ->
                                switch (invocation.getMethod().getName()) {
                                    case "slot", "telemetryRound" -> invocation.callRealMethod();
                                    default -> RETURNS_DEFAULTS.answer(invocation);
                                });
        var field =
                ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class.getDeclaredField(
                        "plugin");
        field.setAccessible(true);
        field.set(area, plugin);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getTestSessionManager()).thenReturn(leases);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.COUNTDOWN);
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.TNTRun);
        when(area.getGameConfig()).thenReturn(mock(BaseGameConfig.class));
        when(area.getExecutionContext())
                .thenReturn(
                        ink.ziip.championshipscore.spi.game.GameExecutionContext.forRunMode(mode));
        when(area.isTestRun()).thenReturn(mode.name().startsWith("TEST"));
        var bot = mock(Player.class);
        var other = mock(Player.class);
        when(bot.getName()).thenReturn("bot");
        when(other.getName()).thenReturn("normal");
        when(leases.hasTestLease("bot")).thenReturn(true);
        for (var player : List.of(bot, other)) {
            UUID id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(server.getPlayer(id)).thenReturn(player);
        }
        var enabled = CCConfig.TEST_ENABLED;
        try {
            CCConfig.TEST_ENABLED = true;
            doCallRealMethod().when(area).publishTestState(any(Player.class));
            area.publishTestState(bot);
            area.publishTestState(other);
            var games = mock(ink.ziip.championshipscore.core.game.manager.GameManager.class);
            var spectators =
                    mock(ink.ziip.championshipscore.core.game.spectate.SpectatorManager.class);
            when(plugin.getGameManager()).thenReturn(games);
            when(games.getSpectatorManager()).thenReturn(spectators);
            when(spectators.isGameSpectator(bot.getUniqueId())).thenReturn(true);
            doReturn(List.of(bot, other)).when(server).getOnlinePlayers();
            TestTelemetryPublisher.schedule(plugin, GameTypeEnum.TNTRun, "arena", 2, 3, 17);
            var data = ArgumentCaptor.forClass(byte[].class);
            verify(bot, times(2))
                    .sendPluginMessage(eq(plugin), eq("cc:test_telemetry"), data.capture());
            var frame =
                    com.google.gson.JsonParser.parseString(
                                    new String(data.getValue(), StandardCharsets.UTF_8))
                            .getAsJsonObject();
            assertEquals("SCHEDULE_COUNTDOWN", frame.get("stage").getAsString());
            assertEquals("SPECTATOR", frame.get("role").getAsString());
            assertEquals(17, frame.get("timerRemaining").getAsInt());
            assertEquals(2, frame.get("round").getAsInt());
            assertEquals(3, frame.get("totalRounds").getAsInt());
            assertTrue(frame.get("serverTick").getAsLong() >= 0);
            verify(other, never()).sendPluginMessage(any(), anyString(), any());
        } finally {
            CCConfig.TEST_ENABLED = enabled;
        }
    }
}
