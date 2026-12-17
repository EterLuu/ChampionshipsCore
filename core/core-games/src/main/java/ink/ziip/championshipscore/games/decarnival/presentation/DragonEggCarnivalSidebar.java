package ink.ziip.championshipscore.games.decarnival.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSession;

public final class DragonEggCarnivalSidebar {
    private DragonEggCarnivalSidebar() {}

    public static void contribute(DragonEggCarnivalSession session, SidebarContribution sidebar) {
        var right = session.rightTeam();
        var left = session.leftTeam();
        var owners = session.eggOwners();
        sidebar.put(
                "decarnival.egg",
                owners.isEmpty() ? sidebar.value("decarnival.pending", "…") : owners);
        sidebar.put("decarnival.round", Integer.toString(session.boutIndex() + 1));
        int rightPoints = session.getRightTeamPoints();
        int leftPoints = session.getLeftTeamPoints();
        sidebar.matchup(right, left);
        sidebar.put("decarnival.right-points", Integer.toString(rightPoints));
        sidebar.put("decarnival.left-points", Integer.toString(leftPoints));
    }
}
