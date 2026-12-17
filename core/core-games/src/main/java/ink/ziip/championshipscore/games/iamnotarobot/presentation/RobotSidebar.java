package ink.ziip.championshipscore.games.iamnotarobot.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotSession;

public final class RobotSidebar {
    private RobotSidebar() {}

    public static void contribute(RobotSession session, SidebarContribution sidebar) {
        var viewer = sidebar.subject();
        boolean spectator = sidebar.overview();
        if (spectator || !session.hasLane(viewer)) sidebar.omit("robot.room", "viewer.team");
        else sidebar.put("robot.room", session.roomName(viewer));
        sidebar.put("robot.timer", Integer.toString(session.remainingSeconds()));
    }
}
