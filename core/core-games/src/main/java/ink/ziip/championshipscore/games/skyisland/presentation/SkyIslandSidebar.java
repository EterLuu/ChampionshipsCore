package ink.ziip.championshipscore.games.skyisland.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.skyisland.runtime.SkyIslandSession;

public final class SkyIslandSidebar {
    private SkyIslandSidebar() {}

    public static void contribute(SkyIslandSession session, SidebarContribution sidebar) {
        sidebar.put("skyisland.alive", Integer.toString(session.getSurvivedPlayerNums()));
        sidebar.put("skyisland.teams", Integer.toString(session.countSurvivingTeams()));
    }
}
