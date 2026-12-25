package ink.ziip.championshipscore.games.bingo.runtime;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.entity.Player;
import org.bukkit.event.entity.PotionSplashEvent;
import org.junit.jupiter.api.Test;

import java.util.*;

class BingoSplashTest {
    @Test
    void splashesZeroFriendlyIntensityEvenOnImmutableAffectedLists() {
        var area = mock(BingoSession.class, RETURNS_DEEP_STUBS);
        when(area.stage()).thenReturn(GameStageEnum.PROGRESS);
        var teams = area.slot().plugin().getTeamManager();
        var team = mock(ChampionshipTeam.class);
        var source = mock(Player.class);
        var ally = mock(Player.class);
        var rival = mock(Player.class);
        for (var p : List.of(source, ally, rival))
            when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(teams.getTeamByPlayer(source.getUniqueId())).thenReturn(team);
        when(teams.getTeamByPlayer(ally)).thenReturn(team);
        var event = mock(PotionSplashEvent.class, RETURNS_DEEP_STUBS);
        when(event.getPotion().getShooter()).thenReturn(source);
        when(event.getAffectedEntities()).thenReturn(List.of(ally, rival, source));
        new BingoEvents(area).onPotionSplash(event);
        verify(event).setIntensity(ally, 0);
        verify(event, never()).setIntensity(eq(rival), anyDouble());
        verify(event, never()).setIntensity(eq(source), anyDouble());
    }
}
