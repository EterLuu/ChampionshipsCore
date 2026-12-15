package ink.ziip.championshipscore.games.iamnotarobot.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotSession;

public final class RobotSidebar {
    private RobotSidebar() {}

    public static void contribute(RobotSession session, SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        sidebar.put("robot.room", spectator ? "—" : session.roomName(viewer));
        sidebar.put("robot.timer", Integer.toString(session.remainingSeconds()));
    }
}
