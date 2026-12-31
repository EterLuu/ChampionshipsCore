package ink.ziip.championshipscore.core.game.spectate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.support.BundledYaml;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class SpectateMenuTest {
    @Test
    void arenaRosterUsesAssignedSeatsAndBoundsLongTooltips() throws Exception {
        var active = GuiConfig.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(null, BundledYaml.load("gui.yml"));
        var match = mock(MatchSession.class);
        var teams = new ArrayList<ChampionshipTeam>();
        for (int t = 0; t < 6; t++) {
            var team = mock(ChampionshipTeam.class);
            when(team.getName()).thenReturn("Team" + t);
            when(team.getColorCode()).thenReturn("#113355");
            var entries = new ArrayList<TeamMemberEntry>();
            for (int i = 0; i < 7; i++) {
                var id = UUID.randomUUID();
                when(match.isGameplayParticipant(id)).thenReturn(i < 3);
                when(match.contains(id)).thenReturn(i != 6);
                when(match.focusArena(id)).thenReturn(i == 5 ? 7 : 2);
                entries.add(new TeamMemberEntry(i, id, "LongPlayerName" + i, t));
            }
            when(team.getTeamMemberEntries()).thenReturn(entries);
            teams.add(team);
        }
        when(match.teams()).thenReturn(teams);
        var roster =
                new SpectatorArenaRoster(
                        match,
                        id ->
                                ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole
                                        .PLAYING);
        var plain = PlainTextComponentSerializer.plainText();
        var lines = roster.lines(2).stream().map(plain::serialize).toList();
        assertEquals(10, lines.size());
        assertEquals("6 队 · 30 人 · 在场 18 人", lines.getFirst());
        assertTrue(lines.get(1).contains("Team0"));
        assertTrue(lines.get(2).contains("LongPlayerName0, LongPlayerName1"));
        assertTrue(lines.get(2).endsWith("另有 3 人"));
        assertTrue(lines.getLast().contains("另有 2 队，共 10 人"));
        assertFalse(lines.toString().contains("LongPlayerName5"));
        assertFalse(lines.toString().contains("LongPlayerName6"));
        assertTrue(plain.serialize(roster.lines(7).get(2)).contains("LongPlayerName5"));
        assertEquals("暂无已分配的选手", plain.serialize(roster.lines(0).getFirst()));
    }

    @Test
    void allSelectorsFreezeSparseCapacityAndControlsWithoutLosingDestinations() throws Exception {
        var document = BundledYaml.load("gui.yml");
        var active = GuiConfig.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(null, document);
        for (var screen :
                List.of(
                        MenuId.SPECTATOR_VENUE_SELECTOR,
                        MenuId.SPECTATOR_SUB_ARENA_SELECTOR,
                        MenuId.SPECTATOR_BUILD_MART_SELECTOR)) {
            document.set(screen.layout("content"), List.of(20, 11, 53));
            document.set(screen.layout("border"), List.of(20, 11, 3));
            document.set(screen.layout("footer.next"), 2);
            var layout = SpectateMenu.layout(screen);
            assertEquals(List.of(20, 11), layout.content());
            assertEquals(List.of(3), layout.border());
            assertEquals(3, layout.pageCount(5));
            assertEquals(List.of(20), layout.pageSlots(2, 5));
            assertEquals(4, layout.index(2, 20, 5));
            document.set(screen.layout("content"), List.of(12));
            document.set(screen.layout("footer.next"), 1);
            assertEquals(2, layout.control("next"));
            assertEquals(1, SpectateMenu.layout(screen).control("next"));
        }
    }

    @Test
    void centeredPartialPagesRouteThroughTheirActualRenderedSlots() throws Exception {
        var document = BundledYaml.load("gui.yml");
        var active = GuiConfig.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(null, document);
        for (var screen :
                List.of(
                        MenuId.SPECTATOR_VENUE_SELECTOR,
                        MenuId.SPECTATOR_SUB_ARENA_SELECTOR,
                        MenuId.SPECTATOR_BUILD_MART_SELECTOR)) {
            document.set(screen.layout("content"), null);
            document.set(screen.layout("content.1"), List.of(22));
            document.set(screen.layout("content.2"), List.of(20, 24));
            var layout = SpectateMenu.layout(screen);
            assertEquals(List.of(22), layout.pageSlots(1, 3));
            assertEquals(2, layout.index(1, 22, 3));
            assertEquals(-1, layout.index(1, 20, 3));
        }
    }
}
