package ink.ziip.championshipscore.games.craftingfeast.presentation;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.craftingfeast.runtime.CraftingFeastSession;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class CraftingFeastSidebarTest {
    @Test
    void overviewOmitsAllSixRestaurantMetricsIncludingMissed() {
        var session = mock(CraftingFeastSession.class);
        var sidebar = mock(SidebarContribution.class);
        when(session.resolveSidebarSubject(sidebar)).thenReturn(null);

        CraftingFeastSidebar.contribute(session, sidebar);

        verify(sidebar)
                .omit(
                        "craftingfeast.completed",
                        "craftingfeast.missed",
                        "craftingfeast.rating",
                        "craftingfeast.streak",
                        "craftingfeast.delivered",
                        "craftingfeast.score");
        verify(sidebar, never()).put(anyString(), anyString());
    }

    @Test
    void focusedRestaurantPopulatesAllSixRestaurantMetrics() {
        var session = mock(CraftingFeastSession.class);
        var sidebar = mock(SidebarContribution.class);
        UUID focus = UUID.randomUUID();
        when(session.resolveSidebarSubject(sidebar)).thenReturn(focus);
        when(session.score(focus)).thenReturn(245.5);
        when(session.completed(focus)).thenReturn(14);
        when(session.missed(focus)).thenReturn(1);
        when(session.rating(focus)).thenReturn("★★★★☆");
        when(session.streak(focus)).thenReturn(7);
        when(session.delivered(focus)).thenReturn(8);

        CraftingFeastSidebar.contribute(session, sidebar);

        verify(sidebar).put("craftingfeast.completed", "14");
        verify(sidebar).put("craftingfeast.missed", "1");
        verify(sidebar).put("craftingfeast.streak", "7");
        verify(sidebar).put("craftingfeast.delivered", "8");
        verify(sidebar, never()).omit(any(String[].class));
    }
}
