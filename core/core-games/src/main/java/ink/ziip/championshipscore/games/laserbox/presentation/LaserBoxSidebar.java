package ink.ziip.championshipscore.games.laserbox.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxSession;

public final class LaserBoxSidebar {
    private LaserBoxSidebar() {}

    public static void contribute(LaserBoxSession session, SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        sidebar.matchup(session.rightTeam(), session.leftTeam());
        sidebar.put("laserbox.right-progress", Integer.toString(session.getRightProgress()));
        sidebar.put("laserbox.left-progress", Integer.toString(session.getLeftProgress()));
        sidebar.put(
                "laserbox.kills",
                spectator ? "-" : Integer.toString(session.getPlayerKills(viewer)));
    }
}
