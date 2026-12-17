package ink.ziip.championshipscore.games.bingo.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;

public final class BingoSidebar {
    private BingoSidebar() {}

    public static void contribute(BingoSession session, SidebarContribution sidebar) {
        var current = session.getRound();
        if (sidebar.spectator() && current == null) sidebar.omit("viewer.tasks");
        if (sidebar.spectator() && current != null) {
            var inspected = session.spectatorCardTeam(sidebar.viewer());
            if (inspected != null) sidebar.highlight(inspected);
            if (sidebar.viewerTeam() == null) sidebar.omit("viewer.tasks");
        }
        sidebar.put(
                "viewer.tasks",
                Integer.toString(
                        current == null || sidebar.viewerTeam() == null
                                ? 0
                                : current.completedCount(sidebar.viewerTeam())));
        if (!sidebar.hasSlot("{ranking}")) return;
        if (current == null) sidebar.noRanking();
        else
            sidebar.ranking(
                    current.rankedTeams(),
                    current::score,
                    current::completedCount,
                    session.slot().getRunMode() == GameRunMode.DAILY);
    }
}
