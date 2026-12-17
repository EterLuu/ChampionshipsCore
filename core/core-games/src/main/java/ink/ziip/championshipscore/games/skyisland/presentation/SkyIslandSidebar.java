package ink.ziip.championshipscore.games.skyisland.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.skyisland.runtime.SkyIslandSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

public final class SkyIslandSidebar {
    private SkyIslandSidebar() {}

    public static void contribute(SkyIslandSession session, SidebarContribution sidebar) {
        if (sidebar.overview() || session.stage() != GameStageEnum.PROGRESS)
            sidebar.omit("skyisland.border-distance");
        sidebar.put(
                "skyisland.border-distance",
                session.stage() == GameStageEnum.PROGRESS
                        ? Integer.toString(session.getPlayerBorderDistance(sidebar.subjectPlayer()))
                        : "0");
        sidebar.put("skyisland.alive", Integer.toString(session.getSurvivedPlayerNums()));
        sidebar.put("skyisland.teams", Integer.toString(session.countSurvivingTeams()));
    }
}
