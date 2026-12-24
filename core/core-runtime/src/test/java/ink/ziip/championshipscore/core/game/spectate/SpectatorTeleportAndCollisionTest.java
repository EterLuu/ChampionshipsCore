package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.session.PresentationLease;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;

import java.util.*;

class SpectatorTeleportAndCollisionTest {
    @Test
    void directTeleportUsesStandsAndReleasesOnlyExternalAdmission() throws Exception {
        var games = mock(GameManager.class);
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var presence = new ActorPresenceRegistry();
        when(games.presence()).thenReturn(presence);
        var manager = spy(new SpectatorManager(plugin, games));
        set(manager, "loaded", true);
        set(manager, "routes", new SpectatorRouting(plugin, games, manager));
        var arena = mock(ArenaSlot.class);
        var world = mock(World.class);
        var lobby = mock(World.class);
        when(world.getName()).thenReturn("court");
        when(lobby.getName()).thenReturn("lobby");
        var stands = new Location(world, 4, 85, 4);
        var court = new Location(world, 4, 72, 4);
        var outside = new Location(lobby, 0, 65, 0);
        var viewer = mock(Player.class);
        var id = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(id);
        when(arena.getGameTypeEnum()).thenReturn(GameTypeEnum.Dodgebolt);
        when(arena.getRunMode()).thenReturn(GameRunMode.EVENT);
        when(arena.getSpectatorSpawnLocation()).thenReturn(stands);
        when(arena.isSpectatorLocationAllowed(stands)).thenReturn(true);
        when(arena.eventWorlds()).thenReturn(Set.of("court"));
        doReturn(List.of(arena)).when(games).getSpectatableInstances();
        when(games.canJoinSpectatorArea(viewer, arena)).thenReturn(true);
        doNothing().when(manager).prepareExternal(viewer);
        doNothing().when(manager).releaseExternal(viewer, arena);
        try (var server = mockStatic(Bukkit.class)) {
            server.when(() -> Bukkit.getPlayer(id)).thenReturn(viewer);
            var tp =
                    new PlayerTeleportEvent(
                            viewer, outside, court, PlayerTeleportEvent.TeleportCause.COMMAND);
            tp.setCancelled(true);
            manager.guardTeleport(tp);
            assertEquals(court, tp.getTo());
            assertFalse(manager.isGameSpectator(id));
            tp.setCancelled(false);
            manager.guardTeleport(tp);
            assertEquals(stands, tp.getTo());
            assertEquals(stands, manager.defaultDestination(viewer, arena));
            manager.arrived(viewer, tp.getTo());
            assertSame(arena, manager.areaOf(id));
            verify(manager).prepareExternal(viewer);
            when(viewer.getGameMode()).thenReturn(GameMode.SPECTATOR);
            manager.arrived(viewer, stands);
            manager.arrived(viewer, outside);
            assertFalse(manager.isGameSpectator(id));
            verify(manager).releaseExternal(viewer, arena);
            presence.claim(arena, List.of(id), false);
            manager.arrived(viewer, court);
            assertTrue(presence.isAliveCompetitor(id));
            verify(manager, times(1)).prepareExternal(viewer);
        }
    }

    @Test
    void lobbyRecoveryRepairsOnlyThePlayersRegisteredTeam() throws Exception {
        var manager = mock(TeamManager.class);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("racer");
        var roster = mock(ChampionshipTeam.class);
        var board = mock(Scoreboard.class);
        var team = mock(Team.class);
        var foreign = mock(Team.class);
        when(roster.getTeam()).thenReturn(team);
        when(manager.getTeamByPlayer(id)).thenReturn(roster);
        when(team.getOption(Team.Option.COLLISION_RULE)).thenReturn(Team.OptionStatus.ALWAYS);
        set(manager, "scoreboard", board);
        when(board.getEntryTeam("racer")).thenReturn(team, foreign);
        doCallRealMethod().when(manager).restoreLobbyCollision(player);
        manager.restoreLobbyCollision(player);
        manager.restoreLobbyCollision(player);
        verify(team).setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        verify(foreign, never()).setOption(any(), any());
    }

    @Test
    void overlappingLeasesRestoreOnlyRegisteredTeamAndRetainLobbyNever() {
        for (var original : List.of(Team.OptionStatus.ALWAYS, Team.OptionStatus.NEVER)) {
            var board = mock(Scoreboard.class);
            var team = mock(Team.class);
            when(team.getScoreboard()).thenReturn(board);
            when(team.getName()).thenReturn("one");
            when(board.getTeam("one")).thenReturn(team);
            when(team.getOption(Team.Option.COLLISION_RULE))
                    .thenReturn(original, Team.OptionStatus.NEVER);
            var a = new PresentationLease();
            var b = new PresentationLease();
            a.disableCollision(team);
            b.disableCollision(team);
            a.close();
            a.close();
            verify(team, never()).setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.ALWAYS);
            b.close();
            b.close();
            verify(team, times(original == Team.OptionStatus.ALWAYS ? 1 : 0))
                    .setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.ALWAYS);
        }
    }
}
