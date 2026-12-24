package ink.ziip.championshipscore.core.finale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

class FinaleOutcomeTest {
    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void onlyNonTestNonDailySessionsCaptureTheEventAtAdmission(GameRunMode mode) {
        var plugin = mock(RuntimePlugin.class);
        var store = mock(EventStateStore.class);
        var event = mock(EventStateStore.ActiveEvent.class);
        when(plugin.getEventStateStore()).thenReturn(store);
        when(store.load()).thenReturn(event);
        when(event.id()).thenReturn("cup");
        var id = FinaleOutcome.eventId(plugin, GameExecutionContext.forRunMode(mode));
        if (mode == GameRunMode.GAME || mode == GameRunMode.EVENT) assertEquals("cup", id);
        else assertNull(id);
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"Dodgebolt", "SulfurSoccer", "DragonEggCarnival"})
    void playedAndForcedDecisionsAreRecordedButAnEmptyStopIsIgnored(GameTypeEnum game) {
        var plugin = mock(RuntimePlugin.class);
        var store = mock(EventStateStore.class);
        var team = mock(ChampionshipTeam.class);
        when(plugin.getEventStateStore()).thenReturn(store);
        when(team.getName()).thenReturn("Red");
        FinaleOutcome.record(plugin, "cup", game, null, FinaleResolution.PLAYED);
        FinaleOutcome.record(plugin, null, game, team, FinaleResolution.FORCE_WIN);
        verifyNoInteractions(store);
        for (var resolution : FinaleResolution.values()) {
            FinaleOutcome.record(plugin, "cup", game, team, resolution);
            var captor = ArgumentCaptor.forClass(FinaleOutcome.class);
            verify(store).recordFinale(eq("cup"), captor.capture());
            var outcome = captor.getValue();
            assertEquals(game, outcome.game());
            assertEquals("Red", outcome.championTeam());
            assertEquals(resolution, outcome.resolution());
            assertTrue(outcome.decidedAt() > 0);
            clearInvocations(store);
        }
    }
}
