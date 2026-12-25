package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.gson.JsonParser;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventRoster;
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

    @Test
    void formalBotsReceiveBotStateChannelWhenTestModeIsDisabled() {
        var plugin = mock(RuntimePlugin.class);
        var server = mock(Server.class);
        var teams = mock(ink.ziip.championshipscore.api.team.TeamManager.class);
        var botTeam = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        var humanTeam = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        var area = mock(ArenaSlot.class);
        var config = mock(BaseGameConfig.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getTeamManager()).thenReturn(teams);
        when(plugin.hasOnlineFormalBots()).thenReturn(true);
        when(botTeam.isBotTeam()).thenReturn(true);
        when(humanTeam.isBotTeam()).thenReturn(false);
        when(area.getGameConfig()).thenReturn(config);
        when(config.getAreaName()).thenReturn("trial");
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.BattleBox);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        when(area.isTestRun()).thenReturn(false);

        UUID botId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        Player bot = mock(Player.class);
        Player human = mock(Player.class);
        when(bot.getUniqueId()).thenReturn(botId);
        when(bot.isOnline()).thenReturn(true);
        when(bot.getGameMode()).thenReturn(org.bukkit.GameMode.ADVENTURE);
        when(bot.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        when(bot.getName()).thenReturn("autobot00");
        when(human.getUniqueId()).thenReturn(humanId);
        when(human.isOnline()).thenReturn(true);
        when(human.getName()).thenReturn("HumanPlayer");
        when(server.getPlayer(botId)).thenReturn(bot);
        when(server.getPlayer(humanId)).thenReturn(human);
        doReturn(List.of(bot, human)).when(server).getOnlinePlayers();
        when(plugin.isFormalBot(botId)).thenReturn(true);
        when(plugin.isFormalBot(humanId)).thenReturn(false);
        when(teams.getTeamByPlayer(botId)).thenReturn(botTeam);
        when(teams.getTeamByPlayer(humanId)).thenReturn(humanTeam);

        var previous = CCConfig.TEST_ENABLED;
        try {
            CCConfig.TEST_ENABLED = false;
            TestTelemetryPublisher.lobby(plugin, "VOTING");
            TestTelemetryPublisher.publish(plugin, area, bot, 2);
            TestTelemetryPublisher.publish(plugin, area, human, 2);

            var payload = ArgumentCaptor.forClass(byte[].class);
            verify(bot, times(2))
                    .sendPluginMessage(eq(plugin), eq("cc:bot_state"), payload.capture());
            verify(bot, never()).sendPluginMessage(eq(plugin), eq("cc:test_telemetry"), any());
            verify(human, never()).sendPluginMessage(any(), anyString(), any());

            String lobbyJson = new String(payload.getAllValues().get(0), StandardCharsets.UTF_8);
            assertTrue(lobbyJson.contains("\"game\":\"event\""));
            assertTrue(lobbyJson.contains("\"phase\":\"VOTING\""));
            assertTrue(lobbyJson.contains("\"mode\":\"ADVENTURE\""));
            String matchJson = new String(payload.getAllValues().get(1), StandardCharsets.UTF_8);
            assertTrue(matchJson.contains("\"game\":\"battlebox\""));
            assertTrue(matchJson.contains("\"phase\":\"PROGRESS\""));
        } finally {
            CCConfig.TEST_ENABLED = previous;
        }
    }

    @Test
    void finalistRosterOverridesSpectatorStateUntilLobbyReturn() {
        var plugin = mock(RuntimePlugin.class);
        var server = mock(Server.class);
        var teams = mock(TeamManager.class);
        var area = mock(ArenaSlot.class);
        var config = mock(BaseGameConfig.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getTeamManager()).thenReturn(teams);
        when(plugin.hasOnlineFormalBots()).thenReturn(true);
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.Dodgebolt);
        when(area.isFormalEventRun()).thenReturn(true);
        when(area.getGameConfig()).thenReturn(config);
        when(config.getAreaName()).thenReturn("arena");
        var sides = new java.util.ArrayList<ChampionshipTeam>();
        var bots = new java.util.ArrayList<Player>();
        for (int i = 0; i < 3; i++) {
            var id = UUID.randomUUID();
            var bot = mock(Player.class);
            var team = mock(ChampionshipTeam.class);
            bots.add(bot);
            sides.add(team);
            when(bot.getUniqueId()).thenReturn(id);
            when(bot.isOnline()).thenReturn(true);
            when(bot.getGameMode()).thenReturn(org.bukkit.GameMode.ADVENTURE);
            when(bot.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
            when(team.isBotTeam()).thenReturn(true);
            when(team.getMembers()).thenReturn(java.util.Set.of(id));
            when(teams.getTeamByPlayer(id)).thenReturn(team);
            when(server.getPlayer(id)).thenReturn(bot);
            when(plugin.isFormalBot(id)).thenReturn(true);
            when(area.isManagedSpectator(bot)).thenReturn(i < 2);
        }
        doReturn(bots).when(server).getOnlinePlayers();
        var finalists = new EventRoster(sides.subList(0, 2));
        when(area.getGameTeams()).thenReturn(finalists.teams());
        TestTelemetryPublisher.schedule(
                plugin, GameTypeEnum.Dodgebolt, "arena", 1, 1, 10, finalists);
        for (var bot : bots) TestTelemetryPublisher.publish(plugin, area, bot, 1, "PROGRESS", null);
        TestTelemetryPublisher.publishFormalBotLobbyAll(plugin, "WAITING");
        for (int i = 0; i < bots.size(); i++) {
            var bytes = ArgumentCaptor.forClass(byte[].class);
            verify(bots.get(i), times(3))
                    .sendPluginMessage(eq(plugin), eq("cc:bot_state"), bytes.capture());
            var frames =
                    bytes.getAllValues().stream()
                            .map(
                                    data ->
                                            JsonParser.parseString(
                                                            new String(
                                                                    data, StandardCharsets.UTF_8))
                                                    .getAsJsonObject())
                            .toList();
            for (var frame : frames.subList(0, 2)) {
                assertTrue(frame.get("finale").getAsBoolean());
                assertEquals(i < 2, frame.get("participant").getAsBoolean());
                assertEquals(i < 2 ? "PLAYER" : "SPECTATOR", frame.get("role").getAsString());
                if (i == 2) {
                    assertEquals("WAITING", frame.get("phase").getAsString());
                    assertEquals("HELD_INTERMISSION", frame.get("stage").getAsString());
                }
            }
            assertEquals("lobby", frames.getLast().get("map").getAsString());
            assertFalse(frames.getLast().has("finale"));
            assertFalse(frames.getLast().has("participant"));
        }
    }
}
