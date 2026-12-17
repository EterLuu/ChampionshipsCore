package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.*;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class ConquestSpectatorMapTest {
    @Test
    void managedToolBindsCyclesAndReleasesVirtualView() throws Exception {
        var session = allocate(ConquestSession.class);
        var slot = mock(ArenaSlot.class);
        var viewer = mock(Player.class);
        var id = UUID.randomUUID();
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var manager = plugin.getGameManager().getSpectatorManager();
        var map = mock(ConquestFloorPlan.class);
        var focus = new SpectatorFocusResolver(session);
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        set(session, "focus", focus);
        set(session, "flow", new ink.ziip.championshipscore.core.game.flow.SingleBoutFlow());
        set(session, "floorPlan", map);
        when(slot.isManagedSpectator(viewer)).thenReturn(true);
        when(viewer.getUniqueId()).thenReturn(id);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.FrostbiteConquest);
        var action = new SpectatorControlAction(4, false, false);
        try (var server = mockStatic(Bukkit.class)) {
            var phases = mock(ink.ziip.championshipscore.core.game.framework.PhaseGraph.class);
            set(session, "phases", phases);
            var a = mock(ChampionshipTeam.class);
            var b = mock(ChampionshipTeam.class);
            when(a.getColoredName()).thenReturn("A");
            when(b.getColoredName()).thenReturn("B");
            var one = UUID.randomUUID();
            var two = UUID.randomUUID();
            session.teams = List.of(a, b);
            ink.ziip.championshipscore.support.TestObjects.field(
                            ink.ziip.championshipscore.core.game.session.MatchSession.class,
                            "teams")
                    .set(session, session.teams);
            var frozenId = UUID.randomUUID();
            session.members = List.of(List.of(one, frozenId), List.of(two));
            set(session, "pendingRespawns", Map.of());
            session.round = new ConquestRound(session.members, List.of(1, 2));
            set(session.round.seat(frozenId), "state", ConquestRound.State.FROZEN);
            for (var member : List.of(one, two, frozenId)) {
                var player = mock(Player.class);
                when(player.isOnline()).thenReturn(true);
                when(player.getUniqueId()).thenReturn(member);
                server.when(() -> Bukkit.getPlayer(member)).thenReturn(player);
            }
            when(slot.isGameplayParticipant(any(Player.class))).thenReturn(true);
            var run = mock(ink.ziip.championshipscore.core.game.instance.GameRun.class);
            set(session, "run", run);
            when(run.isCurrent()).thenReturn(true);
            when(slot.activeSession()).thenReturn(session);
            when(slot.isGameplayParticipant(any(UUID.class))).thenReturn(true);
            session.showSpectatorOverlay(viewer);
            assertEquals(
                    List.of(one, two),
                    session.mapAllies(viewer).stream()
                            .map(marker -> marker.player().getUniqueId())
                            .toList());
            assertTrue(session.handleSpectatorTool(viewer, action));
            assertSame(a, focus.selected(id).team());
            assertEquals(
                    List.of(false, true),
                    session.mapAllies(viewer).stream()
                            .map(ConquestFloorPlan.AllyMarker::frozen)
                            .toList());
            assertTrue(session.handleSpectatorTool(viewer, action));
            assertSame(b, focus.selected(id).team());
            assertEquals(two, session.mapAllies(viewer).getFirst().player().getUniqueId());
            assertTrue(session.handleSpectatorTool(viewer, action));
            assertEquals(SpectatorFocus.OVERVIEW, focus.selected(id));
            verify(map, times(3)).push(viewer);

            assertEquals(Set.of(4), session.spectatorToolSlots());
            verify(map).equipSpectator(viewer);
            when(slot.isManagedSpectator(viewer)).thenReturn(false);
            assertFalse(session.handleSpectatorTool(viewer, action));
            session.clearSpectatorOverlay(viewer);
            verify(map).clearSpectator(viewer);
            assertNull(session.focus().selected(id));
            server.verify(Bukkit::getCurrentTick, atLeastOnce());
            server.verify(() -> Bukkit.getPlayer(any(UUID.class)), times(5));
            server.verifyNoMoreInteractions();
        }
    }
}
