package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class SpectatorFocusResolverTest {
    @Test
    void personalChoiceExpiresAndSpatialLookupUsesOnlyActiveRoster() {
        var session = mock(MatchSession.class);
        var slot = mock(ArenaSlot.class);
        when(session.slot()).thenReturn(slot);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.AceRace);
        var team = mock(ChampionshipTeam.class);
        var viewer = mock(Player.class);
        var id = UUID.randomUUID();
        var target = UUID.randomUUID();
        var runner = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(id);
        when(viewer.getLocation()).thenReturn(new Location(null, -1, 0, 0));
        when(runner.getLocation()).thenReturn(new Location(null, 11, 0, 0));
        when(runner.isOnline()).thenReturn(true);
        when(session.teams()).thenReturn(List.of(team));
        when(team.getMembers()).thenReturn(Set.of(id, target));
        when(session.contains(any())).thenReturn(true);
        when(session.focusArena(any())).thenReturn(-1);
        when(session.isGameplayParticipant(runner)).thenReturn(true);
        when(session.isGameplayParticipant(target)).thenReturn(true);
        var resolver = new SpectatorFocusResolver(session);
        try (var server = mockStatic(Bukkit.class)) {
            server.when(() -> Bukkit.getPlayer(target)).thenReturn(runner);
            assertEquals(target, resolver.resolve(viewer, true).player());
            when(viewer.getLocation()).thenReturn(new Location(null, -2, 0, 0));
            assertEquals(SpectatorFocus.OVERVIEW, resolver.resolve(viewer, true));
            assertEquals(team, resolver.resolve(viewer, false).team());
            resolver.select(id, new SpectatorFocus(-1, null, target));
            assertEquals(target, resolver.resolve(viewer, true).player());
            when(session.boutIndex()).thenReturn(1);
            assertEquals(SpectatorFocus.OVERVIEW, resolver.resolve(viewer, true));
            verify(runner, times(2)).getLocation();
        }
    }

    @Test
    void sparsePhysicalIndicesAndStationOverview() {
        var session = mock(MatchSession.class);
        var slot = mock(ArenaSlot.class);
        when(session.slot()).thenReturn(slot);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.CraftingFeast);
        var team = mock(ChampionshipTeam.class);
        var viewer = mock(Player.class);
        var id = UUID.randomUUID();
        var at = new Location(null, 8, 60, 0);
        when(viewer.getLocation()).thenReturn(at);
        when(viewer.getUniqueId()).thenReturn(id);
        when(session.focusLocations()).thenReturn(Map.of(5, at));
        when(session.stationTeam(5)).thenReturn(team);
        var resolver = new SpectatorFocusResolver(session);
        try (var server = mockStatic(Bukkit.class)) {
            assertEquals(SpectatorFocus.OVERVIEW, resolver.resolve(viewer, true));
            when(session.focusContains(5, at)).thenReturn(true);
            assertEquals(new SpectatorFocus(5, team, null), resolver.resolve(viewer, true));
            resolver.select(id, new SpectatorFocus(5, team, null));
            when(session.focusContains(5, at)).thenReturn(false);
            assertEquals(5, resolver.resolve(viewer, true).arena());
            when(session.focusLocations()).thenReturn(Map.of());
            server.when(Bukkit::getCurrentTick).thenReturn(1);
            assertEquals(SpectatorFocus.OVERVIEW, resolver.resolve(viewer, true));
        }
    }
}
