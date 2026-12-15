package ink.ziip.championshipscore.games.riptiderush.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideRushSession;

public final class RiptideRushSidebar {
    private RiptideRushSidebar() {}

    public static void contribute(RiptideRushSession session, SidebarContribution sidebar) {
        sidebar.put("riptide.progress", session.getCourseProgressPercent() + "%");
        sidebar.put("riptide.alive", Integer.toString(session.getSurvivedPlayerNums()));
        String key = session.getCurrentChallengeKey();
        sidebar.put(
                "riptide.challenge",
                sidebar.value("riptide.challenge." + key, "-")
                        .replace("{round}", session.getColorFloorRoundProgress()));
    }
}
