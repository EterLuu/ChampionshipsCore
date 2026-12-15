package ink.ziip.championshipscore.games.sulfursoccer.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.sulfursoccer.runtime.SulfurSoccerSession;

public final class SulfurSoccerSidebar {
    private SulfurSoccerSidebar() {}

    public static void contribute(SulfurSoccerSession session, SidebarContribution sidebar) {
        sidebar.matchup(session.rightTeam(), session.leftTeam());
        sidebar.put("sulfursoccer.right-goals", Integer.toString(session.getRightGoals()));
        sidebar.put("sulfursoccer.left-goals", Integer.toString(session.getLeftGoals()));
        sidebar.put(
                "sulfursoccer.target",
                Integer.toString(session.slot().getGameConfig().getGoalsToWin()));
        sidebar.put("sulfursoccer.state", session.getStateText());
    }
}
