package ink.ziip.championshipscore.games.buildmart.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.*;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartArenaMap;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class BuildMartSpectatorMapTest {
    @Test
    void managedToolBindsCyclesAndReleasesVirtualView() throws Exception {
        var session = allocate(BuildMartSession.class);
        var slot = mock(ArenaSlot.class);
        var viewer = mock(Player.class);
        var id = UUID.randomUUID();
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var manager = plugin.getGameManager().getSpectatorManager();
        var map = mock(BuildMartArenaMap.class);
        var focus = new SpectatorFocusResolver(session);
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        set(session, "focus", focus);
        set(session, "flow", new ink.ziip.championshipscore.core.game.flow.SingleBoutFlow());
        set(session, "equipmentMap", map);
        when(slot.isManagedSpectator(viewer)).thenReturn(true);
        when(viewer.getUniqueId()).thenReturn(id);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.BuildMart);
        var action = new SpectatorControlAction(4, false, false);
        try (var server = mockStatic(Bukkit.class)) {
            var red = mock(ChampionshipTeam.class);
            var blue = mock(ChampionshipTeam.class);
            var config = mock(BuildMartConfig.class);
            var hub = new org.bukkit.Location(null, 0, 90, 0);
            var left = mock(BuildMartBase.class);
            var right = mock(BuildMartBase.class);
            when(config.getHubPortalPoint()).thenReturn(hub);
            when(left.getPortalPoint()).thenReturn(new org.bukkit.Location(null, 40, 80, 0));
            when(right.getPortalPoint()).thenReturn(new org.bukkit.Location(null, -40, 80, 0));
            set(session, "teams", List.of(red, blue));
            set(session, "config", config);
            set(session, "seatByTeam", Map.of(red, 0, blue, 1));
            set(session, "baseCache", Map.of(0, left, 1, right));
            assertSame(red, focus.next(-1).team());
            assertSame(blue, focus.next(0).team());
            assertEquals(hub, focus.next(1).location());
            focus.select(id, new SpectatorFocus(1, blue, null));
            assertSame(blue, focus.resolve(viewer, true).team());
            session.showSpectatorOverlay(viewer);
            assertTrue(session.handleSpectatorTool(viewer, action));
            verify(manager).cycleLocation(viewer, slot, action);
            var inventory = new SpectatorControlAction(4, false, true);
            assertTrue(session.handleSpectatorTool(viewer, inventory));
            verify(manager).cycleLocation(viewer, slot, inventory);

            assertEquals(Set.of(4), session.spectatorToolSlots());
            verify(map).equipSpectator(viewer);
            when(slot.isManagedSpectator(viewer)).thenReturn(false);
            assertFalse(session.handleSpectatorTool(viewer, action));
            session.clearSpectatorOverlay(viewer);
            verify(map).clearSpectator(viewer);
            assertNull(session.focus().selected(id));
            server.verify(Bukkit::getCurrentTick, atLeastOnce());
            server.verifyNoMoreInteractions();
        }
    }
}
