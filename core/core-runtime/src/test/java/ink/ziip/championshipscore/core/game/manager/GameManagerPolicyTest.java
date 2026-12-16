package ink.ziip.championshipscore.core.game.manager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class GameManagerPolicyTest {
    @Test
    void lifecycleStagesControlStoppingAndSpectatorAccess() {
        record Policy(
                GameStageEnum stage, boolean stoppable, boolean spectator, boolean administrator) {}
        var policies =
                List.of(
                        new Policy(GameStageEnum.WAITING, false, false, true),
                        new Policy(GameStageEnum.LOADING, true, false, true),
                        new Policy(GameStageEnum.PREPARATION, true, true, true),
                        new Policy(GameStageEnum.COUNTDOWN, true, true, true),
                        new Policy(GameStageEnum.PROGRESS, true, true, true),
                        new Policy(GameStageEnum.STOPPING, true, false, false),
                        new Policy(GameStageEnum.END, false, false, false));
        assertEquals(
                List.of(GameStageEnum.values()), policies.stream().map(Policy::stage).toList());
        for (var policy : policies) {
            String stage = policy.stage().name();
            assertEquals(
                    policy.stoppable(),
                    GameManager.isStoppableStage(policy.stage()),
                    stage + " stop");
            assertEquals(
                    policy.spectator(),
                    GameManager.isSpectatingStageAllowed(policy.stage(), false),
                    stage + " spectator");
            assertEquals(
                    policy.administrator(),
                    GameManager.isSpectatingStageAllowed(policy.stage(), true),
                    stage + " admin");
        }
    }

    @Test
    void strictRosterRestrictionOnlyAppliesOutsideDailyMode() {
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(false, false));
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(false, true));
        assertTrue(GameManager.shouldEnforceStrictSpectatorRule(true, false));
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(true, true));
    }

    @Test
    void strictRosterOnlyAllowsUnassignedViewersAtFinaleOrAfterSixGames() {
        for (int completed = 0; completed <= 7; completed++) {
            assertEquals(
                    completed >= 6,
                    GameManager.permitsStrictTarget(false, completed, GameTypeEnum.BattleBox));
            assertTrue(GameManager.permitsStrictTarget(false, completed, GameTypeEnum.Dodgebolt));
            assertFalse(GameManager.permitsStrictTarget(true, completed, GameTypeEnum.Dodgebolt));
        }
    }

    @Test
    void strictEntryFiltersBothCommandsAndMenuAndHonorsReservations() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getConfigurationManager()
                        .getCCConfig()
                        .snapshot()
                        .gameplay()
                        .strictSpectatorRule())
                .thenReturn(true);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(plugin.getTeamManager().getTeamByPlayer(player))
                .thenReturn(mock(ChampionshipTeam.class));
        var games = mock(GameManager.class, CALLS_REAL_METHODS);
        TestObjects.set(games, "plugin", plugin);
        var registry = new ParticipantFixture(games);
        var target = mock(ArenaSlot.class);
        when(target.getParticipantUniqueIds()).thenReturn(Set.of(UUID.randomUUID()));
        when(target.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        var spawn = mock(Location.class);
        when(spawn.getWorld()).thenReturn(mock(World.class));
        when(target.getSpectatorSpawnLocation()).thenReturn(spawn);
        doAnswer(call -> games.canJoinSpectatorArea(player, target) ? List.of(target) : List.of())
                .when(games)
                .getLiveSpectatableInstances(player);
        var ranks = plugin.getRankManager();
        for (int completed = 0; completed < 6; completed++) {
            when(ranks.getRound()).thenReturn(completed);
            when(target.getGameTypeEnum()).thenReturn(GameTypeEnum.BattleBox);
            assertFalse(games.canManuallySpectate(player));
            assertFalse(games.canJoinSpectatorArea(player, target));
            when(target.getGameTypeEnum()).thenReturn(GameTypeEnum.Dodgebolt);
            assertTrue(games.canManuallySpectate(player));
            assertTrue(games.canJoinSpectatorArea(player, target));
        }
        when(ranks.getRound()).thenReturn(6);
        when(target.getGameTypeEnum()).thenReturn(GameTypeEnum.BattleBox);
        assertTrue(games.canManuallySpectate(player));
        assertTrue(games.canJoinSpectatorArea(player, target));
        when(target.getGameTypeEnum()).thenReturn(GameTypeEnum.Dodgebolt);
        when(plugin.getScheduleManager().reservesPlayer(id, null)).thenReturn(true);
        assertFalse(games.canManuallySpectate(player));
        assertFalse(games.canJoinSpectatorArea(player, target));
        when(plugin.getScheduleManager().reservesPlayer(id, null)).thenReturn(false);
        registry.claim(target, id);
        assertFalse(games.canManuallySpectate(player));
        assertFalse(games.canJoinSpectatorArea(player, target));
    }
}
