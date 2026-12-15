package ink.ziip.championshipscore.games.dodgebolt.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltSession;

public final class DodgeboltSidebar {
    private DodgeboltSidebar() {}

    public static void contribute(DodgeboltSession session, SidebarContribution sidebar) {
        sidebar.matchup(session.rightTeam(), session.leftTeam());
        sidebar.put("dodgebolt.round", Integer.toString(session.getRoundNumber()));
        sidebar.put("dodgebolt.shots", Integer.toString(session.getShotsThisRound()));
        sidebar.put("dodgebolt.right-wins", Integer.toString(session.getRightWins()));
        sidebar.put("dodgebolt.left-wins", Integer.toString(session.getLeftWins()));
    }
}
