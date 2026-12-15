package ink.ziip.championshipscore.games.decarnival.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSession;

public final class DragonEggCarnivalSidebar {
    private DragonEggCarnivalSidebar() {}

    public static void contribute(DragonEggCarnivalSession session, SidebarContribution sidebar) {
        sidebar.matchup(session.rightTeam(), session.leftTeam());
        sidebar.put("decarnival.right-points", Integer.toString(session.getRightTeamPoints()));
        sidebar.put("decarnival.left-points", Integer.toString(session.getLeftTeamPoints()));
    }
}
