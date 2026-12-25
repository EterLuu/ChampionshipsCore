package ink.ziip.championshipscore.games.buildmart.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartScorer;
import ink.ziip.championshipscore.games.buildmart.state.TeamBuildState;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

import java.util.List;

class BuildMartRecoveryTest {
    @Test
    void movedMapAndOccupiedSlotArePreserved() {
        var player = mock(Player.class);
        var inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        var map = mock(ItemStack.class);
        var moved = mock(ItemStack.class);
        var rockets = mock(ItemStack.class);
        when(map.isSimilar(moved)).thenReturn(true);
        when(inv.getContents()).thenReturn(new ItemStack[] {rockets, moved});
        BuildMartKit.restore(player, map, 40);
        verify(inv, never()).setItem(anyInt(), any());
        verify(inv, never()).addItem(any(ItemStack.class));
        var tool = mock(ItemStack.class);
        when(inv.getItem(0)).thenReturn(rockets);
        when(rockets.getType()).thenReturn(org.bukkit.Material.FIREWORK_ROCKET);
        BuildMartKit.restore(player, tool, 0);
        verify(inv).addItem(tool);
        verify(inv, never()).clear();
        verify(inv, never()).setItem(eq(0), any());
    }

    @Test
    void corridorAndForeignBaseRevokeFlight() {
        var area = mock(BuildMartSession.class, RETURNS_DEEP_STUBS);
        var config = mock(BuildMartConfig.class);
        var player = mock(Player.class);
        var team = mock(ChampionshipTeam.class);
        var at = new Location(null, 1, 2, 3);
        when(area.seatOf(team)).thenReturn(1);
        var events =
                new BuildMartEvents(area) {
                    @Override
                    protected ChampionshipTeam teamOf(Player p) {
                        return team;
                    }
                };
        when(player.getAllowFlight()).thenReturn(true);
        when(config.isInBase(at, 2)).thenReturn(true);
        events.applyFlight(player, config, at);
        when(config.isInBase(at, 1)).thenReturn(true);
        when(config.isInJumpPadFlightPath(at)).thenReturn(true);
        events.applyFlight(player, config, at);
        verify(player, times(2)).setAllowFlight(false);
        when(config.isInJumpPadFlightPath(at)).thenReturn(false);
        when(player.getAllowFlight()).thenReturn(false);
        events.applyFlight(player, config, at);
        verify(player).setAllowFlight(true);
    }

    @Test
    void cancelledBreakCannotGrantLoot() {
        var event = mock(BlockBreakEvent.class);
        when(event.isCancelled()).thenReturn(true);
        new BuildMartEvents(null).onBreak(event);
        verify(event, never()).getPlayer();
    }

    @Test
    void equalScoresShareRankAndSkipNextBonusPosition() {
        var a = team(3, 5);
        var b = team(2, 5);
        var c = team(1, 4);
        var ranks = BuildMartScorer.rankByEntrepreneur(List.of(c, a, b));
        assertEquals(List.of(1, 1, 3), ranks.stream().map(BuildMartScorer.Rank::place).toList());
        assertEquals(List.of(b, a, c), ranks.stream().map(BuildMartScorer.Rank::state).toList());
        assertEquals(ranks, BuildMartScorer.rankByQuality(List.of(b, c, a)));
        assertTrue(
                BuildMartScorer.rankByChef(List.of(b, c, a)).stream()
                        .allMatch(r -> r.place() == 1));
    }

    private TeamBuildState team(int id, int score) {
        var team = mock(ChampionshipTeam.class);
        when(team.getId()).thenReturn(id);
        var state = new TeamBuildState(team, null);
        state.recordCompletion(score);
        return state;
    }
}
